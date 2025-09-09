package com.icbc.sd.tmss.docker.diff.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.icbc.sd.tmss.docker.diff.config.AppConfig;
import com.icbc.sd.tmss.docker.diff.config.ConfigManager;
import com.icbc.sd.tmss.docker.diff.manager.JarRecordManager;
import com.icbc.sd.tmss.docker.diff.manager.LayerRecordManager;
import com.icbc.sd.tmss.docker.diff.model.*;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.CipherOutputStream;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 导出Docker镜像层到本地目录，带有精确版本控制功能
 */
public class DockerLayerExporter {
    private static final Logger logger = LoggerFactory.getLogger(DockerLayerExporter.class);
    private static final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private File workDir; // 导出目录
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
    public DockerLayerExporter(File workDir, boolean requireWebAppStructure, String alternativeWarSourceDir) {
        this.workDir = workDir;
        this.exportDir = new File(workDir, "export");

        this.jarRecordManager = new JarRecordManager(workDir);
        this.versionHistoryDir = new File(workDir, "versions");

        this.requireWebAppStructure = requireWebAppStructure;
        this.alternativeWarSourceDir = alternativeWarSourceDir;

        // 初始化版本历史记录目录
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

                File warRootDir = findWarRootDir(integrationDir);

                // 步骤3: 基于版本控制处理JAR文件
                processJarsWithVersionControl(integrationDir, warRootDir, image);

                // 步骤4: 生成WAR包和清单文件
                File outputResult = createWarAndManifest(integrationDir, warRootDir, image);
                logger.info("生成最终输出: {}", outputResult.getAbsolutePath());
            }

            File targetFile = new File(exportDir, dockerImages.get(0).getTarFileName());

            compressAndEncrypt(dockerImages, targetFile);

        } catch (Exception e) {
            logger.error("导出过程中发生错误", e);
            throw new RuntimeException("导出失败", e);
        } finally {
            for (DockerImage image : dockerImages) {
                try {
                    FileUtils.deleteDirectory(image.getIntegrationDir());
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }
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

        image.setIntegrationDir(integrationDir);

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
        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(new BufferedInputStream(new FileInputStream(layer.getLayerTarFile())))) {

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
    private void processJarsWithVersionControl(File integrationDir, File warRootDir, DockerImage image) throws IOException {
        // 收集当前所有JAR文件（包括重复的）
        Collection<File> jarFiles = FileUtils.listFiles(integrationDir, new String[]{"jar"}, true);
        logger.info("发现{}个JAR文件需要处理", jarFiles.size());

        // 处理当前发现的JAR文件
        for (File jarFile : jarFiles) {
            jarRecordManager.processJar(jarFile, warRootDir, image);
        }

        jarRecordManager.saveRecords();
    }

    private File findWarRootDir(File integrationDir) {
        // 1. 定位WAR包源目录
        File contentDir = new File(integrationDir, "content");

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
                    throw new RuntimeException(errorMsg); // 明确抛出异常，避免生成无效WAR
                }
            } else if (requireWebAppStructure) {
                String errorMsg = "未找到标准Web应用结构且无备选目录，无法生成WAR包";
                logger.error(errorMsg);
                throw new RuntimeException(errorMsg); // 严格模式下直接失败
            } else {
                // 非严格模式下使用contentDir作为WAR源
                warSourceDir = contentDir;
                logger.warn("非严格模式：使用contentDir作为WAR源目录");
            }
        }

        return warSourceDir;
    }

    /**
     * 步骤4: 生成WAR包和清单文件
     */
    private File createWarAndManifest(File integrationDir, File warRootDir, DockerImage image) throws IOException {
        File contentDir = new File(integrationDir, "content");

        // 生成WAR文件（使用try-with-resources确保流关闭）
        String warFileName = image.getName().replace('/', '_') + ".war";
        File warFile = new File(integrationDir, warFileName);

        // 用try-with-resources自动关闭ZipOutputStream，避免流未关闭导致的文件损坏
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(warFile)))) {
            // 递归添加目录下的所有文件到WAR
            addDirectoryToWar(warRootDir, warRootDir, zos);
            FileUtils.deleteDirectory(contentDir);
            logger.info("WAR包文件内容写入完成: {}", warFile.getAbsolutePath());
        } catch (IOException e) {
            // 若发生异常，删除不完整的WAR文件，避免残留损坏文件
            if (warFile.exists()) {
                FileUtils.deleteQuietly(warFile);
            }
            logger.error("生成WAR包时发生错误，已删除不完整文件", e);
            throw e; // 向上抛出，中断流程
        }

        File manifestFile = new File(integrationDir, "manifest.json");
        createJarManifest(manifestFile, image);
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
            String relativePath = baseDir.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/'); // 统一使用 '/' 作为路径分隔符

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
                try (FileInputStream fis = new FileInputStream(file); BufferedInputStream bis = new BufferedInputStream(fis)) {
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

    /**
     * 创建jar_manifest.json（包含当前版本全量JAR元数据）
     */
    private void createJarManifest(File manifestFile, DockerImage image) throws IOException {
        Map<String, Object> manifest = new HashMap<>();

        List<JarEx> duplicateJars = jarRecordManager.getDuplicateJars();
        List<Jar> retainedJars = jarRecordManager.getRetainedJars();

        // 元数据信息
        manifest.put("version", jarRecordManager.getCurrentVersion());
        manifest.put("createdTime", System.currentTimeMillis());
        manifest.put("totalJarCount", duplicateJars.size() + retainedJars.size());
        manifest.put("duplicatedJarCount", duplicateJars.size());
        manifest.put("retainedJarCount", retainedJars.size());
        manifest.put("imageName", image.getName());
        manifest.put("imageTag", image.getTag());
        manifest.put("tarFileName", image.getTarFileName());

        // 当前版本的全量JAR元数据（包含JarInfo的所有字段）
        manifest.put("duplicateJars", duplicateJars);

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
        try (TarArchiveOutputStream tarOutput = new TarArchiveOutputStream(new BufferedOutputStream(new FileOutputStream(warFile)), "UTF-8")) {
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
    private File compressAndEncrypt(List<DockerImage> dockerImages, File targetFile) throws IOException {
        try (TarArchiveOutputStream tarOutput = new TarArchiveOutputStream(new GZIPOutputStream(new FileOutputStream(targetFile)), "UTF-8")) {
            tarOutput.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);

            // 遍历所有源目录，将它们添加到tar.gz文件中
            for (DockerImage image : dockerImages) {
                if (image.getIntegrationDir() != null && image.getIntegrationDir().exists() && image.getIntegrationDir().isDirectory()) {
                    // 使用目录名作为tar文件中的根路径
                    addDirectoryToTar(tarOutput, image.getIntegrationDir(), image.getIntegrationDir().getName() + "/");
                }
            }
        }

        logger.info("压缩完成: {}", targetFile.getAbsolutePath());

        String fileName = targetFile.getName();
        File encryptedFile = new File(targetFile.getParent(), fileName + ".encrypted");
        encryptFile(targetFile, encryptedFile);
        targetFile.delete();

        return encryptedFile;
    }

    /**
     * 使用AES加密文件
     * 密钥从配置文件中读取，增强安全性
     */
    private void encryptFile(File sourceFile, File targetFile) throws IOException {
        try {
            // 从配置中获取加密密钥
            ConfigManager manager = ConfigManager.getInstance();
            AppConfig.DiffConfig diffConfig = manager.getDiffConfig();

            String encryptionKey = diffConfig.getEncryptKey();
            if (StringUtils.isBlank(encryptionKey)) {
                System.err.println("加密秘钥未配置，请检查配置文件");
                System.exit(-1);
            }

            // 生成AES密钥（使用SHA-256确保密钥长度为32字节）
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] keyBytes = digest.digest(encryptionKey.getBytes("UTF-8"));
            SecretKeySpec secretKey = new SecretKeySpec(keyBytes, "AES");

            // 初始化AES加密器
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");

            // 生成随机IV（初始化向量）
            byte[] iv = new byte[16];
            SecureRandom.getInstanceStrong().nextBytes(iv);
            IvParameterSpec ivSpec = new IvParameterSpec(iv);

            cipher.init(Cipher.ENCRYPT_MODE, secretKey, ivSpec);

            try (FileInputStream fis = new FileInputStream(sourceFile); FileOutputStream fos = new FileOutputStream(targetFile); BufferedInputStream bis = new BufferedInputStream(fis); BufferedOutputStream bos = new BufferedOutputStream(fos)) {

                // 首先写入IV到文件开头，解密时需要
                bos.write(iv);

                // 使用CipherOutputStream进行流式加密
                try (CipherOutputStream cos = new CipherOutputStream(bos, cipher)) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;

                    while ((bytesRead = bis.read(buffer)) != -1) {
                        cos.write(buffer, 0, bytesRead);
                    }
                    cos.flush();
                }
            }

            logger.info("AES加密完成: {}", targetFile.getAbsolutePath());

        } catch (Exception e) {
            logger.error("文件加密失败: {}", e.getMessage(), e);
            // 删除可能生成的不完整加密文件
            if (targetFile.exists()) {
                FileUtils.deleteQuietly(targetFile);
            }
            throw new IOException("文件加密失败", e);
        }
    }

}
