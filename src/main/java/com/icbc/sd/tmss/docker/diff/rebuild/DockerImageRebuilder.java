package com.icbc.sd.tmss.docker.diff.rebuild;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.stream.Collectors;

public class DockerImageRebuilder {
    private static final Logger logger = LoggerFactory.getLogger(DockerImageRebuilder.class);
    private static final ObjectMapper objectMapper = new ObjectMapper();
    private static final String JAR_MANIFEST_FILE = "jar_manifest.txt";
    private static final String PUBLIC_JAR_DIR_NAME = "public_jars";
    private static final String EXPORT_WAR_NAME = "exported_content.war";
    private static final String EXPORT_INFO_FILE = "export_info.json";
    private static final String IMAGE_CONFIG_FILE = "image_config.json";
    private static final String LAYER_IDS_FILE = "layer_ids.txt";

    private final File importDir;        // 外发文件存放目录
    private final File publicJarDir;     // 公共JAR目录
    private final File tempWorkDir;      // 临时工作目录

    public DockerImageRebuilder(String importDirPath, String publicJarDirPath) {
        this.importDir = new File(importDirPath);
        this.publicJarDir = new File(publicJarDirPath);

        // 创建临时工作目录
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        this.tempWorkDir = new File(System.getProperty("java.io.tmpdir"), "docker_rebuild_" + timestamp);
        this.tempWorkDir.mkdirs();

        logger.info("初始化镜像重建工具");
        logger.info("外发文件目录: {}", importDir.getAbsolutePath());
        logger.info("公共JAR目录: {}", publicJarDir.getAbsolutePath());
        logger.info("临时工作目录: {}", tempWorkDir.getAbsolutePath());
    }

    /**
     * 重建Docker镜像的主方法
     */
    public void rebuild() throws Exception {
        // 步骤0: 检查Docker环境是否可用
        checkDockerAvailability();
        logger.info("步骤0完成：Docker环境检查通过");

        // 步骤1: 验证输入文件是否完整
        validateImportFiles();
        logger.info("步骤1完成：输入文件验证通过");

        // 步骤2: 解析导出信息
        Map<String, Object> exportInfo = parseExportInfo();
        String imageName = (String) exportInfo.get("imageName");
        String imageTag = (String) exportInfo.get("imageTag");
        logger.info("步骤2完成：解析导出信息，镜像: {}:{}", imageName, imageTag);

        // 步骤3: 解压WAR包到临时目录
        File warFile = new File(importDir, EXPORT_WAR_NAME);
        File contentDir = new File(tempWorkDir, "content");
        extractWarFile(warFile, contentDir);
        logger.info("步骤3完成：WAR包解压至: {}", contentDir.getAbsolutePath());

        // 步骤4: 根据JAR清单还原JAR文件
        File jarManifestFile = new File(importDir, JAR_MANIFEST_FILE);
        Map<String, String> jarManifest = parseJarManifest(jarManifestFile);
        restoreJarFiles(jarManifest, contentDir);
        logger.info("步骤4完成：还原{}个JAR文件", jarManifest.size());

        // 步骤5: 重建Docker镜像层
        List<String> layerIds = Files.readAllLines(new File(importDir, LAYER_IDS_FILE).toPath())
                .stream()
                .filter(line -> !line.trim().isEmpty())
                .collect(Collectors.toList());

        File layersDir = new File(tempWorkDir, "layers");
        layersDir.mkdirs();
        File rebuiltLayer = createLayerFromContent(contentDir, layersDir, layerIds);
        logger.info("步骤5完成：重建镜像层: {}", rebuiltLayer.getAbsolutePath());

        // 步骤6: 使用Docker命令构建镜像
        String finalImageName = imageName + ":" + imageTag;
        buildDockerImage(finalImageName, layersDir, layerIds);
        logger.info("步骤6完成：镜像构建完成: {}", finalImageName);

        logger.info("镜像重建成功！");
    }

    /**
     * 检查Docker是否可用
     */
    private void checkDockerAvailability() throws Exception {
        logger.info("检查Docker环境...");

        ProcessBuilder pb = new ProcessBuilder("docker", "--version");
        pb.redirectErrorStream(true);

        try {
            Process process = pb.start();
            int exitCode = process.waitFor();

            if (exitCode != 0) {
                throw new Exception("Docker命令执行失败，可能Docker未正确安装或未启动");
            }

            // 读取Docker版本信息
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String versionLine = reader.readLine();
                logger.info("Docker版本信息: {}", versionLine);
            }

        } catch (IOException e) {
            throw new Exception("无法执行docker命令，请检查Docker是否已安装并添加到系统环境变量中", e);
        }
    }

    /**
     * 验证导入文件是否完整
     */
    private void validateImportFiles() throws Exception {
        List<String> requiredFiles = Arrays.asList(
                EXPORT_WAR_NAME,
                IMAGE_CONFIG_FILE,
                LAYER_IDS_FILE,
                JAR_MANIFEST_FILE,
                EXPORT_INFO_FILE
        );

        List<String> missingFiles = new ArrayList<>();
        for (String fileName : requiredFiles) {
            File file = new File(importDir, fileName);
            if (!file.exists() || !file.isFile()) {
                missingFiles.add(fileName);
            }
        }

        if (!missingFiles.isEmpty()) {
            throw new Exception("缺失必要的外发文件: " + String.join(", ", missingFiles));
        }

        if (!publicJarDir.exists() || !publicJarDir.isDirectory()) {
            throw new Exception("公共JAR目录不存在: " + publicJarDir.getAbsolutePath());
        }
    }

    /**
     * 解析导出信息文件
     */
    private Map<String, Object> parseExportInfo() throws Exception {
        File infoFile = new File(importDir, EXPORT_INFO_FILE);
        return objectMapper.readValue(infoFile, Map.class);
    }

    /**
     * 解压WAR包到目标目录
     */
    private void extractWarFile(File warFile, File targetDir) throws Exception {
        if (targetDir.exists()) {
            FileUtils.deleteDirectory(targetDir);
        }
        targetDir.mkdirs();

        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(
                new BufferedInputStream(new FileInputStream(warFile)))) {

            TarArchiveEntry entry;
            int extractedCount = 0;
            while ((entry = tarInput.getNextTarEntry()) != null) {
                File entryFile = new File(targetDir, entry.getName());

                if (entry.isDirectory()) {
                    if (!entryFile.exists()) {
                        entryFile.mkdirs();
                    }
                    continue;
                }

                if (tarInput.canReadEntryData(entry)) {
                    File parentDir = entryFile.getParentFile();
                    if (!parentDir.exists()) {
                        parentDir.mkdirs();
                    }
                    try (FileOutputStream fos = new FileOutputStream(entryFile)) {
                        IOUtils.copy(tarInput, fos);
                    }
                    extractedCount++;
                }
            }
            logger.debug("WAR包解压完成，提取{}个文件", extractedCount);
        }
    }

    /**
     * 解析JAR清单文件
     */
    private Map<String, String> parseJarManifest(File manifestFile) throws Exception {
        Map<String, String> manifest = new HashMap<>();

        List<String> lines = Files.readAllLines(manifestFile.toPath());
        for (String line : lines) {
            line = line.trim();
            // 跳过注释和空行
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }

            String[] parts = line.split(",", 2);
            if (parts.length == 2) {
                manifest.put(parts[0].trim(), parts[1].trim());
            }
        }

        return manifest;
    }

    /**
     * 根据清单还原JAR文件
     */
    private void restoreJarFiles(Map<String, String> jarManifest, File contentDir) throws Exception {
        // 获取公共JAR目录的标准化绝对路径
        String publicJarAbsPath = publicJarDir.getAbsolutePath();
        logger.debug("公共JAR目录绝对路径: {}", publicJarAbsPath);

        for (Map.Entry<String, String> entry : jarManifest.entrySet()) {
            String originalPath = entry.getKey();
            String publicPath = entry.getValue();

            File sourceJar;

            // 使用File的isAbsolute()方法进行绝对路径判断（最可靠的方式）
            File tempFile = new File(publicPath);
            if (tempFile.isAbsolute()) {
                logger.debug("publicPath是绝对路径: {}", publicPath);
                sourceJar = tempFile;

                // 验证该绝对路径是否在公共JAR目录下
                if (!sourceJar.getAbsolutePath().startsWith(publicJarAbsPath)) {
                    logger.warn("JAR文件不在公共JAR目录下: {} 不在 {} 范围内",
                            sourceJar.getAbsolutePath(), publicJarAbsPath);
                    // 强制使用公共JAR目录下的文件
                    String jarName = sourceJar.getName();
                    sourceJar = new File(publicJarDir, jarName);
                    logger.debug("尝试使用公共JAR目录下的文件: {}", sourceJar.getAbsolutePath());
                }
            } else {
                // 处理相对路径，移除可能的公共目录前缀
                String jarRelativePath = publicPath.replace(PUBLIC_JAR_DIR_NAME + "/", "")
                        .replace(PUBLIC_JAR_DIR_NAME + "\\", "");
                sourceJar = new File(publicJarDir, jarRelativePath);
            }

            // 目标路径（WAR包中的原始位置）
            File targetJar = new File(contentDir, originalPath);

            // 日志输出调试信息
            logger.debug("尝试还原JAR:");
            logger.debug("  原始路径: {}", originalPath);
            logger.debug("  公共路径: {}", publicPath);
            logger.debug("  是绝对路径: {}", tempFile.isAbsolute());
            logger.debug("  实际文件路径: {}", sourceJar.getAbsolutePath());

            if (!sourceJar.exists() || !sourceJar.isFile()) {
                logger.error("公共JAR文件不存在: {}", sourceJar.getAbsolutePath());
                throw new Exception("缺失必要的公共JAR文件: " + sourceJar.getName());
            }

            // 确保目标目录存在
            File targetDir = targetJar.getParentFile();
            if (!targetDir.exists()) {
                targetDir.mkdirs();
            }

            // 复制JAR文件到目标位置
            Files.copy(sourceJar.toPath(), targetJar.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            logger.debug("成功还原JAR: {} -> {}", sourceJar.getName(), originalPath);
        }
    }

    /**
     * 从内容目录创建Docker镜像层
     */
    private File createLayerFromContent(File contentDir, File layersDir, List<String> originalLayerIds) throws Exception {
        // 使用最后一个原始层ID作为重建层的ID（简化处理）
        String layerId = originalLayerIds.isEmpty() ?
                UUID.randomUUID().toString() :
                originalLayerIds.get(originalLayerIds.size() - 1);

        File layerFile = new File(layersDir, layerId + ".tar");

        try (FileOutputStream fos = new FileOutputStream(layerFile);
             BufferedOutputStream bos = new BufferedOutputStream(fos);
             TarArchiveOutputStream tarOut = new TarArchiveOutputStream(bos, "UTF-8")) {

            tarOut.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            addDirToTar(contentDir, contentDir, tarOut);
        }

        return layerFile;
    }

    /**
     * 将目录添加到TAR归档
     */
    private void addDirToTar(File baseDir, File currentDir, TarArchiveOutputStream tarOut) throws Exception {
        File[] files = currentDir.listFiles();
        if (files == null) return;

        for (File file : files) {
            String entryName = baseDir.toPath().relativize(file.toPath()).toString()
                    .replace(File.separator, "/");

            TarArchiveEntry entry = new TarArchiveEntry(file, entryName);

            if (file.isDirectory()) {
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

    /**
     * 使用Docker命令构建镜像
     */
    private void buildDockerImage(String imageName, File layersDir, List<String> layerIds) throws Exception {
        // 1. 创建临时Dockerfile
        File dockerfile = new File(tempWorkDir, "Dockerfile");
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(dockerfile))) {
            writer.write("FROM scratch\n");
            writer.write("# 重建的镜像层\n");

            // 添加所有层
            File[] layerFiles = layersDir.listFiles((dir, name) -> name.endsWith(".tar"));
            if (layerFiles != null) {
                for (File layerFile : layerFiles) {
                    writer.write("ADD " + layerFile.getName() + " /\n");
                }
            }

            writer.write("# 镜像元数据\n");
            writer.write("LABEL maintainer=\"DockerRebuilder\"\n");
            writer.write("LABEL rebuild-time=\"" + new Date() + "\"\n");
        }

        // 2. 执行Docker build命令
        List<String> command = new ArrayList<>();
        command.add("docker");
        command.add("build");
        command.add("-t");
        command.add(imageName);
        command.add("-f");
        command.add(dockerfile.getAbsolutePath());
        command.add(tempWorkDir.getAbsolutePath());

        logger.info("执行Docker命令: {}", String.join(" ", command));

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        Process process = pb.start();

        // 读取命令输出
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                logger.debug("Docker输出: {}", line);
            }
        }

        // 等待命令完成
        int exitCode = process.waitFor();
        if (exitCode != 0) {
            throw new Exception("Docker镜像构建失败，退出码: " + exitCode);
        }
    }

    /**
     * 清理临时文件
     */
    public void cleanUp() {
        if (tempWorkDir.exists()) {
            try {
                FileUtils.deleteDirectory(tempWorkDir);
                logger.info("清理临时工作目录: {}", tempWorkDir.getAbsolutePath());
            } catch (Exception e) {
                logger.warn("清理临时文件失败", e);
            }
        }
    }

    /**
     * 主函数：镜像重建入口
     */
    public static void main(String[] args) {
        if (args.length != 2) {
            System.err.println("用法: java DockerImageRebuilder <外发文件目录> <公共JAR目录>");
            System.exit(1);
        }

        DockerImageRebuilder rebuilder = new DockerImageRebuilder(args[0], args[1]);
        try {
            rebuilder.rebuild();
        } catch (Exception e) {
            logger.error("镜像重建失败", e);
            System.exit(1);
        } finally {
            rebuilder.cleanUp();
        }
        System.exit(0);
    }
}
