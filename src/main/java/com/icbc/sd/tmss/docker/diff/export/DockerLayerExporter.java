package com.icbc.sd.tmss.docker.diff.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.icbc.sd.tmss.docker.diff.manager.JarRecordManager;
import com.icbc.sd.tmss.docker.diff.manager.LayerRecordManager;
import com.icbc.sd.tmss.docker.diff.model.DockerConfig;
import com.icbc.sd.tmss.docker.diff.model.DockerImage;
import com.icbc.sd.tmss.docker.diff.model.DockerLayer;
import com.icbc.sd.tmss.docker.diff.model.JarInfo;
import com.icbc.sd.tmss.docker.diff.model.VersionInfo;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 导出Docker镜像层到本地目录，带有精确版本控制功能
 */
public class DockerLayerExporter {
    private static final Logger logger = LoggerFactory.getLogger(DockerLayerExporter.class);
    private static final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private File exportDir; // 导出目录
    private LayerRecordManager localRecordManager; // 本地层记录管理器
    private JarRecordManager jarRecordManager; // JAR文件记录管理器
    private boolean requireWebAppStructure; // 是否要求必须存在标准Web应用结构
    private String alternativeWarSourceDir; // 当找不到标准Web结构时，用于生成WAR的备选目录
    private File versionHistoryDir; // 版本历史记录根目录

    /**
     * 创建一个新的Docker层导出器
     *
     * @param exportDir 导出目录
     */
    public DockerLayerExporter(File exportDir) {
        this(exportDir, true, null);
    }

    /**
     * 创建一个新的Docker层导出器，允许配置Web应用相关选项
     */
    public DockerLayerExporter(File exportDir, boolean requireWebAppStructure, String alternativeWarSourceDir) {
        this.exportDir = exportDir;
//        this.localRecordManager = new LayerRecordManager(exportDir);
        this.jarRecordManager = new JarRecordManager(exportDir);
        this.requireWebAppStructure = requireWebAppStructure;
        this.alternativeWarSourceDir = alternativeWarSourceDir;

        // 初始化版本历史记录目录
        this.versionHistoryDir = new File(exportDir, "versions");
        if (!this.versionHistoryDir.exists()) {
            this.versionHistoryDir.mkdirs();
        }
    }

    /**
     * 导出Docker镜像
     */
    public void export(DockerImage dockerImage) {
        List<DockerImage> dockerImages = new ArrayList<>();
        dockerImages.add(dockerImage);
        export(dockerImages);
    }

    /**
     * 导出Docker镜像 - 包含版本控制功能
     */
    public void export(List<DockerImage> dockerImages) {
        try {
            for (DockerImage image : dockerImages) {
                logger.info("开始处理镜像: {}", image.getName() + ":" + image.getTag());
                List<DockerLayer> layers = image.getLayers();

                // 步骤1: 抽取jib-maven插件打的几层
                List<DockerLayer> jibLayers = extractJibLayers(image, layers);
                logger.info("找到 {} 个jib相关层", jibLayers.size());

                // 步骤2: 整合进一个目录中
                File integrationDir = integrateLayersIntoDirectory(image, jibLayers);
                logger.info("层文件整合到目录: {}", integrationDir.getAbsolutePath());

                // 步骤3: 基于版本控制处理JAR文件
                VersionInfo versionInfo = processJarsWithVersionControl(integrationDir, image);
                logger.info("版本控制处理完成: 版本号={}, 总JAR数={}, 保留JAR数={}, 移除重复JAR数={}",
                        versionInfo.getVersionNumber(),
                        versionInfo.getAllJarInfos().size(),  // 所有JAR数量
                        versionInfo.getRetainedJarCount(),
                        versionInfo.getRemovedJarCount());

                // 步骤4: 生成WAR包和清单文件
                File outputResult = createWarAndManifest(image, integrationDir, versionInfo);
                logger.info("生成最终输出: {}", outputResult.getAbsolutePath());
            }
        } catch (Exception e) {
            logger.error("导出过程中发生错误", e);
            throw new RuntimeException("导出失败", e);
        }
    }



    /**
     * 步骤1: 抽取jib-maven插件打的几层
     */
    private List<DockerLayer> extractJibLayers(DockerImage image, List<DockerLayer> layers) throws IOException {
        List<DockerLayer> jibLayers = new ArrayList<>();

        DockerConfig dockerConfig = image.getDockerConfig();
        List<Map<String, Object>> history = dockerConfig.getHistory();

        int jibNum = 0;
        for (int i = history.size() - 1; i >= 0; i--) {
            Map<String, Object> item = history.get(i);
            String author = (String) item.get("author");
            if ("Jib".equals(author)) {
                jibNum++;
            } else {
                break;
            }
        }

        for (int i = 0, j = layers.size() - 1; i < jibNum && j >= 0; i++, j--) {
            DockerLayer dockerLayer = layers.get(j);
            jibLayers.add(dockerLayer);
        }

        Collections.reverse(jibLayers);

        return jibLayers;
    }

    /**
     * 步骤2: 整合层到目录中
     */
    private File integrateLayersIntoDirectory(DockerImage image, List<DockerLayer> jibLayers) throws IOException {
        String imageName = image.getName();
        String safeName = imageName.replace('/', '_');
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        String exportDirName = safeName + "-" + image.getTag() + "_" + timestamp;

        File integrationDir = new File(exportDir, exportDirName);
        if (integrationDir.exists()) {
            FileUtils.deleteDirectory(integrationDir);
        }
        integrationDir.mkdirs();

        logger.info("开始整合 {} 个层到目录: {}", jibLayers.size(), integrationDir.getAbsolutePath());

        File contentDir = new File(integrationDir, "content");
        contentDir.mkdirs();

        // 解压层文件到content目录
        for (DockerLayer layer : jibLayers) {
            logger.info("整合层：" + layer.getId());
            extractLayerToDirectory(layer, contentDir);
        }

        return integrationDir;
    }

    /**
     * 将单个层解压到指定目录
     */
    private void extractLayerToDirectory(DockerLayer layer, File targetDir) throws IOException {
        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(
                new BufferedInputStream(new FileInputStream(layer.getLayerTarFile())))) {

            TarArchiveEntry entry;
            while ((entry = tarInput.getNextTarEntry()) != null) {
                if (!tarInput.canReadEntryData(entry)) {
                    continue;
                }

                File outputFile = new File(targetDir, entry.getName());
                File parent = outputFile.getParentFile();
                if (!parent.exists()) {
                    parent.mkdirs();
                }

                if (entry.isDirectory()) {
                    if (!outputFile.exists()) {
                        outputFile.mkdirs();
                    }
                } else {
                    try (FileOutputStream fos = new FileOutputStream(outputFile)) {
                        IOUtils.copy(tarInput, fos);
                    }
                }
            }
        }
    }


    /**
     * 步骤3: 基于版本控制处理JAR文件
     */
    private VersionInfo processJarsWithVersionControl(File integrationDir, DockerImage image) throws IOException {
        // 为每个镜像创建独立的版本目录
//        String imageIdentifier = image.getName().replace('/', '_') + "-" + image.getTag();
//        File imageVersionDir = new File(versionHistoryDir, imageIdentifier);
//        if (!imageVersionDir.exists()) {
//            imageVersionDir.mkdirs();
//        }

        // 读取current_version获取记录的版本号
//        File currentVersionFile = new File(imageVersionDir, "current_version.txt");
        File currentVersionFile = new File(versionHistoryDir, "current_version");

        int previousVersion = 0;
        if (currentVersionFile.exists()) {
            try (BufferedReader reader = new BufferedReader(new FileReader(currentVersionFile))) {
                String versionStr = reader.readLine();
                if (versionStr != null && !versionStr.trim().isEmpty()) {
                    previousVersion = Integer.parseInt(versionStr.trim());
                }
            } catch (NumberFormatException e) {
                logger.warn("current_version内容无效，使用默认版本0", e);
                previousVersion = 0;
            }
        }

        // 确定当前版本号
        int currentVersion = previousVersion + 1;
//        logger.info("处理JAR版本控制: 镜像={}, 记录版本={}, 当前版本={}",
//                imageIdentifier, previousVersion, currentVersion);
        logger.info("处理JAR版本控制: 镜像={}, 记录版本={}, 当前版本={}",
                versionHistoryDir, previousVersion, currentVersion);
        // 读取上一版本的所有JAR指纹
        Map<String, String> previousAllJarFingerprints = new HashMap<>();
        if (previousVersion > 0) {
//            previousAllJarFingerprints = loadVersionFingerprints(imageVersionDir, previousVersion);
            previousAllJarFingerprints = loadVersionFingerprints(versionHistoryDir, previousVersion);
            logger.info("已加载上一版本({})的所有JAR指纹，共{}条",
                    previousVersion, previousAllJarFingerprints.size());
        }

        // 收集当前所有JAR文件（包括重复的）
        Collection<File> jarFiles = FileUtils.listFiles(integrationDir, new String[]{"jar"}, true);
        logger.info("发现{}个JAR文件需要处理", jarFiles.size());

        // 存储当前版本的所有JAR详细信息（包括重复的，用于jar_manifest.json）
        Map<String, JarInfo> allJarInfos = new HashMap<>();
        // 存储当前版本的所有JAR指纹映射（用于version.json）
        Map<String, String> allJarFingerprints = new HashMap<>();
        // 存储当前版本保留的JAR指纹（用于实际打包）
        Map<String, String> retainedJarFingerprints = new HashMap<>();
        // 用于检测同一版本内的重复
        Map<String, String> fingerprintIndex = new HashMap<>();

        int retainedCount = 0;
        int removedCount = 0;

        // 处理当前发现的JAR文件
        for (File jarFile : jarFiles) {
            String fingerprint = calculateJarFingerprint(jarFile);
            String originalPath = jarFile.getAbsolutePath();
            String relativePath = originalPath.substring(integrationDir.getAbsolutePath().length() + 1);
            String fileName = jarFile.getName();
            String publicPath = null;

            // 检查是否与上一版本重复
            boolean isPreviousDuplicate = previousAllJarFingerprints.containsValue(fingerprint);

            // 检查同一版本内是否重复
            boolean isCurrentDuplicate = fingerprintIndex.containsValue(fingerprint);

            // 确定JAR处理方式
            if (isPreviousDuplicate || isCurrentDuplicate) {
                // 重复JAR - 移除文件但保留记录
                removedCount++;
                FileUtils.deleteQuietly(jarFile);
                if (isPreviousDuplicate) {
                    logger.debug("与上一版本重复，移除文件但保留记录: {}", relativePath);
                } else {
                    logger.debug("同一版本内重复，移除文件但保留记录: {}", relativePath);
                }
            } else {
                // 新JAR - 保留文件并记录
                retainedCount++;

                // 1. 获取绝对路径
                String absolutePublicPath = jarRecordManager.copyToPublicDir(jarFile, fingerprint);
                // 2. 转换为相对于integrationDir的相对路径
                File publicFile = new File(absolutePublicPath);
                File baseDir = integrationDir; // 基准目录（jar_manifest.json所在目录）
                String relativePublicPath = baseDir.toPath().relativize(publicFile.toPath()).toString();
                publicPath = relativePublicPath;

                retainedJarFingerprints.put(relativePath, fingerprint);
                fingerprintIndex.put(relativePath, fingerprint);
                logger.debug("保留JAR并记录: {}", relativePath);
            }

            // 无论是否重复，都记录到所有JAR信息中
            allJarInfos.put(relativePath, new JarInfo(originalPath, fingerprint, publicPath, fileName,
                    !isPreviousDuplicate && !isCurrentDuplicate));
            allJarFingerprints.put(relativePath, fingerprint);
        }

        // 保存当前版本的所有JAR指纹（仅路径和指纹，用于version.json）
//        saveVersionFingerprints(imageVersionDir, currentVersion, allJarFingerprints);
        saveVersionFingerprints(versionHistoryDir, currentVersion, allJarFingerprints);

        logger.info("已保存当前版本({})的所有JAR指纹，共{}条（包含重复项）",
                currentVersion, allJarFingerprints.size());

        // 更新current_version记录当前版本
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(currentVersionFile))) {
            writer.write(String.valueOf(currentVersion));
        }
        logger.info("已更新当前版本记录: {}", currentVersion);

        return new VersionInfo(currentVersion, previousVersion,
                allJarInfos, allJarFingerprints, retainedJarFingerprints,
                retainedCount, removedCount);
    }

    /**
     * 加载指定版本的所有JAR指纹（仅路径和指纹）
     */
    private Map<String, String> loadVersionFingerprints(File versionDir, int version) throws IOException {
        File versionFile = new File(versionDir, "version_" + version + ".json");
        if (!versionFile.exists()) {
            logger.warn("版本文件不存在: {}", versionFile.getAbsolutePath());
            return new HashMap<>();
        }

        // 直接读取路径-指纹映射
        return objectMapper.readValue(versionFile, Map.class);
    }

    /**
     * 保存当前版本的所有JAR指纹（仅路径和指纹）
     */
    private void saveVersionFingerprints(File versionDir, int version, Map<String, String> allJarFingerprints) throws IOException {
        File versionFile = new File(versionDir, "version_" + version + ".json");
        // 只写入所有JAR的路径和指纹的映射（保持原有逻辑）
        objectMapper.writeValue(versionFile, allJarFingerprints);
        logger.debug("版本指纹已保存至: {}", versionFile.getAbsolutePath());
    }

    /**
     * 计算JAR文件的指纹
     */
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

    /**
     * 步骤4: 生成WAR包和清单文件
     */
    private File createWarAndManifest(DockerImage image, File integrationDir, VersionInfo versionInfo) throws IOException {
        File contentDir = new File(integrationDir, "content");
        int currentVersion = versionInfo.getVersionNumber();
        Map<String, JarInfo> currentAllJarInfos = versionInfo.getAllJarInfos();

        // 1. 定位WAR包源目录
        File warSourceDir = findWarSourceDir(contentDir);

        // 2. 处理WAR源目录的备选方案
        if (warSourceDir == null) {
            logger.warn("未找到包含META-INF或WEB-INF的标准Web应用目录，尝试备选方案");
            if (alternativeWarSourceDir != null && !alternativeWarSourceDir.isEmpty()) {
                warSourceDir = new File(contentDir, alternativeWarSourceDir);
                if (warSourceDir.exists() && warSourceDir.isDirectory()) {
                    logger.info("使用指定的备选目录生成WAR包: {}", warSourceDir.getAbsolutePath());
                } else {
                    String errorMsg = "备选目录不存在或不是目录: " + alternativeWarSourceDir;
                    logger.error(errorMsg);
                    throw new IOException(errorMsg); // 明确抛出异常，避免生成无效WAR
                }
            } else if (requireWebAppStructure) {
                String errorMsg = "未找到标准Web应用结构且无备选目录，无法生成WAR包";
                logger.error(errorMsg);
                throw new IOException(errorMsg); // 严格模式下直接失败
            } else {
                // 非严格模式下使用contentDir作为WAR源
                warSourceDir = contentDir;
                logger.warn("非严格模式：使用contentDir作为WAR源目录");
            }
        }

        // 3. 生成WAR文件（使用try-with-resources确保流关闭）
        String warFileName = image.getName().replace('/', '_') + "-" + image.getTag() + "_v" + currentVersion + ".war";
        File warFile = new File(integrationDir, warFileName);

        // 用try-with-resources自动关闭ZipOutputStream，避免流未关闭导致的文件损坏
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(warFile)))) {
            // 递归添加目录下的所有文件到WAR
            addDirectoryToWar(warSourceDir, warSourceDir, zos);
            logger.info("WAR包文件内容写入完成: {}", warFile.getAbsolutePath());
        } catch (IOException e) {
            // 若发生异常，删除不完整的WAR文件，避免残留损坏文件
            if (warFile.exists()) {
                FileUtils.deleteQuietly(warFile);
            }
            logger.error("生成WAR包时发生错误，已删除不完整文件", e);
            throw e; // 向上抛出，中断流程
        }

        // 4. 生成JAR清单文件（使用try-with-resources）
//        File jarManifestFile = new File(integrationDir, "jar_manifest_v" + currentVersion + ".json");
//        try (FileWriter fw = new FileWriter(jarManifestFile);
//             BufferedWriter bw = new BufferedWriter(fw)) {
//            objectMapper.writeValue(bw, currentAllJarInfos);
//            logger.info("JAR清单文件生成完成: {}", jarManifestFile.getAbsolutePath());
//        }
        File manifestFile = new File(integrationDir, "jar_manifest.json");
        createJarManifest(currentAllJarInfos, manifestFile, image, currentVersion);
        logger.info("JAR清单生成完成: {}", manifestFile.getAbsolutePath());


        return warFile;
    }

    /**
     * 递归将目录下的所有文件添加到WAR包（辅助方法，确保文件结构完整）
     */
    private void addDirectoryToWar(File baseDir, File currentDir, ZipOutputStream zos) throws IOException {
        File[] files = currentDir.listFiles();
        if (files == null) {
            logger.warn("目录为空或无法访问: {}", currentDir.getAbsolutePath());
            return;
        }

        for (File file : files) {
            // 计算相对路径（确保WAR内部目录结构正确）
            String relativePath = baseDir.toPath().relativize(file.toPath()).toString()
                    .replace(File.separatorChar, '/'); // 统一使用 '/' 作为路径分隔符

            if (file.isDirectory()) {
                // 添加目录条目（末尾需带 '/'，否则会被识别为文件）
                ZipEntry dirEntry = new ZipEntry(relativePath + "/");
                zos.putNextEntry(dirEntry);
                zos.closeEntry(); // 立即关闭目录条目，避免条目嵌套错误
                addDirectoryToWar(baseDir, file, zos); // 递归处理子目录
            } else {
                // 添加文件条目
                ZipEntry fileEntry = new ZipEntry(relativePath);
                // 保留文件最后修改时间（可选，增强WAR文件的元数据完整性）
                fileEntry.setTime(file.lastModified());
                zos.putNextEntry(fileEntry);

                // 写入文件内容（使用缓冲流提升性能，确保内容完整写入）
                try (FileInputStream fis = new FileInputStream(file);
                     BufferedInputStream bis = new BufferedInputStream(fis)) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = bis.read(buffer)) != -1) {
                        zos.write(buffer, 0, bytesRead);
                    }
                    zos.flush(); // 强制刷新缓冲区，确保数据写入
                } finally {
                    zos.closeEntry(); // 确保每个文件条目都被关闭
                }
                logger.debug("已添加文件到WAR: {}", relativePath);
            }
        }
    }

//    // 补充findWarSourceDir方法（原代码可能缺失，确保WAR源目录正确识别）
//    private File findWarSourceDir(File contentDir) {
//        // 检查是否存在标准Web应用结构（META-INF或WEB-INF）
//        if (new File(contentDir, "META-INF").exists() || new File(contentDir, "WEB-INF").exists()) {
//            return contentDir;
//        }
//
//        // 检查子目录是否存在标准结构（如contentDir下的ROOT目录等）
//        File[] subDirs = contentDir.listFiles(File::isDirectory);
//        if (subDirs != null) {
//            for (File subDir : subDirs) {
//                if (new File(subDir, "META-INF").exists() || new File(subDir, "WEB-INF").exists()) {
//                    return subDir;
//                }
//            }
//        }
//        return null; // 未找到标准结构
//    }

    /**
     * 创建jar_manifest.json（包含当前版本全量JAR元数据）
     */
    private void createJarManifest(Map<String, JarInfo> currentAllJarInfos, File manifestFile,
                                   DockerImage image, int currentVersion) throws IOException {
        Map<String, Object> manifest = new HashMap<>();

        // 元数据信息
        manifest.put("version", currentVersion);
        manifest.put("manifestType", "complete_jar_metadata");
        manifest.put("createdTime", new Date());
        manifest.put("totalJarCount", currentAllJarInfos.size());
        manifest.put("imageName", image.getName());
        manifest.put("imageTag", image.getTag());

        // 当前版本的全量JAR元数据（包含JarInfo的所有字段）
        manifest.put("jarDetails", currentAllJarInfos);

        objectMapper.writeValue(manifestFile, manifest);
    }

    /**
     * 查找包含META-INF或WEB-INF的目录作为WAR包源目录
     */
    private File findWarSourceDir(File searchDir) {
        if (!searchDir.exists() || !searchDir.isDirectory()) {
            return null;
        }

        if (isWarSourceDir(searchDir)) {
            return searchDir;
        }

        File[] subDirs = searchDir.listFiles(File::isDirectory);
        if (subDirs != null) {
            for (File subDir : subDirs) {
                File result = findWarSourceDir(subDir);
                if (result != null) {
                    return result;
                }
            }
        }

        return null;
    }

    /**
     * 判断目录是否适合作为WAR包源目录
     */
    private boolean isWarSourceDir(File dir) {
        if (!dir.isDirectory()) {
            return false;
        }

        boolean hasMetaInf = new File(dir, "META-INF").exists();
        boolean hasWebInf = new File(dir, "WEB-INF").exists();

        return hasMetaInf || hasWebInf;
    }


    /**
     * 从目录创建WAR文件
     */
    private void createWarFromDirectory(File sourceDir, File warFile) throws IOException {
        try (TarArchiveOutputStream tarOutput = new TarArchiveOutputStream(
                new BufferedOutputStream(new FileOutputStream(warFile)), "UTF-8")) {
            tarOutput.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            addDirectoryToTar(tarOutput, sourceDir, "");
        }
    }

    /**
     * 递归添加目录到tar文件
     */
    private void addDirectoryToTar(TarArchiveOutputStream tarOutput, File dir, String basePath) throws IOException {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                String entryName = basePath + file.getName();

                if (file.isDirectory()) {
                    addDirectoryToTar(tarOutput, file, entryName + "/");
                } else {
                    TarArchiveEntry entry = new TarArchiveEntry(file, entryName);
                    tarOutput.putArchiveEntry(entry);

                    try (FileInputStream fis = new FileInputStream(file)) {
                        IOUtils.copy(fis, tarOutput);
                    }

                    tarOutput.closeArchiveEntry();
                }
            }
        }
    }

    /**
     * 步骤5: 压缩并加密
     */
    private File compressAndEncrypt(File outputDir) throws IOException {
        String dirName = outputDir.getName();
        File compressedFile = new File(exportDir, dirName + ".tar.gz");

        try (TarArchiveOutputStream tarOutput = new TarArchiveOutputStream(
                new GZIPOutputStream(new FileOutputStream(compressedFile)), "UTF-8")) {
            tarOutput.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            addDirectoryToTar(tarOutput, outputDir, "");
        }

        logger.info("压缩完成: {}", compressedFile.getAbsolutePath());

        File encryptedFile = new File(exportDir, dirName + ".encrypted");
        encryptFile(compressedFile, encryptedFile);
        compressedFile.delete();

        return encryptedFile;
    }

    /**
     * 简单的文件加密
     */
    private void encryptFile(File sourceFile, File targetFile) throws IOException {
        byte[] key = "DockerLayerExporter2024".getBytes();

        try (FileInputStream fis = new FileInputStream(sourceFile);
             FileOutputStream fos = new FileOutputStream(targetFile)) {

            byte[] buffer = new byte[8192];
            int bytesRead;
            int keyIndex = 0;

            while ((bytesRead = fis.read(buffer)) != -1) {
                for (int i = 0; i < bytesRead; i++) {
                    buffer[i] ^= key[keyIndex % key.length];
                    keyIndex++;
                }
                fos.write(buffer, 0, bytesRead);
            }
        }

        logger.info("加密完成: {}", targetFile.getAbsolutePath());
    }

    /**
     * 分析JAR文件内容，提取主要信息
     */
    private String analyzeJarContent(File jarFile) {
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(jarFile))) {
            ZipEntry entry;
            String version = "unknown";
            String groupId = "unknown";
            String artifactId = "unknown";

            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();

                if (name.startsWith("META-INF/maven/") && name.endsWith("/pom.properties")) {
                    Properties props = new Properties();
                    props.load(zis);

                    version = props.getProperty("version", version);
                    groupId = props.getProperty("groupId", groupId);
                    artifactId = props.getProperty("artifactId", artifactId);
                    break;
                }
            }

            return artifactId + "-" + version;
        } catch (IOException e) {
            return "unknown";
        }
    }
}
