package com.icbc.sd.tmss.docker.diff;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.cloud.tools.jib.api.*;
import com.google.cloud.tools.jib.api.buildplan.AbsoluteUnixPath;
import com.icbc.sd.tmss.docker.diff.config.AppConfig;
import com.icbc.sd.tmss.docker.diff.config.ConfigManager;
import com.icbc.sd.tmss.docker.diff.model.ManifestFile;
import com.icbc.sd.tmss.docker.diff.rebuilder.VersionProcessor;
import com.icbc.sd.tmss.docker.diff.rebuilder.WarFileRebuilder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

/**
 * 镜像重构工具：完全保留原始WAR所有文件和结构，仅补充缺失JAR
 */
public class DockerImageMerger {
    
    
    /**
     * 列出所有文件（WAR内部路径格式）
     */
    private static Set<String> listAllFilesInWarFormat(Path warRoot) throws IOException {
        return Files.walk(warRoot)
                .filter(Files::isRegularFile)
                .map(path -> warRoot.relativize(path).toString().replace(File.separator, "/"))
                .collect(Collectors.toSet());
    }
    
    /**
     * 列出所有目录（WAR内部路径格式）
     */
    private static Set<String> listAllDirsInWarFormat(Path warRoot) throws IOException {
        return Files.walk(warRoot)
                .filter(Files::isDirectory)
                .map(path -> {
                    String relPath = warRoot.relativize(path).toString().replace(File.separator, "/");
                    return relPath.isEmpty() ? "" : relPath + "/";
                })
                .filter(dir -> !dir.isEmpty())
                .collect(Collectors.toSet());
    }
    
    
    /**
     * 删除目录（增强容错）
     */
    private static void deleteDirectory(File directory) throws IOException {
        if (directory == null || !directory.exists()) return;
        
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    deleteDirectory(file);
                } else {
                    // 强制删除（解决Windows文件占用问题）
                    if (!file.delete()) {
                        Files.deleteIfExists(file.toPath());
                    }
                }
            }
        }
        if (!directory.delete()) {
            Files.deleteIfExists(directory.toPath());
        }
    }
    
    // 其他辅助方法
    private static int countFiles(File directory) {
        if (!directory.isDirectory()) return 0;
        int count = 0;
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isFile()) {
                    count++;
                } else {
                    count += countFiles(file);
                }
            }
        }
        return count;
    }
    
    private static int countDirectories(File directory) {
        if (!directory.isDirectory()) return 0;
        int count = 1;
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    count += countDirectories(file);
                }
            }
        }
        return count;
    }
    
    private static void validateInputFile(String filePath, String description) throws IOException {
        if (filePath == null || filePath.trim().isEmpty()) {
            throw new IOException(description + "路径不能为空");
        }
        Path path = Paths.get(filePath);
        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            throw new IOException(description + "不存在或不是文件: " + filePath);
        }
    }
    
    private static void validateInputDirectory(String dirPath, String description) throws IOException {
        if (dirPath == null || dirPath.trim().isEmpty()) {
            throw new IOException(description + "路径不能为空");
        }
        Path path = Paths.get(dirPath);
        if (!Files.exists(path) || !Files.isDirectory(path)) {
            throw new IOException(description + "不存在或不是目录: " + dirPath);
        }
    }
    
//    /**
//     * 使用Jib构建镜像
//     */
//    public static void buildImageWithJib(String restoredWarPath, String localTarImagePath, String targetImage)
//            throws IOException, InterruptedException, ExecutionException,
//            InvalidImageReferenceException, RegistryException,
//            CacheDirectoryCreationException {
//        validateInputFile(restoredWarPath, "恢复后的WAR包");
//        validateInputFile(localTarImagePath, "本地tar.gz镜像文件");
//
//        Path tarPath = Paths.get(localTarImagePath);
//        System.out.println("使用本地tar镜像: " + localTarImagePath);
//
//        JibContainerBuilder builder = Jib.from(TarImage.at(tarPath));
//        AbsoluteUnixPath webappsPath = AbsoluteUnixPath.get("/usr/local/tomcat/webapps");
//        Path warPath = Paths.get(restoredWarPath);
//        builder.addLayer(Collections.singletonList(warPath), webappsPath);
//
//        Containerizer containerizer;
//        if (registryConfig != null) {
//            String targetImageWithRegistry = registryConfig.registry + "/" + targetImage;
//            RegistryImage targetRegistryImage = RegistryImage.named(targetImageWithRegistry)
//                    .addCredential(registryConfig.username, registryConfig.password);
//            containerizer = Containerizer.to(targetRegistryImage);
//        } else {
//            String sanitizedFileName = sanitizeFileName(targetImage);
//            Path targetTarPath = Paths.get(sanitizedFileName + ".tar");
//            TarImage targetTarImage = TarImage.at(targetTarPath).named(targetImage);
//            containerizer = Containerizer.to(targetTarImage);
//            System.out.println("目标镜像输出为本地tar: " + targetTarPath);
//        }
//
//        containerizer = containerizer.setAllowInsecureRegistries(true)
//                .setToolName("ImageRebuilder");
////                .setCacheDirectory(Paths.get(System.getProperty("java.io.tmpdir"), "jib-cache")); // 指定缓存目录避免权限问题
//        builder.containerize(containerizer);
//        System.out.println("镜像构建成功: " + targetImage);
//    }
//
//    private static String sanitizeFileName(String fileName) {
//        if (System.getProperty("os.name").toLowerCase().contains("win")) {
//            return fileName.replaceAll("[\\\\/:*?\"<>|]", "_");
//        }
//        return fileName;
//    }
    
    /**
     * 主方法 - 支持从配置文件读取参数
     */
    public static void main(String[] args) {
        try {
            System.out.println("===== 司库系统镜像重构工具=====");
            
            // 获取配置管理器
            ConfigManager configManager = ConfigManager.getInstance();
            AppConfig appConfig = configManager.getAppConfig();
            
            AppConfig.MergeConfig config = appConfig.getMerge();
            
            String workDir = config.getWorkDir();
            String fromImage = config.getFromImage();
            
            String manifestPath = "/Users/shiqimeng/Downloads/docker-file-diff-record/export/73.134.32.176_luliang_cms.tshd.war-2025.4.11_20250831_134032/manifest.json";
            String warFile = "/Users/shiqimeng/Downloads/docker-file-diff-record/export/73.134.32.176_luliang_cms.tshd.war-2025.4.11_20250831_134032/73.134.32.176_luliang_cms.tshd.war.war";
            
//            String manifestPath = "/Users/shiqimeng/Downloads/docker-file-diff-record/export/73.134.32.176_wenlv_cms.fdrb.war-2025.5.30_20250831_133941/manifest.json";
//            String warFile = "/Users/shiqimeng/Downloads/docker-file-diff-record/export/73.134.32.176_wenlv_cms.fdrb.war-2025.5.30_20250831_133941/73.134.32.176_wenlv_cms.fdrb.war.war";
            
            // 解析清单
            ObjectMapper objectMapper = new ObjectMapper();
            ManifestFile manifest = objectMapper.readValue(new File(manifestPath), ManifestFile.class);
            
            VersionProcessor processor= new VersionProcessor(new File(workDir));
            processor.process(manifest);
            
            WarFileRebuilder warFileRebuilder = new WarFileRebuilder(manifest, new File(workDir));
            warFileRebuilder.restoreWarFile(new File(warFile));
            
            System.out.println("镜像重构完成！");
        } catch (Exception e) {
            System.err.println("操作失败: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}