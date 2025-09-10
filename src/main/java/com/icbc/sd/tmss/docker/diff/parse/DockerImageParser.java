package com.icbc.sd.tmss.docker.diff.parse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.icbc.sd.tmss.docker.diff.model.DockerConfig;
import com.icbc.sd.tmss.docker.diff.model.DockerImage;
import com.icbc.sd.tmss.docker.diff.model.DockerLayer;
import com.icbc.sd.tmss.docker.diff.model.DockerManifest;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 解析Docker镜像tar包的工具类
 * 支持传统Docker格式和OCI格式
 */
public class DockerImageParser {
    private static final Logger logger = LoggerFactory.getLogger(DockerImageParser.class);
    private static final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 镜像格式类型
     */
    public enum ImageFormat {
        DOCKER_LEGACY,  // 传统Docker格式 (使用manifest.json)
        OCI            // OCI格式 (使用index.json和oci-layout)
    }

    /**
     * 解析Docker镜像tar文件
     *
     * @param imageTarFile Docker镜像tar文件
     * @param workDir      工作目录，用于解压文件
     * @return 解析后的Docker镜像对象
     * @throws IOException 如果解析过程中发生IO错误
     */
    public static DockerImage parseImageTar(File imageTarFile, File workDir) throws IOException {
        logger.info("开始解析Docker镜像: {}", imageTarFile.getAbsolutePath());

        if (!workDir.exists()) {
            workDir.mkdirs();
        }

        DockerImage dockerImage = new DockerImage();

        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(new BufferedInputStream(new FileInputStream(imageTarFile)))) {

            TarArchiveEntry entry;
            while ((entry = tarInput.getNextEntry()) != null) {
                if (!tarInput.canReadEntryData(entry)) {
                    logger.warn("无法读取条目: {}", entry.getName());
                    continue;
                }

                String entryName = entry.getName();
                logger.info("处理tar条目: {}", entryName);

                // 处理manifest.json
                if (entryName.equals("manifest.json")) {
                    File manifestFile = new File(workDir, "manifest.json");
                    extractFile(tarInput, manifestFile);
                    dockerImage.setManifestFile(manifestFile);
                    parseManifest(manifestFile, dockerImage);
                }
                // 处理配置文件(通常是<image-id>.json)
                else if (entryName.endsWith(".json") && !entryName.equals("manifest.json")) {
                    File configFile = new File(workDir, entryName);
                    extractFile(tarInput, configFile);
                    dockerImage.setConfigFile(configFile);
                    parseConfig(configFile, dockerImage);
                }
                // 处理层文件(通常是<layer-id>/layer.tar)
                else if (entryName.endsWith("/layer.tar")) {
                    String layerId = entryName.substring(0, entryName.indexOf("/"));
                    File layerDir = new File(workDir, layerId);
                    if (!layerDir.exists()) {
                        layerDir.mkdirs();
                    }

                    File layerTarFile = new File(layerDir, "layer.tar");
                    extractFile(tarInput, layerTarFile);

                    DockerLayer layer = new DockerLayer();
                    layer.setId(layerId);
                    layer.setLayerTarFile(layerTarFile);
                    layer.setSize(layerTarFile.length());

                    dockerImage.addLayer(layer);
                }
            }
        }

        // 链接层的父子关系
        linkLayerParentIds(dockerImage);

        logger.info("Docker镜像解析完成: {} ({} 层)", dockerImage.getName() + ":" + dockerImage.getTag(), dockerImage.getLayers().size());

        return dockerImage;
    }

    /**
     * 解析包含多个Docker镜像的tar文件
     * 自动检测并支持Docker传统格式和OCI格式
     *
     * @param imageTarFile Docker镜像tar文件
     * @param workDir      工作目录，用于解压文件
     * @return 解析后的Docker镜像对象列表
     * @throws IOException 如果解析过程中发生IO错误
     */
    public static List<DockerImage> parseMultiImageTar(File imageTarFile, File workDir) throws IOException {
        logger.info("开始解析Docker镜像包: {}", imageTarFile.getAbsolutePath());

        if (!workDir.exists()) {
            workDir.mkdirs();
        }

        // 清空工作目录
        FileUtils.cleanDirectory(workDir);

        // 提取所有文件
        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(new BufferedInputStream(new FileInputStream(imageTarFile)))) {

            TarArchiveEntry entry;
            while ((entry = tarInput.getNextEntry()) != null) {
                if (!tarInput.canReadEntryData(entry)) {
                    logger.warn("无法读取条目: {}", entry.getName());
                    continue;
                }

                String entryName = entry.getName();
                logger.debug("提取tar条目: {}", entryName);

                File outputFile = new File(workDir, entryName);
                if (entry.isDirectory()) {
                    if (!outputFile.exists()) {
                        outputFile.mkdirs();
                    }
                } else {
                    // 确保父目录存在
                    File parent = outputFile.getParentFile();
                    if (!parent.exists()) {
                        parent.mkdirs();
                    }

                    extractFile(tarInput, outputFile);
                }
            }
        }

        // 检测镜像格式
        ImageFormat format = detectImageFormat(workDir);
        logger.info("检测到镜像格式: {}", format);

        // 根据格式解析镜像
        List<DockerImage> images;
        switch (format) {
            case OCI:
                images = parseOCIImages(workDir, imageTarFile.getName());
                break;
            case DOCKER_LEGACY:
            default:
                images = parseDockerLegacyImages(workDir, imageTarFile.getName());
                break;
        }

        return images;
    }

    /**
     * 检测镜像格式
     *
     * @param workDir 工作目录
     * @return 镜像格式类型
     */
    private static ImageFormat detectImageFormat(File workDir) {
        // 检查是否存在OCI格式的标识文件
        File ociLayoutFile = new File(workDir, "oci-layout");
        File indexFile = new File(workDir, "index.json");
        
        if (ociLayoutFile.exists() && indexFile.exists()) {
            logger.debug("检测到OCI格式标识文件: oci-layout 和 index.json");
            return ImageFormat.OCI;
        }

        // 检查是否存在传统Docker格式的标识文件
        File manifestFile = new File(workDir, "manifest.json");
        if (manifestFile.exists()) {
            logger.debug("检测到Docker传统格式标识文件: manifest.json");
            return ImageFormat.DOCKER_LEGACY;
        }

        // 默认返回传统Docker格式
        logger.warn("无法确定镜像格式，默认使用Docker传统格式");
        return ImageFormat.DOCKER_LEGACY;
    }

    /**
     * 解析传统Docker格式的镜像
     *
     * @param workDir 工作目录
     * @param tarFileName tar文件名
     * @return 解析后的Docker镜像对象列表
     * @throws IOException 如果解析过程中发生IO错误
     */
    private static List<DockerImage> parseDockerLegacyImages(File workDir, String tarFileName) throws IOException {
        // 解析manifest.json文件，获取所有镜像信息
        File manifestFile = new File(workDir, "manifest.json");
        if (!manifestFile.exists()) {
            throw new IOException("manifest.json文件不存在，无法解析镜像");
        }

        List<DockerImage> images = new ArrayList<>();
        JsonNode rootNode = objectMapper.readTree(manifestFile);

        if (rootNode.isArray()) {
            for (JsonNode manifestNode : rootNode) {
                DockerImage image = new DockerImage();
                image.setManifestFile(manifestFile);
                image.setTarFileName(tarFileName);

                // 创建DockerManifest对象
                DockerManifest manifest = new DockerManifest();

                // 设置仓库信息
                if (manifestNode.has("RepoTags") && manifestNode.get("RepoTags").isArray()) {
                    JsonNode repoTags = manifestNode.get("RepoTags");
                    List<String> repositories = new ArrayList<>();

                    for (JsonNode repoTag : repoTags) {
                        String repoTagStr = repoTag.asText();
                        repositories.add(repoTagStr);

                        // 设置第一个作为默认的名称和标签
                        if (image.getName() == null && image.getTag() == null) {
                            int colonIndex = repoTagStr.lastIndexOf(":");
                            if (colonIndex > 0) {
                                image.setName(repoTagStr.substring(0, colonIndex));
                                image.setTag(repoTagStr.substring(colonIndex + 1));
                            }
                        }
                    }

                    image.setRepositories(repositories);
                    // 将解析结果写入DockerManifest对象
                    manifest.setRepoTags(repositories.toArray(new String[0]));
                }

                // 设置配置文件
                if (manifestNode.has("Config")) {
                    String configFilename = manifestNode.get("Config").asText();
                    File configFile = new File(workDir, configFilename);
                    if (configFile.exists()) {
                        image.setConfigFile(configFile);
                        if (configFilename.endsWith(".json")) {
                            image.setId(configFilename.substring(0, configFilename.length() - 5));
                        }
                        parseConfig(configFile, image);
                    }
                    // 将配置文件名写入DockerManifest对象
                    manifest.setConfig(configFilename);
                }

                // 处理层
                if (manifestNode.has("Layers") && manifestNode.get("Layers").isArray()) {
                    JsonNode layersNode = manifestNode.get("Layers");
                    List<String> layersList = new ArrayList<>();

                    for (JsonNode layerNode : layersNode) {
                        String layerPath = layerNode.asText();
                        layersList.add(layerPath);

                        // 格式通常是: <layer-id>/layer.tar
                        int slashIndex = layerPath.indexOf("/");
                        if (slashIndex > 0) {
                            String layerId = layerPath.substring(0, slashIndex);
                            File layerDir = new File(workDir, layerId);
                            File layerTarFile = new File(layerDir, "layer.tar");

                            if (layerTarFile.exists()) {
                                DockerLayer layer = new DockerLayer();
                                layer.setId(layerId);
                                layer.setLayerFile(layerDir);
                                layer.setLayerTarFile(layerTarFile);
                                layer.setSize(layerTarFile.length());

                                image.addLayer(layer);
                            } else {
                                logger.warn("层文件不存在: {}", layerTarFile.getAbsolutePath());
                            }
                        }
                    }

                    // 将层信息写入DockerManifest对象
                    manifest.setLayers(layersList.toArray(new String[0]));
                }

                // 链接层的父子关系
                linkLayerParentIds(image);

                // 将DockerManifest对象设置到DockerImage中
                image.setManifest(manifest);

                if (image.getLayers().size() > 0) {
                    images.add(image);
                    logger.info("解析到镜像: {} ({} 层)", image.getName() + ":" + image.getTag(), image.getLayers().size());
                }
            }
        }

        return images;
    }

    /**
     * 解析OCI格式的镜像
     *
     * @param workDir 工作目录
     * @param tarFileName tar文件名
     * @return 解析后的Docker镜像对象列表
     * @throws IOException 如果解析过程中发生IO错误
     */
    private static List<DockerImage> parseOCIImages(File workDir, String tarFileName) throws IOException {
        // 解析index.json文件，获取所有镜像信息
        File indexFile = new File(workDir, "index.json");
        if (!indexFile.exists()) {
            throw new IOException("index.json文件不存在，无法解析OCI镜像");
        }

        List<DockerImage> images = new ArrayList<>();
        JsonNode indexNode = objectMapper.readTree(indexFile);

        // 处理index.json中的manifests数组
        if (indexNode.has("manifests") && indexNode.get("manifests").isArray()) {
            JsonNode manifestsArray = indexNode.get("manifests");

            for (JsonNode manifestEntry : manifestsArray) {
                if (manifestEntry.has("digest") && manifestEntry.has("mediaType")) {
                    String digest = manifestEntry.get("digest").asText();
                    String mediaType = manifestEntry.get("mediaType").asText();

                    // 检查是否是镜像manifest（不是镜像索引）
                    if (isImageManifest(mediaType)) {
                        DockerImage image = parseOCIManifest(workDir, digest, manifestEntry, tarFileName);
                        if (image != null && image.getLayers().size() > 0) {
                            images.add(image);
                            logger.info("解析到OCI镜像: {} ({} 层)", 
                                image.getName() + ":" + image.getTag(), image.getLayers().size());
                        }
                    }
                }
            }
        }

        return images;
    }

    /**
     * 检查媒体类型是否为镜像manifest
     *
     * @param mediaType 媒体类型
     * @return 如果是镜像manifest返回true
     */
    private static boolean isImageManifest(String mediaType) {
        return "application/vnd.oci.image.manifest.v1+json".equals(mediaType) ||
               "application/vnd.docker.distribution.manifest.v2+json".equals(mediaType);
    }

    /**
     * 解析OCI格式的单个镜像manifest
     *
     * @param workDir 工作目录
     * @param digest manifest的摘要
     * @param manifestEntry index.json中的manifest条目
     * @param tarFileName tar文件名
     * @return 解析后的Docker镜像对象
     * @throws IOException 如果解析过程中发生IO错误
     */
    private static DockerImage parseOCIManifest(File workDir, String digest, 
                                               JsonNode manifestEntry, String tarFileName) throws IOException {
        // 从digest中提取文件路径 (格式: sha256:hash)
        String algorithm = digest.substring(0, digest.indexOf(":"));
        String hash = digest.substring(digest.indexOf(":") + 1);
        
        File blobDir = new File(workDir, "blobs" + File.separator + algorithm);
        File manifestFile = new File(blobDir, hash);

        if (!manifestFile.exists()) {
            logger.warn("OCI manifest文件不存在: {}", manifestFile.getAbsolutePath());
            return null;
        }

        JsonNode manifestNode = objectMapper.readTree(manifestFile);
        DockerImage image = new DockerImage();
        image.setTarFileName(tarFileName);

        // 创建DockerManifest对象
        DockerManifest manifest = new DockerManifest();

        // 从index.json中获取仓库标签信息
        List<String> repositories = new ArrayList<>();
        if (manifestEntry.has("annotations")) {
            JsonNode annotations = manifestEntry.get("annotations");
            if (annotations.has("org.opencontainers.image.ref.name")) {
                String refName = annotations.get("org.opencontainers.image.ref.name").asText();
                repositories.add(refName);

                // 解析名称和标签
                int colonIndex = refName.lastIndexOf(":");
                if (colonIndex > 0) {
                    image.setName(refName.substring(0, colonIndex));
                    image.setTag(refName.substring(colonIndex + 1));
                } else {
                    image.setName(refName);
                    image.setTag("latest");
                }
            }
        }

        // 如果没有从annotations获取到标签，尝试从digest生成默认标签
        if (repositories.isEmpty()) {
            String defaultName = "unknown";
            String defaultTag = hash.substring(0, Math.min(12, hash.length()));
            repositories.add(defaultName + ":" + defaultTag);
            image.setName(defaultName);
            image.setTag(defaultTag);
        }

        image.setRepositories(repositories);
        manifest.setRepoTags(repositories.toArray(new String[0]));

        // 解析配置
        if (manifestNode.has("config") && manifestNode.get("config").has("digest")) {
            String configDigest = manifestNode.get("config").get("digest").asText();
            String configAlgorithm = configDigest.substring(0, configDigest.indexOf(":"));
            String configHash = configDigest.substring(configDigest.indexOf(":") + 1);
            
            File configBlobDir = new File(workDir, "blobs" + File.separator + configAlgorithm);
            File configFile = new File(configBlobDir, configHash);

            if (configFile.exists()) {
                image.setConfigFile(configFile);
                image.setId(configHash);
                parseConfig(configFile, image);
            }

            manifest.setConfig(configDigest);
        }

        // 解析层
        if (manifestNode.has("layers") && manifestNode.get("layers").isArray()) {
            JsonNode layersNode = manifestNode.get("layers");
            List<String> layersList = new ArrayList<>();

            for (JsonNode layerNode : layersNode) {
                if (layerNode.has("digest")) {
                    String layerDigest = layerNode.get("digest").asText();
                    layersList.add(layerDigest);

                    String layerAlgorithm = layerDigest.substring(0, layerDigest.indexOf(":"));
                    String layerHash = layerDigest.substring(layerDigest.indexOf(":") + 1);
                    
                    File layerBlobDir = new File(workDir, "blobs" + File.separator + layerAlgorithm);
                    File layerFile = new File(layerBlobDir, layerHash);

                    if (layerFile.exists()) {
                        DockerLayer layer = new DockerLayer();
                        layer.setId(layerHash);
                        layer.setLayerFile(layerBlobDir); // OCI格式中层文件直接是blob文件
                        layer.setLayerTarFile(layerFile);
                        layer.setSize(layerFile.length());

                        image.addLayer(layer);
                    } else {
                        logger.warn("OCI层文件不存在: {}", layerFile.getAbsolutePath());
                    }
                }
            }

            manifest.setLayers(layersList.toArray(new String[0]));
        }

        // 链接层的父子关系
        linkLayerParentIds(image);

        // 将DockerManifest对象设置到DockerImage中
        image.setManifest(manifest);

        return image;
    }

    /**
     * 从tar流中提取文件
     */
    private static void extractFile(TarArchiveInputStream tarInput, File outputFile) throws IOException {
        // 确保父目录存在
        File parent = outputFile.getParentFile();
        if (!parent.exists()) {
            parent.mkdirs();
        }

        try (FileOutputStream fos = new FileOutputStream(outputFile)) {
            IOUtils.copy(tarInput, fos);
        }
    }

    /**
     * 解析manifest.json文件
     */
    private static void parseManifest(File manifestFile, DockerImage dockerImage) throws IOException {
        JsonNode rootNode = objectMapper.readTree(manifestFile);

        if (rootNode.isArray() && rootNode.size() > 0) {
            JsonNode firstManifest = rootNode.get(0);

            // 创建DockerManifest对象
            DockerManifest manifest = new DockerManifest();

            // 获取仓库信息
            if (firstManifest.has("RepoTags") && firstManifest.get("RepoTags").isArray()) {
                JsonNode repoTags = firstManifest.get("RepoTags");
                List<String> repositories = new ArrayList<>();

                for (JsonNode repoTag : repoTags) {
                    String repoTagStr = repoTag.asText();
                    repositories.add(repoTagStr);

                    // 设置第一个作为默认的名称和标签
                    if (dockerImage.getName() == null && dockerImage.getTag() == null) {
                        int colonIndex = repoTagStr.lastIndexOf(":");
                        if (colonIndex > 0) {
                            dockerImage.setName(repoTagStr.substring(0, colonIndex));
                            dockerImage.setTag(repoTagStr.substring(colonIndex + 1));
                        }
                    }
                }

                dockerImage.setRepositories(repositories);
                // 将解析结果写入DockerManifest对象
                manifest.setRepoTags(repositories.toArray(new String[0]));
            }

            // 设置配置文件名称（通常就是镜像ID）
            if (firstManifest.has("Config")) {
                String configFilename = firstManifest.get("Config").asText();
                if (configFilename.endsWith(".json")) {
                    dockerImage.setId(configFilename.substring(0, configFilename.length() - 5));
                }
                // 将配置文件名写入DockerManifest对象
                manifest.setConfig(configFilename);
            }

            // 收集层ID
            if (firstManifest.has("Layers") && firstManifest.get("Layers").isArray()) {
                JsonNode layersNode = firstManifest.get("Layers");
                List<String> layersList = new ArrayList<>();

                for (JsonNode layerNode : layersNode) {
                    String layerPath = layerNode.asText();
                    layersList.add(layerPath);

                    // 格式通常是: <layer-id>/layer.tar
                    int slashIndex = layerPath.indexOf("/");
                    if (slashIndex > 0) {
                        String layerId = layerPath.substring(0, slashIndex);
                        // 确保这个层已经被解析出来
                        boolean found = false;
                        for (DockerLayer layer : dockerImage.getLayers()) {
                            if (layer.getId().equals(layerId)) {
                                found = true;
                                break;
                            }
                        }

                        if (!found) {
                            logger.warn("在镜像中找不到层: {}", layerId);
                        }
                    }
                }

                // 将层信息写入DockerManifest对象
                manifest.setLayers(layersList.toArray(new String[0]));
            }

            // 将DockerManifest对象设置到DockerImage中
            dockerImage.setManifest(manifest);
        }
    }

    /**
     * 解析配置文件，设置父层关系
     */
    private static void parseConfig(File configFile, DockerImage dockerImage) throws IOException {
        JsonNode rootNode = objectMapper.readTree(configFile);

        // 创建DockerConfig对象
        DockerConfig dockerConfig = new DockerConfig();

        // 解析created字段
        if (rootNode.has("created")) {
            dockerConfig.setCreated(rootNode.get("created").asText());
        }

        // 解析architecture字段
        if (rootNode.has("architecture")) {
            dockerConfig.setArchitecture(rootNode.get("architecture").asText());
        }

        // 解析os字段
        if (rootNode.has("os")) {
            dockerConfig.setOs(rootNode.get("os").asText());
        }

        // 解析config对象
        if (rootNode.has("config")) {
            JsonNode configNode = rootNode.get("config");
            @SuppressWarnings("unchecked") Map<String, Object> configMap = objectMapper.convertValue(configNode, Map.class);
            dockerConfig.setConfig(configMap);
        }

        // 解析history数组
        if (rootNode.has("history") && rootNode.get("history").isArray()) {
            JsonNode historyNode = rootNode.get("history");
            @SuppressWarnings("unchecked") List<Map<String, Object>> historyList = objectMapper.convertValue(historyNode, List.class);
            dockerConfig.setHistory(historyList);
        }

        // 解析rootfs对象
        if (rootNode.has("rootfs")) {
            JsonNode rootfsNode = rootNode.get("rootfs");
            @SuppressWarnings("unchecked") Map<String, Object> rootfsMap = objectMapper.convertValue(rootfsNode, Map.class);
            dockerConfig.setRootfs(rootfsMap);
        }

        // 将DockerConfig对象设置到DockerImage中
        dockerImage.setDockerConfig(dockerConfig);

        // 如果配置有历史记录，可以用于设置层的父子关系（保留原有逻辑）
        if (rootNode.has("history") && rootNode.get("history").isArray()) {
            linkLayerParentIdsByHistory(dockerImage, rootNode);
        }
    }

    /**
     * 根据配置文件中的历史记录更精确地链接层的父子关系
     */
    private static void linkLayerParentIdsByHistory(DockerImage dockerImage, JsonNode configRootNode) throws IOException {
        // 获取history数组
        JsonNode historyNode = configRootNode.get("history");
        if (!historyNode.isArray()) {
            logger.warn("history字段不是数组，回退到简单的顺序链接");
            linkLayerParentIds(dockerImage);
            return;
        }

        // 获取rootfs中的diff_ids
        List<String> diffIds = new ArrayList<>();
        if (configRootNode.has("rootfs") && configRootNode.get("rootfs").has("diff_ids")) {
            JsonNode diffIdsNode = configRootNode.get("rootfs").get("diff_ids");
            if (diffIdsNode.isArray()) {
                for (JsonNode diffIdNode : diffIdsNode) {
                    diffIds.add(diffIdNode.asText());
                }
            }
        }

        // 过滤出非空层的历史记录（对应实际的文件系统层）
        List<Map<String, Object>> nonEmptyHistory = new ArrayList<>();
        for (JsonNode historyItem : historyNode) {
            if (!historyItem.has("empty_layer") || !historyItem.get("empty_layer").asBoolean()) {
                @SuppressWarnings("unchecked") Map<String, Object> historyMap = objectMapper.convertValue(historyItem, Map.class);
                nonEmptyHistory.add(historyMap);
            }
        }

        logger.info("历史记录总数: {}, 非空层数: {}, diff_ids数: {}, 实际层数: {}", historyNode.size(), nonEmptyHistory.size(), diffIds.size(), dockerImage.getLayers().size());

        List<DockerLayer> layers = dockerImage.getLayers();

        // 如果非空历史记录数量与实际层数匹配，设置详细的父子关系
        if (nonEmptyHistory.size() == layers.size() && diffIds.size() == layers.size()) {
            // 为每一层设置详细信息
            for (int i = 0; i < layers.size(); i++) {
                DockerLayer layer = layers.get(i);
                Map<String, Object> history = nonEmptyHistory.get(i);

                // 设置父层关系（第一层没有父层）
                if (i > 0) {
                    layer.setParentId(layers.get(i - 1).getId());
                }

                // 可以在这里添加更多从history中提取的信息
                logger.debug("层 {} 对应历史记录: {}", layer.getId(), history.getOrDefault("created_by", "unknown"));
            }

            logger.info("根据历史记录成功设置了层的父子关系");
        } else {
            logger.warn("历史记录数量与层数不匹配，回退到简单的顺序链接");
            linkLayerParentIds(dockerImage);
        }
    }

    /**
     * 根据镜像配置链接层的父子关系
     */
    private static void linkLayerParentIds(DockerImage dockerImage) {
        List<DockerLayer> layers = dockerImage.getLayers();

        // 如果有多个层，按顺序设置父子关系
        for (int i = 1; i < layers.size(); i++) {
            DockerLayer currentLayer = layers.get(i);
            DockerLayer parentLayer = layers.get(i - 1);
            currentLayer.setParentId(parentLayer.getId());
        }
    }
} 