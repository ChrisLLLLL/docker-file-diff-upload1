package com.icbc.sd.tmss.docker.diff.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.icbc.sd.tmss.docker.diff.manager.JarRecordManager;
import com.icbc.sd.tmss.docker.diff.manager.LayerRecordManager;
import com.icbc.sd.tmss.docker.diff.model.DockerConfig;
import com.icbc.sd.tmss.docker.diff.model.DockerImage;
import com.icbc.sd.tmss.docker.diff.model.DockerLayer;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 导出Docker镜像层到本地目录（优化版）
 * 核心功能：提取Jib层、整合目录（保证WAR标准结构）、去重JAR、生成外发包及清单
 */
public class DockerLayerExporter {
    private static final Logger logger = LoggerFactory.getLogger(DockerLayerExporter.class);
    private static final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final String JAR_MANIFEST_FILE = "jar_manifest.txt";
    private static final String PUBLIC_JAR_DIR_NAME = "public_jars";
    private static final String EXPORT_WAR_NAME = "exported_content.war";
    // 关键目录必须位于WAR根目录
    private static final Set<String> CRITICAL_DIRECTORIES = new HashSet<>(Arrays.asList(
            "META-INF", "WEB-INF"
    ));
    // 需要剥离的路径前缀（避免关键目录嵌套）
    private static final Set<String> PATH_PREFIXES_TO_STRIP = new HashSet<>(Arrays.asList(
            "app/", "libs/", "resources/", "root/" // 常见Jib层路径前缀
    ));

    private final File exportDir;
    private final LayerRecordManager localRecordManager;
    private final JarRecordManager jarRecordManager;
    private final File publicJarDir;

    public DockerLayerExporter(File exportDir) {
        this.exportDir = exportDir;
        this.localRecordManager = new LayerRecordManager(exportDir);
        this.jarRecordManager = new JarRecordManager(exportDir);
        this.publicJarDir = new File(exportDir, PUBLIC_JAR_DIR_NAME);
        if (!publicJarDir.exists()) {
            publicJarDir.mkdirs();
        }
        logger.info("初始化导出器，公共JAR目录：{}", publicJarDir.getAbsolutePath());
    }

    public void export(DockerImage dockerImage) {
        List<DockerImage> images = Collections.singletonList(dockerImage);
        export(images);
    }

    public void export(List<DockerImage> dockerImages) {
        try {
            for (DockerImage image : dockerImages) {
                logger.info("===== 开始处理镜像: {}:{} =====", image.getName(), image.getTag());

                List<DockerLayer> jibLayers = extractJibLayers(image);
                logger.info("步骤1完成：提取到{}个有效Jib层", jibLayers.size());
                if (jibLayers.isEmpty()) {
                    logger.warn("未找到Jib层，跳过当前镜像处理");
                    continue;
                }

                File integrationDir = integrateLayers(jibLayers, image);
                logger.info("步骤2完成：层整合至目录: {}", integrationDir.getAbsolutePath());

                checkCriticalDirectories(new File(integrationDir, "content"));

                Map<String, String> jarManifest = removeDuplicateJars(integrationDir);
                logger.info("步骤3完成：处理{}个JAR，去重后保留{}个唯一JAR",
                        jarManifest.size(), jarRecordManager.getCurrentVersion());

                File outputPackage = generateExportPackage(integrationDir, image, jarManifest);
                logger.info("步骤4完成：生成外发包: {}\n", outputPackage.getAbsolutePath());
            }
        } catch (Exception e) {
            logger.error("导出过程失败", e);
            throw new RuntimeException("镜像导出异常", e);
        }
    }

    private List<DockerLayer> extractJibLayers(DockerImage image) throws IOException {
        List<DockerLayer> allLayers = image.getLayers();
        DockerConfig config = image.getDockerConfig();
        List<Map<String, Object>> history = config.getHistory();
        if (history == null || history.isEmpty()) {
            logger.warn("镜像历史记录为空，无法识别Jib层");
            return Collections.emptyList();
        }

        int jibLayerCount = 0;
        for (int i = history.size() - 1; i >= 0; i--) {
            String author = (String) history.get(i).get("author");
            if ("Jib".equals(author)) {
                jibLayerCount++;
            } else {
                break;
            }
        }
        logger.debug("历史记录中识别到{}个潜在Jib层", jibLayerCount);

        List<DockerLayer> jibLayers = new ArrayList<>();
        int startIndex = Math.max(0, allLayers.size() - jibLayerCount);
        for (int i = startIndex; i < allLayers.size(); i++) {
            DockerLayer layer = allLayers.get(i);
            if (isValidJibLayer(layer)) {
                jibLayers.add(layer);
            } else {
                logger.warn("层{}不符合Jib层特征，已过滤", layer.getId());
            }
        }

        Collections.reverse(jibLayers);
        return jibLayers;
    }

    private boolean isValidJibLayer(DockerLayer layer) throws IOException {
        if (layer.getLayerTarFile() == null || !layer.getLayerTarFile().exists()) {
            return false;
        }

        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(
                new BufferedInputStream(new FileInputStream(layer.getLayerTarFile())))) {
            TarArchiveEntry entry;
            while ((entry = tarInput.getNextTarEntry()) != null) {
                String entryName = entry.getName();
                // 包含关键目录或Jib典型目录则视为有效层
                if (entryName.startsWith("app/") ||
                        entryName.startsWith("libs/") ||
                        entryName.startsWith("resources/") ||
                        entryName.endsWith(".jar") ||
                        CRITICAL_DIRECTORIES.stream().anyMatch(dir -> entryName.contains(dir + "/"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private File integrateLayers(List<DockerLayer> jibLayers, DockerImage image) throws IOException {
        String safeImageName = image.getName().replaceAll("[^a-zA-Z0-9_.-]", "_");
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        String dirName = String.format("%s_%s_%s", safeImageName, image.getTag(), timestamp);
        File integrationDir = new File(exportDir, dirName);

        if (integrationDir.exists()) {
            FileUtils.deleteQuietly(integrationDir);
        }
        integrationDir.mkdirs();

        File contentDir = new File(integrationDir, "content");
        contentDir.mkdirs();
        logger.debug("开始整合{}个层到目录: {}", jibLayers.size(), contentDir);

        for (DockerLayer layer : jibLayers) {
            extractLayerToDir(layer, contentDir);
        }

        copyImageMetadata(image, integrationDir);
        return integrationDir;
    }

    /**
     * 提取层文件到目标目录（核心优化：修正路径层级，确保关键目录在根目录）
     */
    private void extractLayerToDir(DockerLayer layer, File targetDir) throws IOException {
        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(
                new BufferedInputStream(new FileInputStream(layer.getLayerTarFile())))) {

            TarArchiveEntry entry;
            int extractedCount = 0;
            int dirCount = 0;
            while ((entry = tarInput.getNextTarEntry()) != null) {
                String entryName = entry.getName();
                // 处理路径前缀，剥离多余层级（如"app/META-INF" -> "META-INF"）
                String adjustedEntryName = adjustEntryPath(entryName);

                File entryFile = new File(targetDir, adjustedEntryName);
                logger.trace("处理文件路径: 原始={}, 调整后={}", entryName, adjustedEntryName);

                if (entry.isDirectory()) {
                    if (!entryFile.exists()) {
                        entryFile.mkdirs();
                        dirCount++;
                        if (isCriticalPath(adjustedEntryName)) {
                            logger.debug("创建关键目录: {}", entryFile.getAbsolutePath());
                        }
                    }
                    continue;
                }

                if (tarInput.canReadEntryData(entry)) {
                    File parentDir = entryFile.getParentFile();
                    if (!parentDir.exists()) {
                        parentDir.mkdirs();
                        dirCount++;
                    }
                    try (FileOutputStream fos = new FileOutputStream(entryFile)) {
                        IOUtils.copy(tarInput, fos);
                    }
                    extractedCount++;
                    if (isCriticalPath(adjustedEntryName)) {
                        logger.debug("提取关键文件: {}", entryFile.getAbsolutePath());
                    }
                }
            }
            logger.debug("层{}解压完成，提取{}个文件，创建{}个目录", layer.getId(), extractedCount, dirCount);
        }
    }

    /**
     * 调整文件路径，剥离多余前缀（确保关键目录位于根目录）
     */
    private String adjustEntryPath(String entryName) {
        // 移除开头的斜杠（如"/app/..." -> "app/..."）
        String adjusted = entryName.startsWith("/") ? entryName.substring(1) : entryName;

        // 剥离预设的路径前缀（如"app/META-INF" -> "META-INF"）
        for (String prefix : PATH_PREFIXES_TO_STRIP) {
            if (adjusted.startsWith(prefix)) {
                adjusted = adjusted.substring(prefix.length());
                break; // 只剥离第一个匹配的前缀
            }
        }

        // 处理空路径（避免生成根目录下的空文件）
        return adjusted.isEmpty() ? entryName : adjusted;
    }

    /**
     * 判断路径是否包含关键目录（用于日志和校验）
     */
    private boolean isCriticalPath(String entryPath) {
        return CRITICAL_DIRECTORIES.stream().anyMatch(dir ->
                entryPath.startsWith(dir + "/") || entryPath.equals(dir)
        );
    }

    private void checkCriticalDirectories(File contentDir) {
        for (String dirName : CRITICAL_DIRECTORIES) {
            File criticalDir = new File(contentDir, dirName);
            if (!criticalDir.exists() || !criticalDir.isDirectory()) {
                logger.warn("警告：关键目录{}不存在，可能影响应用可用性，自动创建", criticalDir.getAbsolutePath());
                criticalDir.mkdirs();
                // 为META-INF添加默认MANIFEST.MF（避免应用服务器报错）
                if ("META-INF".equals(dirName)) {
                    createDefaultManifest(criticalDir);
                }
            }
        }
    }

    /**
     * 创建默认的MANIFEST.MF（避免WAR包因缺失该文件导致部署失败）
     */
    private void createDefaultManifest(File metaInfDir) {
        File manifestFile = new File(metaInfDir, "MANIFEST.MF");
        if (!manifestFile.exists()) {
            try {
                List<String> content = Arrays.asList(
                        "Manifest-Version: 1.0",
                        "Created-By: DockerLayerExporter",
                        "Built-Date: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                );
                FileUtils.writeLines(manifestFile, content);
                logger.debug("创建默认MANIFEST.MF: {}", manifestFile.getAbsolutePath());
            } catch (IOException e) {
                logger.error("创建默认MANIFEST.MF失败", e);
            }
        }
    }

    private void copyImageMetadata(DockerImage image, File targetDir) throws IOException {
        File configFile = new File(targetDir, "image_config.json");
        objectMapper.writeValue(configFile, image.getDockerConfig());

        File layersFile = new File(targetDir, "layer_ids.txt");
        List<String> layerIds = image.getLayers().stream()
                .map(DockerLayer::getId)
                .collect(Collectors.toList());
        FileUtils.writeLines(layersFile, layerIds);
    }

    private Map<String, String> removeDuplicateJars(File integrationDir) throws IOException {
        Map<String, String> jarFingerprints = new HashMap<>();

        Collection<File> jarFiles = FileUtils.listFiles(integrationDir, new String[]{"jar"}, true);
        logger.info("找到 {} 个JAR文件", jarFiles.size());

        for (File jarFile : jarFiles) {
            String fingerprint = calculateJarFingerprint(jarFile);

            if (jarFingerprints.containsKey(fingerprint)) {
                String existingPath = jarFingerprints.get(fingerprint);
                logger.debug("发现重复JAR: {} 与 {} 相同，删除后者", existingPath, jarFile.getAbsolutePath());
                jarFile.delete();
            } else {
                String relativePath = jarRecordManager.copyToPublicDir(jarFile, fingerprint);
                jarFingerprints.put(jarFile.getName(), relativePath);
            }
        }

        return jarFingerprints;
    }

    private File generateExportPackage(File integrationDir, DockerImage image, Map<String, String> jarManifest) throws IOException {
        File manifestFile = new File(integrationDir, JAR_MANIFEST_FILE);
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(manifestFile))) {
            writer.write("# JAR文件映射清单（原始路径 -> 公共目录路径）\n");
            writer.write("# 格式: 原始路径,公共路径\n");
            for (Map.Entry<String, String> entry : jarManifest.entrySet()) {
                writer.write(entry.getKey() + "," + entry.getValue() + "\n");
            }
        }
        logger.debug("生成JAR清单: {}", manifestFile.getAbsolutePath());

        File contentDir = new File(integrationDir, "content");
        File warFile = new File(integrationDir, EXPORT_WAR_NAME);
        try (FileOutputStream fos = new FileOutputStream(warFile);
             BufferedOutputStream bos = new BufferedOutputStream(fos);
             TarArchiveOutputStream tarOut = new TarArchiveOutputStream(bos, "UTF-8")) {
            tarOut.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            addDirToTar(contentDir, contentDir, tarOut);
        }

        logger.debug("生成内容WAR包: {}", warFile.getAbsolutePath());

        File exportInfoFile = new File(integrationDir, "export_info.json");
        Map<String, Object> exportInfo = new HashMap<>();
        exportInfo.put("imageName", image.getName());
        exportInfo.put("imageTag", image.getTag());
        exportInfo.put("exportTime", new Date());
        exportInfo.put("jarCount", jarManifest.size());
        exportInfo.put("warSize", warFile.length() / 1024 + "KB");
        Map<String, Boolean> criticalDirStatus = new HashMap<>();
        for (String dirName : CRITICAL_DIRECTORIES) {
            criticalDirStatus.put(dirName, new File(contentDir, dirName).exists());
        }
        exportInfo.put("criticalDirectories", criticalDirStatus);
        objectMapper.writeValue(exportInfoFile, exportInfo);

        return warFile;
    }

    /**
     * 递归添加目录到TAR（确保层级正确，无多余嵌套）
     */
    private void addDirToTar(File baseDir, File currentDir, TarArchiveOutputStream tarOut) throws IOException {
        File[] files = currentDir.listFiles();
        if (files == null) return;

        for (File file : files) {
            // 计算相对于contentDir的路径（确保WAR根目录直接包含关键目录）
            String entryName = baseDir.toPath().relativize(file.toPath()).toString()
                    .replace(File.separator, "/"); // 统一为Unix路径分隔符

            TarArchiveEntry entry = new TarArchiveEntry(file, entryName);

            if (file.isDirectory()) {
                // 确保空目录也被添加（如空的META-INF）
                entry.setSize(0);
                tarOut.putArchiveEntry(entry);
                tarOut.closeArchiveEntry();
                addDirToTar(baseDir, file, tarOut);
            } else {
                tarOut.putArchiveEntry(entry);
                try (FileInputStream fis = new FileInputStream(file)) {
                    IOUtils.copy(fis, tarOut);
                }
                tarOut.closeArchiveEntry();
            }
        }
    }

    private String calculateJarFingerprint(File jarFile) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (FileInputStream fis = new FileInputStream(jarFile)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = fis.read(buffer)) != -1) {
                    digest.update(buffer, 0, bytesRead);
                }
            }
            byte[] hash = digest.digest();
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            throw new IOException("计算JAR指纹失败: " + jarFile.getName(), e);
        }
    }

    private String calculateFileFingerprint(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (FileInputStream fis = new FileInputStream(file)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = fis.read(buffer)) != -1) {
                    digest.update(buffer, 0, bytesRead);
                }
            }
            byte[] hashBytes = digest.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : hashBytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256算法不支持", e);
        }
    }
}


//package com.icbc.sd.tmss.docker.diff.export;
//
//import com.fasterxml.jackson.databind.ObjectMapper;
//import com.fasterxml.jackson.databind.SerializationFeature;
//import com.icbc.sd.tmss.docker.diff.manager.JarRecordManager;
//import com.icbc.sd.tmss.docker.diff.manager.LayerRecordManager;
//import com.icbc.sd.tmss.docker.diff.model.DockerConfig;
//import com.icbc.sd.tmss.docker.diff.model.DockerImage;
//import com.icbc.sd.tmss.docker.diff.model.DockerLayer;
//import com.icbc.sd.tmss.docker.diff.model.JarRecord;
//import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
//import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
//import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
//import org.apache.commons.io.FileUtils;
//import org.apache.commons.io.IOUtils;
//import org.slf4j.Logger;
//import org.slf4j.LoggerFactory;
//
//import java.io.*;
//import java.nio.file.Files;
//import java.nio.file.StandardCopyOption;
//import java.security.MessageDigest;
//import java.security.NoSuchAlgorithmException;
//import java.text.SimpleDateFormat;
//import java.util.*;
//import java.util.stream.Collectors;
//
///**
// * 导出Docker镜像层到本地目录（优化版）
// * 核心功能：提取Jib层、整合目录、去重JAR、生成外发包及清单
// */
//public class DockerLayerExporter {
//    private static final Logger logger = LoggerFactory.getLogger(DockerLayerExporter.class);
//    private static final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
//    private static final String JAR_MANIFEST_FILE = "jar_manifest.txt";
//    private static final String PUBLIC_JAR_DIR_NAME = "public_jars"; // 公共JAR目录（内外网同步）
//    private static final String EXPORT_WAR_NAME = "exported_content.war";
//
//    private final File exportDir; // 根导出目录
//    private final LayerRecordManager localRecordManager; // 本地层记录管理器
//    private final JarRecordManager jarRecordManager; // JAR文件记录管理器
//    private final File publicJarDir; // 公共JAR存储目录（与外网同步）
//
//    /**
//     * 创建Docker层导出器
//     *
//     * @param exportDir 根导出目录
//     */
//    public DockerLayerExporter(File exportDir) {
//        this.exportDir = exportDir;
//        this.localRecordManager = new LayerRecordManager(exportDir);
//        this.jarRecordManager = new JarRecordManager(exportDir);
//        this.publicJarDir = new File(exportDir, PUBLIC_JAR_DIR_NAME);
//        if (!publicJarDir.exists()) {
//            publicJarDir.mkdirs();
//        }
//        logger.info("初始化导出器，公共JAR目录：{}", publicJarDir.getAbsolutePath());
//    }
//
//    /**
//     * 导出单个Docker镜像（对外接口）
//     */
//    public void export(DockerImage dockerImage) {
//        List<DockerImage> images = Collections.singletonList(dockerImage);
//        export(images);
//    }
//
//    /**
//     * 导出多个Docker镜像（批量处理）
//     */
//    public void export(List<DockerImage> dockerImages) {
//        try {
//            for (DockerImage image : dockerImages) {
//                logger.info("===== 开始处理镜像: {}:{} =====", image.getName(), image.getTag());
//
//                // 步骤1: 抽取jib-maven插件打的层（核心优化：增加层验证）
//                List<DockerLayer> jibLayers = extractJibLayers(image);
//                logger.info("步骤1完成：提取到{}个有效Jib层", jibLayers.size());
//                if (jibLayers.isEmpty()) {
//                    logger.warn("未找到Jib层，跳过当前镜像处理");
//                    continue;
//                }
//
//                // 步骤2: 整合Jib层到统一目录（优化：保留完整目录结构）
//                File integrationDir = integrateLayers(jibLayers, image);
//                logger.info("步骤2完成：层整合至目录: {}", integrationDir.getAbsolutePath());
//
//                // 步骤3: 去重JAR文件（优化：基于指纹去重，保留映射关系）
//                Map<String, String> jarManifest = removeDuplicateJars(integrationDir);
//                logger.info("步骤3完成：处理{}个JAR，去重后保留{}个唯一JAR",
//                        jarManifest.size(), jarRecordManager.getCurrentVersion());
//
//                // 步骤4: 生成外发WAR包和JAR清单（新增：规范输出格式）
//                File outputPackage = generateExportPackage(integrationDir, image, jarManifest);
//                logger.info("步骤4完成：生成外发包: {}\n", outputPackage.getAbsolutePath());
//            }
//        } catch (Exception e) {
//            logger.error("导出过程失败", e);
//            throw new RuntimeException("镜像导出异常", e);
//        }
//    }
//
//    // 步骤1: 抽取jib-maven插件打的层
//    private List<DockerLayer> extractJibLayers(DockerImage image) throws IOException {
//        List<DockerLayer> allLayers = image.getLayers();
//        DockerConfig config = image.getDockerConfig();
//        List<Map<String, Object>> history = config.getHistory();
//        if (history == null || history.isEmpty()) {
//            logger.warn("镜像历史记录为空，无法识别Jib层");
//            return Collections.emptyList();
//        }
//
//        // 从历史记录识别Jib层数量（author为Jib）
//        int jibLayerCount = 0;
//        for (int i = history.size() - 1; i >= 0; i--) {
//            String author = (String) history.get(i).get("author");
//            if ("Jib".equals(author)) {
//                jibLayerCount++;
//            } else {
//                break; // 非Jib层中断计数
//            }
//        }
//        logger.debug("历史记录中识别到{}个潜在Jib层", jibLayerCount);
//
//        // 从后向前取对应数量的层，并验证是否为有效Jib层
//        List<DockerLayer> jibLayers = new ArrayList<>();
//        int startIndex = Math.max(0, allLayers.size() - jibLayerCount);
//        for (int i = startIndex; i < allLayers.size(); i++) {
//            DockerLayer layer = allLayers.get(i);
//            if (isValidJibLayer(layer)) { // 增加有效性验证
//                jibLayers.add(layer);
//            } else {
//                logger.warn("层{}不符合Jib层特征，已过滤", layer.getId());
//            }
//        }
//
//        // 确保层顺序正确（按镜像构建顺序）
//        Collections.reverse(jibLayers);
//        return jibLayers;
//    }
//
//    /**
//     * 验证是否为有效Jib层（包含典型Jib目录结构）
//     */
//    private boolean isValidJibLayer(DockerLayer layer) throws IOException {
//        if (layer.getLayerTarFile() == null || !layer.getLayerTarFile().exists()) {
//            return false;
//        }
//
//        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(
//                new BufferedInputStream(new FileInputStream(layer.getLayerTarFile())))) {
//            TarArchiveEntry entry;
//            while ((entry = tarInput.getNextTarEntry()) != null) {
//                String entryName = entry.getName();
//                // Jib层典型目录结构：/app/、/libs/、/resources/或包含.jar
//                if (entryName.startsWith("app/") ||
//                        entryName.startsWith("libs/") ||
//                        entryName.startsWith("resources/") ||
//                        entryName.endsWith(".jar")) {
//                    return true;
//                }
//            }
//        }
//        return false;
//    }
//
//    // 步骤2: 整合Jib层到统一目录
//    private File integrateLayers(List<DockerLayer> jibLayers, DockerImage image) throws IOException {
//        // 生成唯一整合目录（镜像名+标签+时间戳）
//        String safeImageName = image.getName().replaceAll("[^a-zA-Z0-9_.-]", "_");
//        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
//        String dirName = String.format("%s_%s_%s", safeImageName, image.getTag(), timestamp);
//        File integrationDir = new File(exportDir, dirName);
//
//        // 清理旧目录（若存在）
//        if (integrationDir.exists()) {
//            FileUtils.deleteQuietly(integrationDir);
//        }
//        integrationDir.mkdirs();
//
//        // 整合所有层到content子目录
//        File contentDir = new File(integrationDir, "content");
//        contentDir.mkdirs();
//        logger.debug("开始整合{}个层到目录: {}", jibLayers.size(), contentDir);
//
//        for (DockerLayer layer : jibLayers) {
//            extractLayerToDir(layer, contentDir);
//        }
//
//        // 复制镜像元数据（供外网重建使用）
//        copyImageMetadata(image, integrationDir);
//        return integrationDir;
//    }
//
//    /**
//     * 将单个层解压到目标目录（保留完整目录结构）
//     */
//    private void extractLayerToDir(DockerLayer layer, File targetDir) throws IOException {
//        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(
//                new BufferedInputStream(new FileInputStream(layer.getLayerTarFile())))) {
//
//            TarArchiveEntry entry;
//            int extractedCount = 0;
//            while ((entry = tarInput.getNextTarEntry()) != null) {
//                File entryFile = new File(targetDir, entry.getName());
//
//                // 处理目录条目（原代码缺失，导致目录结构不完整）
//                if (entry.isDirectory()) {
//                    if (!entryFile.exists()) {
//                        entryFile.mkdirs();
//                    }
//                    continue;
//                }
//
//                // 处理文件条目
//                if (tarInput.canReadEntryData(entry)) {
//                    File parentDir = entryFile.getParentFile();
//                    if (!parentDir.exists()) {
//                        parentDir.mkdirs();
//                    }
//                    try (FileOutputStream fos = new FileOutputStream(entryFile)) {
//                        IOUtils.copy(tarInput, fos);
//                    }
//                    extractedCount++;
//                }
//            }
//            logger.debug("层{}解压完成，提取{}个文件", layer.getId(), extractedCount);
//        }
//    }
//
//    /**
//     * 复制镜像元数据（config和manifest）到整合目录
//     */
//    private void copyImageMetadata(DockerImage image, File targetDir) throws IOException {
//        // 保存镜像配置
//        File configFile = new File(targetDir, "image_config.json");
//        objectMapper.writeValue(configFile, image.getDockerConfig());
//
//        // 保存层ID清单
//        File layersFile = new File(targetDir, "layer_ids.txt");
//        List<String> layerIds = image.getLayers().stream()
//                .map(DockerLayer::getId)
//                .collect(Collectors.toList());
//        FileUtils.writeLines(layersFile, layerIds);
//    }
//
//    // 步骤3: 去除重复JAR文件（基于SHA-256指纹）
////    private Map<String, String> removeDuplicateJars(File integrationDir) throws IOException {
////        File contentDir = new File(integrationDir, "content");
////        Map<String, String> jarManifest = new HashMap<>(); // key: 原始路径, value: 公共目录相对路径
////
////        // 递归查找所有JAR文件
////        Collection<File> jarFiles = FileUtils.listFiles(
////                contentDir,
////                new String[]{"jar"},
////                true // 递归搜索子目录
////        );
////        logger.debug("找到{}个JAR文件待处理", jarFiles.size());
////
////        for (File jarFile : jarFiles) {
////            // 计算JAR指纹（SHA-256）
////            String fingerprint = calculateFileFingerprint(jarFile);
////            // 公共目录中JAR的存储路径
////            File publicJarFile = new File(publicJarDir, fingerprint + ".jar");
////            String relativePublicPath = PUBLIC_JAR_DIR_NAME + File.separator + publicJarFile.getName();
////
////            // 计算JAR在content中的相对路径（用于清单记录）
////            String relativeOriginalPath = contentDir.toPath()
////                    .relativize(jarFile.toPath())
////                    .toString()
////                    .replace(File.separator, "/"); // 统一路径分隔符
////
////            if (publicJarFile.exists()) {
////                // 重复JAR：删除content中的文件，记录映射关系
////                FileUtils.deleteQuietly(jarFile);
////                jarManifest.put(relativeOriginalPath, relativePublicPath);
////                logger.trace("重复JAR: {} -> 引用公共JAR: {}", relativeOriginalPath, relativePublicPath);
////            } else {
////                // 新JAR：复制到公共目录，保留原始文件（或创建软链接）
////                Files.copy(jarFile.toPath(), publicJarFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
////                jarManifest.put(relativeOriginalPath, relativePublicPath);
////                logger.trace("新JAR: {} -> 保存到公共目录: {}", relativeOriginalPath, relativePublicPath);
////            }
////        }
////
////        return jarManifest;
////    }
//
//    private Map<String, String> removeDuplicateJars(File integrationDir) throws IOException {
//        Map<String, String> jarFingerprints = new HashMap<>();
//
//        // 找到所有jar文件
//        Collection<File> jarFiles = FileUtils.listFiles(integrationDir, new String[]{"jar"}, true);
//        logger.info("找到 {} 个JAR文件", jarFiles.size());
//
//        // 为每个jar计算指纹，去除重复
//        for (File jarFile : jarFiles) {
//            String fingerprint = calculateJarFingerprint(jarFile);
//
//            if (jarFingerprints.containsKey(fingerprint)) {
//                // 发现重复jar，删除当前文件
//                String existingPath = jarFingerprints.get(fingerprint);
//                logger.debug("发现重复JAR: {} 与 {} 相同，删除后者", existingPath, jarFile.getAbsolutePath());
//                jarFile.delete();
//            } else {
//                // 记录jar的指纹和路径
//                String relativePath = jarRecordManager.copyToPublicDir(jarFile, fingerprint);
//                jarFingerprints.put(jarFile.getName(), relativePath);
//            }
//        }
//
//        return jarFingerprints;
//    }
//
//    // 步骤4: 生成外发WAR包和JAR清单
//    private File generateExportPackage(File integrationDir, DockerImage image, Map<String, String> jarManifest) throws IOException {
//        // 1. 生成JAR清单文件（记录原始路径与公共JAR的映射）
//        File manifestFile = new File(integrationDir, JAR_MANIFEST_FILE);
//        try (BufferedWriter writer = new BufferedWriter(new FileWriter(manifestFile))) {
//            writer.write("# JAR文件映射清单（原始路径 -> 公共目录路径）\n");
//            writer.write("# 格式: 原始路径,公共路径\n");
//            for (Map.Entry<String, String> entry : jarManifest.entrySet()) {
//                writer.write(entry.getKey() + "," + entry.getValue() + "\n");
//            }
//        }
//        logger.debug("生成JAR清单: {}", manifestFile.getAbsolutePath());
//
//        // 2. 将content目录打包为WAR（不含重复JAR，外网通过清单从公共目录获取）
//        File contentDir = new File(integrationDir, "content");
//        File warFile = new File(integrationDir, EXPORT_WAR_NAME);
//        try (FileOutputStream fos = new FileOutputStream(warFile);
//             BufferedOutputStream bos = new BufferedOutputStream(fos);
//             TarArchiveOutputStream tarOut = new TarArchiveOutputStream(bos, "UTF-8")) {
//            tarOut.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
//            // 递归添加content目录下的文件到WAR
//            addDirToTar(contentDir, contentDir, tarOut);
//        }
//
//        logger.debug("生成内容WAR包: {}", warFile.getAbsolutePath());
//
//        // 3. 生成导出信息文件
//        File exportInfoFile = new File(integrationDir, "export_info.json");
//        Map<String, Object> exportInfo = new HashMap<>();
//        exportInfo.put("imageName", image.getName());
//        exportInfo.put("imageTag", image.getTag());
//        exportInfo.put("exportTime", new Date());
//        exportInfo.put("jarCount", jarManifest.size());
//        exportInfo.put("warSize", warFile.length() / 1024 + "KB");
//        objectMapper.writeValue(exportInfoFile, exportInfo);
//
//        return warFile;
//    }
//
//    /**
//     * 将目录递归添加到TAR输出流（用于生成WAR包）
//     */
//    private void addDirToTar(File baseDir, File currentDir, TarArchiveOutputStream tarOut) throws IOException {
//
//        File[] files = currentDir.listFiles();
//        if (files == null) return;
//
//        for (File file : files) {
//            String entryName = baseDir.toPath().relativize(file.toPath()).toString();
//            TarArchiveEntry entry = new TarArchiveEntry(file, entryName);
//
//            if (file.isDirectory()) {
//                tarOut.putArchiveEntry(entry);
//                tarOut.closeArchiveEntry();
//                addDirToTar(baseDir, file, tarOut); // 递归处理子目录
//            } else {
//                tarOut.putArchiveEntry(entry);
//                try (FileInputStream fis = new FileInputStream(file)) {
//                    IOUtils.copy(fis, tarOut);
//                }
//                tarOut.closeArchiveEntry();
//            }
//        }
//    }
//    /**
//     * 计算JAR文件的指纹
//     */
//    private String calculateJarFingerprint(File jarFile) throws IOException {
//        try {
//            MessageDigest digest = MessageDigest.getInstance("SHA-256");
//            try (FileInputStream fis = new FileInputStream(jarFile)) {
//                byte[] buffer = new byte[8192];
//                int bytesRead;
//                while ((bytesRead = fis.read(buffer)) != -1) {
//                    digest.update(buffer, 0, bytesRead);
//                }
//            }
//            byte[] hash = digest.digest();
//            StringBuilder hexString = new StringBuilder();
//            for (byte b : hash) {
//                String hex = Integer.toHexString(0xff & b);
//                if (hex.length() == 1) {
//                    hexString.append('0');
//                }
//                hexString.append(hex);
//            }
//            return hexString.toString();
//        } catch (Exception e) {
//            throw new IOException("计算JAR指纹失败: " + jarFile.getName(), e);
//        }
//    }
//    /**
//     * 计算文件SHA-256指纹
//     */
//    private String calculateFileFingerprint(File file) throws IOException {
//        try {
//            MessageDigest digest = MessageDigest.getInstance("SHA-256");
//            try (FileInputStream fis = new FileInputStream(file)) {
//                byte[] buffer = new byte[8192];
//                int bytesRead;
//                while ((bytesRead = fis.read(buffer)) != -1) {
//                    digest.update(buffer, 0, bytesRead);
//                }
//            }
//            byte[] hashBytes = digest.digest();
//            // 转换为十六进制字符串
//            StringBuilder sb = new StringBuilder();
//            for (byte b : hashBytes) {
//                sb.append(String.format("%02x", b));
//            }
//            return sb.toString();
//        } catch (NoSuchAlgorithmException e) {
//            throw new RuntimeException("SHA-256算法不支持", e);
//        }
//    }
//}

//package com.icbc.sd.tmss.docker.diff.export;
//
//import com.fasterxml.jackson.databind.ObjectMapper;
//import com.fasterxml.jackson.databind.SerializationFeature;
//import com.icbc.sd.tmss.docker.diff.manager.JarRecordManager;
//import com.icbc.sd.tmss.docker.diff.manager.LayerRecordManager;
//import com.icbc.sd.tmss.docker.diff.model.DockerConfig;
//import com.icbc.sd.tmss.docker.diff.model.DockerImage;
//import com.icbc.sd.tmss.docker.diff.model.DockerLayer;
//import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
//import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
//import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
//import org.apache.commons.io.FileUtils;
//import org.apache.commons.io.IOUtils;
//import org.slf4j.Logger;
//import org.slf4j.LoggerFactory;
//
//import java.io.*;
//import java.security.MessageDigest;
//import java.security.NoSuchAlgorithmException;
//import java.text.SimpleDateFormat;
//import java.util.*;
//import java.util.zip.GZIPOutputStream;
//import java.util.zip.ZipEntry;
//import java.util.zip.ZipInputStream;
//
///**
// * 导出Docker镜像层到本地目录
// */
//public class DockerLayerExporter {
//    private static final Logger logger = LoggerFactory.getLogger(DockerLayerExporter.class);
//    private static final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
//
//    private File exportDir; // 导出目录
//    private LayerRecordManager localRecordManager; // 本地层记录管理器
//    private JarRecordManager jarRecordManager; // JAR文件记录管理器
//
//    /**
//     * 创建一个新的Docker层导出器
//     *
//     * @param exportDir 导出目录
//     */
//    public DockerLayerExporter(File exportDir) {
//        this.exportDir = exportDir;
//        this.localRecordManager = new LayerRecordManager(exportDir);
//        this.jarRecordManager = new JarRecordManager(exportDir);
//    }
//
//    /**
//     * 导出Docker镜像
//     *
//     * @param dockerImage 要导出的Docker镜像
//     * @return 包含导出信息的目录
//     * @throws IOException 如果导出过程中发生IO错误
//     */
//    public void export(DockerImage dockerImage) {
//        List<DockerImage> dockerImages = new ArrayList<>();
//        dockerImages.add(dockerImage);
//
//        export(dockerImages);
//    }
//
//    /**
//     * 导出Docker镜像 - JAR优化版本
//     *
//     * @param dockerImages 要导出的Docker镜像列表
//     */
//    public void export(List<DockerImage> dockerImages) {
//        try {
//            for (DockerImage image : dockerImages) {
//                logger.info("开始处理镜像: {}", image.getName() + ":" + image.getTag());
//                List<DockerLayer> layers = image.getLayers();
//
//                // 步骤1: 抽取jib-maven插件打的几层
//                List<DockerLayer> jibLayers = extractJibLayers(image, layers);
//                logger.info("找到 {} 个jib相关层", jibLayers.size());
//
//                // 步骤2: 整合进一个目录中
//                File integrationDir = integrateLayersIntoDirectory(image, jibLayers);
//                logger.info("层文件整合到目录: {}", integrationDir.getAbsolutePath());
//
//                // 步骤3: 将重复的jar去掉
//                Map<String, String> jarFingerprints = removeDuplicateJars(integrationDir);
//                logger.info("处理了 {} 个JAR文件，去除重复", jarFingerprints.size());
////
//                // 步骤4: 形成最终外发的war和一个重复jar的清单
//                File outputResult = createDuplicateJarManifest(image, integrationDir, jarFingerprints);
//                logger.info("生成最终输出: {}", outputResult.getAbsolutePath());
////
////                // 步骤5: 压缩上一步的输出文件，并加密
////                File finalOutput = compressAndEncrypt(outputResult);
////                logger.info("最终加密输出: {}", finalOutput.getAbsolutePath());
//            }
//        } catch (Exception e) {
//            logger.error("导出过程中发生错误", e);
//            throw new RuntimeException("导出失败", e);
//        }
//    }
//
//    /**
//     * 步骤1: 抽取jib-maven插件打的几层
//     * jib层通常包含应用jar、依赖jar、resources等
//     */
//    private List<DockerLayer> extractJibLayers(DockerImage image, List<DockerLayer> layers) throws IOException {
//        List<DockerLayer> jibLayers = new ArrayList<>();
//
//        DockerConfig dockerConfig = image.getDockerConfig();
//        List<Map<String, Object>> history = dockerConfig.getHistory();
//
//        int jibNum = 0;
//        for (int i = history.size() - 1; i >= 0; i--) {
//            Map<String, Object> item = history.get(i);
//            String author = (String) item.get("author");
//            if ("Jib".equals(author)) {
//                jibNum++;
//            } else {
//                break;
//            }
//        }
//
//        for (int i = 0, j = layers.size() - 1; i < jibNum && j >= 0; i++, j--) {
//            DockerLayer dockerLayer = layers.get(j);
//            //TODO isJib
//            jibLayers.add(dockerLayer);
//        }
//
//        Collections.reverse(jibLayers);
//
//        return jibLayers;
//    }
//
//    /**
//     * 判断是否为jib层（包含jar文件或典型的jib目录结构）
//     */
//    private boolean isJibLayer(DockerLayer layer) throws IOException {
//        if (layer.getLayerTarFile() == null || !layer.getLayerTarFile().exists()) {
//            return false;
//        }
//
//        String layerId = layer.getId();
//        String fingerprint = layer.getFingerprint();
//
//
//        // 简单的启发式检查：包含jar文件或app目录
//        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(
//                new BufferedInputStream(new FileInputStream(layer.getLayerTarFile())))) {
//
//            TarArchiveEntry entry;
//            while ((entry = tarInput.getNextTarEntry()) != null) {
//                String entryName = entry.getName();
//                // 检查是否包含常见的jib目录结构
//                if (entryName.contains("/app/") ||
//                        entryName.contains("/libs/") ||
//                        entryName.contains("/resources/") ||
//                        entryName.endsWith(".jar")) {
//                    return true;
//                }
//            }
//        }
//
//        return false;
//    }
//
//    /**
//     * 步骤2: 整合进一个目录中
//     */
//    private File integrateLayersIntoDirectory(DockerImage image, List<DockerLayer> jibLayers) throws IOException {
//        String imageName = image.getName();
//        String safeName = imageName.replace('/', '_');
//        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
//        String exportDirName = safeName + "-" + image.getTag() + "_" + timestamp;
//
//        File integrationDir = new File(exportDir, exportDirName);
//        if (integrationDir.exists()) {
//            FileUtils.deleteDirectory(integrationDir);
//        }
//
//        integrationDir.mkdirs();
//
//        logger.info("开始整合 {} 个层到目录: {}", jibLayers.size(), integrationDir.getAbsolutePath());
//
//        File contentDir = new File(integrationDir, "content");
//        contentDir.mkdirs();
//
//        for (DockerLayer layer : jibLayers) {
//            logger.info("整合层：" + layer.getId());
//            extractLayerToDirectory(layer, contentDir);
//        }
//
//        return integrationDir;
//    }
//
//    /**
//     * 将单个层解压到指定目录
//     */
//    private void extractLayerToDirectory(DockerLayer layer, File targetDir) throws IOException {
//        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(
//                new BufferedInputStream(new FileInputStream(layer.getLayerTarFile())))) {
//
//            TarArchiveEntry entry;
//            while ((entry = tarInput.getNextTarEntry()) != null) {
//                if (!tarInput.canReadEntryData(entry) || entry.isDirectory()) {
//                    continue;
//                }
//
//                logger.info("提取应用层tar条目：" + entry.getName());
//
//                File outputFile = new File(targetDir, entry.getName());
//                File parent = outputFile.getParentFile();
//                if (!parent.exists()) {
//                    parent.mkdirs();
//                }
//
//                try (FileOutputStream fos = new FileOutputStream(outputFile)) {
//                    IOUtils.copy(tarInput, fos);
//                }
//            }
//        }
//    }
//
//    /**
//     * 步骤3: 将重复的jar去掉
//     */
//    private Map<String, String> removeDuplicateJars(File integrationDir) throws IOException {
//        Map<String, String> jarFingerprints = new HashMap<>();
//
//        // 找到所有jar文件
//        Collection<File> jarFiles = FileUtils.listFiles(integrationDir, new String[]{"jar"}, true);
//        logger.info("找到 {} 个JAR文件", jarFiles.size());
//
//        // 为每个jar计算指纹，去除重复
//        for (File jarFile : jarFiles) {
//            String fingerprint = calculateJarFingerprint(jarFile);
//
//            if (jarFingerprints.containsKey(fingerprint)) {
//                // 发现重复jar，删除当前文件
//                String existingPath = jarFingerprints.get(fingerprint);
//                logger.debug("发现重复JAR: {} 与 {} 相同，删除后者", existingPath, jarFile.getAbsolutePath());
//                jarFile.delete();
//            } else {
//                // 记录jar的指纹和路径
//                String relativePath = jarRecordManager.copyToPublicDir(jarFile, fingerprint);
//                jarFingerprints.put(jarFile.getName(), relativePath);
//            }
//        }
//
//        return jarFingerprints;
//    }
//
//    /**
//     * 计算JAR文件的指纹
//     */
//    private String calculateJarFingerprint(File jarFile) throws IOException {
//        try {
//            MessageDigest digest = MessageDigest.getInstance("SHA-256");
//            try (FileInputStream fis = new FileInputStream(jarFile)) {
//                byte[] buffer = new byte[8192];
//                int bytesRead;
//                while ((bytesRead = fis.read(buffer)) != -1) {
//                    digest.update(buffer, 0, bytesRead);
//                }
//            }
//            byte[] hash = digest.digest();
//            StringBuilder hexString = new StringBuilder();
//            for (byte b : hash) {
//                String hex = Integer.toHexString(0xff & b);
//                if (hex.length() == 1) {
//                    hexString.append('0');
//                }
//                hexString.append(hex);
//            }
//            return hexString.toString();
//        } catch (Exception e) {
//            throw new IOException("计算JAR指纹失败: " + jarFile.getName(), e);
//        }
//    }
//
//    /**
//     * 步骤4: 形成重复jar的清单
//     */
//    private File createDuplicateJarManifest(DockerImage image, File integrationDir, Map<String, String> jarFingerprints) throws IOException {
//        // 创建JAR清单文件
//        File manifestFile = new File(integrationDir, "jar_manifest.json");
//        createJarManifest(jarFingerprints, manifestFile);
//
//        logger.info("创建WAR文件: {}", integrationDir.getAbsolutePath());
//        logger.info("创建JAR清单: {}", manifestFile.getAbsolutePath());
//
//        return manifestFile;
//    }
//
//    /**
//     * 从目录创建WAR文件
//     */
//    private void createWarFromDirectory(File sourceDir, File warFile) throws IOException {
//        try (TarArchiveOutputStream tarOutput = new TarArchiveOutputStream(
//                new BufferedOutputStream(new FileOutputStream(warFile)))) {
//
//            addDirectoryToTar(tarOutput, sourceDir, "");
//        }
//    }
//
//    /**
//     * 递归添加目录到tar文件
//     */
//    private void addDirectoryToTar(TarArchiveOutputStream tarOutput, File dir, String basePath) throws IOException {
//        File[] files = dir.listFiles();
//        if (files != null) {
//            for (File file : files) {
//                String entryName = basePath + file.getName();
//
//                if (file.isDirectory()) {
//                    addDirectoryToTar(tarOutput, file, entryName + "/");
//                } else {
//                    TarArchiveEntry entry = new TarArchiveEntry(file, entryName);
//                    tarOutput.putArchiveEntry(entry);
//
//                    try (FileInputStream fis = new FileInputStream(file)) {
//                        IOUtils.copy(fis, tarOutput);
//                    }
//
//                    tarOutput.closeArchiveEntry();
//                }
//            }
//        }
//    }
//
//    /**
//     * 创建JAR清单文件
//     */
//    private void createJarManifest(Map<String, String> jarFingerprints, File manifestFile) throws IOException {
//        Map<String, Object> manifest = new HashMap<>();
//        manifest.put("jar_count", jarFingerprints.size());
//        manifest.put("jars", jarFingerprints);
//        manifest.put("created_time", new Date().toString());
//
//        objectMapper.writeValue(manifestFile, manifest);
//    }
//
//    /**
//     * 步骤5: 压缩上一步的输出文件，并加密
//     */
//    private File compressAndEncrypt(File outputDir) throws IOException {
//        String dirName = outputDir.getName();
//        File compressedFile = new File(exportDir, dirName + ".tar.gz");
//
//        // 压缩
//        try (TarArchiveOutputStream tarOutput = new TarArchiveOutputStream(
//                new GZIPOutputStream(new FileOutputStream(compressedFile)))) {
//
//            addDirectoryToTar(tarOutput, outputDir, "");
//        }
//
//        logger.info("压缩完成: {}", compressedFile.getAbsolutePath());
//
//        // 简单的加密（实际项目中应使用更强的加密）
//        File encryptedFile = new File(exportDir, dirName + ".encrypted");
//        encryptFile(compressedFile, encryptedFile);
//
//        // 清理临时文件
//        compressedFile.delete();
//
//        return encryptedFile;
//    }
//
//    /**
//     * 简单的文件加密（示例实现）
//     */
//    private void encryptFile(File sourceFile, File targetFile) throws IOException {
//        // 简单的XOR加密（仅作示例，实际项目应使用AES等）
//        byte[] key = "DockerLayerExporter2024".getBytes();
//
//        try (FileInputStream fis = new FileInputStream(sourceFile);
//             FileOutputStream fos = new FileOutputStream(targetFile)) {
//
//            byte[] buffer = new byte[8192];
//            int bytesRead;
//            int keyIndex = 0;
//
//            while ((bytesRead = fis.read(buffer)) != -1) {
//                for (int i = 0; i < bytesRead; i++) {
//                    buffer[i] ^= key[keyIndex % key.length];
//                    keyIndex++;
//                }
//                fos.write(buffer, 0, bytesRead);
//            }
//        }
//
//        logger.info("加密完成: {}", targetFile.getAbsolutePath());
//    }
//
//    /**
//     * 递归查找目录中的所有JAR文件，并计算它们的指纹
//     *
//     * @param directory       要搜索的目录
//     * @param jarFingerprints JAR文件映射（JAR文件名 -> SHA-256指纹）
//     * @throws IOException 如果计算指纹过程中发生IO错误
//     */
//    private void findJarFiles(File directory, Map<String, String> jarFingerprints) throws IOException {
//        if (!directory.isDirectory()) {
//            return;
//        }
//
//        File[] files = directory.listFiles();
//        if (files == null) {
//            return;
//        }
//
//        for (File file : files) {
//            if (file.isDirectory()) {
//                findJarFiles(file, jarFingerprints);
//            } else if (file.getName().toLowerCase().endsWith(".jar")) {
//                // 计算JAR文件的SHA-256指纹
//                String fingerprint = calculateFileFingerprint(file);
//
//                // 分析JAR文件的内容，提取主要信息
//                String jarInfo = analyzeJarContent(file);
//
//                // 使用相对路径作为键
//                String relativePath = file.getAbsolutePath()
//                        .substring(directory.getParentFile().getAbsolutePath().length() + 1);
//                jarFingerprints.put(relativePath + " [" + jarInfo + "]", fingerprint);
//            }
//        }
//    }
//
//    /**
//     * 计算文件的SHA-256指纹
//     *
//     * @param file 要计算指纹的文件
//     * @return SHA-256指纹
//     * @throws IOException 如果计算过程中发生IO错误
//     */
//    private String calculateFileFingerprint(File file) throws IOException {
//        try {
//            MessageDigest digest = MessageDigest.getInstance("SHA-256");
//            try (FileInputStream fis = new FileInputStream(file)) {
//                byte[] buffer = new byte[8192];
//                int bytesRead;
//                while ((bytesRead = fis.read(buffer)) != -1) {
//                    digest.update(buffer, 0, bytesRead);
//                }
//            }
//            byte[] hash = digest.digest();
//            StringBuilder hexString = new StringBuilder();
//            for (byte b : hash) {
//                String hex = Integer.toHexString(0xff & b);
//                if (hex.length() == 1) {
//                    hexString.append('0');
//                }
//                hexString.append(hex);
//            }
//            return hexString.toString();
//        } catch (NoSuchAlgorithmException e) {
//            throw new RuntimeException("SHA-256算法不可用", e);
//        }
//    }
//
//    /**
//     * 分析JAR文件的内容，提取主要信息
//     *
//     * @param jarFile JAR文件
//     * @return JAR文件的主要信息
//     */
//    private String analyzeJarContent(File jarFile) {
//        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(jarFile))) {
//            ZipEntry entry;
//            String version = "unknown";
//            String groupId = "unknown";
//            String artifactId = "unknown";
//
//            while ((entry = zis.getNextEntry()) != null) {
//                String name = entry.getName();
//
//                // 检查是否是Maven POM属性文件
//                if (name.startsWith("META-INF/maven/") && name.endsWith("/pom.properties")) {
//                    java.util.Properties props = new java.util.Properties();
//                    props.load(zis);
//
//                    version = props.getProperty("version", version);
//                    groupId = props.getProperty("groupId", groupId);
//                    artifactId = props.getProperty("artifactId", artifactId);
//
//                    // 找到POM属性后退出循环
//                    break;
//                }
//            }
//
//            return artifactId + "-" + version;
//        } catch (IOException e) {
//            return "unknown";
//        }
//    }
//}