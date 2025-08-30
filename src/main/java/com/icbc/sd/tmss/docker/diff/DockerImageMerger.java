package com.icbc.sd.tmss.docker.diff;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.cloud.tools.jib.api.*;
import com.google.cloud.tools.jib.api.buildplan.AbsoluteUnixPath;
import com.icbc.sd.tmss.docker.diff.config.AppConfig;
import com.icbc.sd.tmss.docker.diff.config.ConfigManager;
import com.icbc.sd.tmss.docker.diff.model.ManifestFile;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * 镜像重构工具：完全保留原始WAR所有文件和结构，仅补充缺失JAR
 */
public class DockerImageMerger {
    
    // 需要移除的固定路径前缀（仅用于计算恢复JAR的路径）
    // 注意：现在这个值会从配置文件中读取，此处仅作为默认值
    private static final String DEFAULT_PATH_PREFIX_TO_REMOVE = "content\\usr\\local\\tomcat\\webapps\\ROOT\\";
    
    
//    /**
//     * 恢复WAR包（确保所有原始文件和结构完整保留）
//     * 支持从配置文件读取参数
//     */
//    public static void restoreWarPackage(String dedupedWarPath, String manifestPath,
//                                         String publicJarDir, String restoredWarPath) throws IOException {
//        // 获取配置
//        ConfigManager configManager = ConfigManager.getInstance();
//        AppConfig.WarConfig warConfig = configManager.getWarConfig();
//        String pathPrefixToRemove = warConfig.getPathPrefixToRemove();
//        if (pathPrefixToRemove == null || pathPrefixToRemove.trim().isEmpty()) {
//            pathPrefixToRemove = DEFAULT_PATH_PREFIX_TO_REMOVE;
//        }
//        // 验证输入
//        validateInputFile(dedupedWarPath, "去重后的WAR包");
//        validateInputFile(manifestPath, "JAR清单文件");
//        validateInputDirectory(publicJarDir, "公共JAR文件夹");
//
//        // 解析清单
//        ObjectMapper objectMapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
//        ManifestFile manifest;
//        try (InputStream manifestIn = Files.newInputStream(Paths.get(manifestPath))) {
//            manifest = objectMapper.readValue(manifestIn, ManifestFile.class);
//        }
//
//        // 创建临时目录（使用临时目录的绝对路径，避免相对路径问题）
//        Path tempDir = Files.createTempDirectory(Paths.get(System.getProperty("java.io.tmpdir")), "war-restore-");
//        Path tempWarRoot = tempDir.resolve("war-content").toAbsolutePath();
//        Files.createDirectories(tempWarRoot);
//        System.out.println("临时目录: " + tempWarRoot);
//
//        try {
//            // 1. 解压原始WAR并完整记录所有文件（包括.class和JAR）
//            Set<String> originalFiles = new HashSet<>();
//            Set<String> originalDirs = new HashSet<>();
//            unzipAndRecordAll(new File(dedupedWarPath), tempWarRoot, originalFiles, originalDirs);
//
//            // 输出原始文件统计
//            long classFileCount = originalFiles.stream().filter(f -> f.endsWith(".class")).count();
//            long jarFileCount = originalFiles.stream().filter(f -> f.endsWith(".jar")).count();
//            System.out.println("原始WAR解压完成 - " +
//                    "总文件数: " + originalFiles.size() + ", " +
//                    ".class文件数: " + classFileCount + ", " +
//                    ".jar文件数: " + jarFileCount + ", " +
//                    "目录数: " + originalDirs.size());
//
//            // 2. 恢复缺失的JAR（仅添加，不修改任何原始文件）
//            int restoredCount = 0;
//
////            if (manifest.getJarDetails() != null) {
////                for (JarInfo jarInfo : manifest.getJarDetails().values()) {
////                    if (!jarInfo.isNew()) {
////                        // 验证指纹
////                        if (jarInfo.getFingerprint() == null || jarInfo.getFingerprint().trim().isEmpty()) {
////                            System.err.println("警告: JAR[" + jarInfo.getFileName() + "]缺少指纹，跳过");
////                            continue;
////                        }
////
////                        // 计算目标路径
////                        String originalPath = jarInfo.getOriginalPath();
////                        String targetRelativePath;
////                        if (originalPath.contains(pathPrefixToRemove)) {
////                            targetRelativePath = originalPath.substring(
////                                    originalPath.indexOf(pathPrefixToRemove) + pathPrefixToRemove.length()
////                            ).replace("\\", "/");
////                        } else {
////                            System.err.println("警告: JAR[" + jarInfo.getFileName() + "]路径无指定前缀，跳过");
////                            continue;
////                        }
////
////                        // 构建目标路径
////                        Path targetJarPath = tempWarRoot.resolve(targetRelativePath.replace("/", File.separator));
////                        String targetWarPath = targetRelativePath;
////
////                        // 检查原始WAR中是否已存在该JAR
////                        if (originalFiles.contains(targetWarPath)) {
////                            System.out.println("原始WAR已包含JAR，无需恢复: " + targetWarPath);
////                            continue;
////                        }
////
////                        // 定位公共JAR
////                        Path publicJarPath = Paths.get(publicJarDir).resolve(jarInfo.getFingerprint() + ".jar");
////                        if (!Files.exists(publicJarPath) || !Files.isRegularFile(publicJarPath)) {
////                            System.err.println("警告: 公共JAR不存在: " + publicJarPath);
////                            continue;
////                        }
////
////                        // 创建目标目录并复制JAR
////                        Files.createDirectories(targetJarPath.getParent());
////                        Files.copy(publicJarPath, targetJarPath, StandardCopyOption.REPLACE_EXISTING);
////                        restoredCount++;
////                        System.out.println("已添加缺失JAR: " + targetWarPath);
////                    }
////                }
////            }
//
//            // 3. 验证原始文件完整性
//            Set<String> finalFiles = listAllFilesInWarFormat(tempWarRoot);
//            Set<String> finalDirs = listAllDirsInWarFormat(tempWarRoot);
//
//            // 检查原始文件是否全部保留
//            Set<String> missingOriginalFiles = originalFiles.stream()
//                    .filter(file -> !finalFiles.contains(file))
//                    .collect(Collectors.toSet());
//
//            // 检查原始目录是否全部保留
//            Set<String> missingOriginalDirs = originalDirs.stream()
//                    .filter(dir -> !finalDirs.contains(dir))
//                    .collect(Collectors.toSet());
//
//            // 输出缺失文件详情
//            if (!missingOriginalFiles.isEmpty()) {
//                System.err.println("\n警告: 原始文件缺失 " + missingOriginalFiles.size() + " 个:");
//                System.err.println("  .class文件缺失: " +
//                        missingOriginalFiles.stream().filter(f -> f.endsWith(".class")).count());
//                System.err.println("  .jar文件缺失: " +
//                        missingOriginalFiles.stream().filter(f -> f.endsWith(".jar")).count());
//                missingOriginalFiles.stream().limit(10).forEach(f -> System.err.println("  - " + f));
//            } else {
//                System.out.println("\n所有原始文件均已完整保留");
//            }
//
//            // 输出缺失目录详情
//            if (!missingOriginalDirs.isEmpty()) {
//                System.err.println("警告: 原始目录缺失 " + missingOriginalDirs.size() + " 个:");
//                missingOriginalDirs.stream().limit(10).forEach(d -> System.err.println("  - " + d));
//            } else {
//                System.out.println("所有原始目录均已完整保留");
//            }
//
//            // 4. 输出详细统计信息
//            System.out.println("\n恢复统计: " +
//                    "原始文件数=" + originalFiles.size() + ", " +
//                    "最终文件数=" + finalFiles.size() + ", " +
//                    "新增JAR数=" + (finalFiles.size() - originalFiles.size()) + ", " +
//                    "原始JAR数=" + jarFileCount + ", " +
//                    "原始.class数=" + classFileCount + ", " +
//                    "恢复成功JAR数=" + restoredCount);
//
//            // 5. 严格按原始结构打包
//            zipWithExactOriginalStructure(tempWarRoot, new File(restoredWarPath),
//                    originalFiles, originalDirs, finalFiles, finalDirs);
//            System.out.println("生成恢复后WAR包: " + restoredWarPath +
//                    "（总文件数: " + finalFiles.size() + "）");
//
//        } finally {
//            // 清理临时目录
//            try {
//                deleteDirectory(tempDir.toFile());
//                System.out.println("临时目录已清理: " + tempDir);
//            } catch (IOException e) {
//                System.err.println("清理临时目录时发生错误: " + e.getMessage());
//            }
//        }
//    }
//
//    /**
//     * 解压并完整记录所有文件和目录
//     */
//    private static void unzipAndRecordAll(File zipFile, Path targetDir,
//                                          Set<String> originalFiles, Set<String> originalDirs) throws IOException {
//        try (ZipFile zip = new ZipFile(zipFile)) {
//            Enumeration<? extends ZipEntry> entries = zip.entries();
//
//            while (entries.hasMoreElements()) {
//                ZipEntry entry = entries.nextElement();
//                String entryName = entry.getName();
//                Path localPath = targetDir.resolve(entryName.replace("/", File.separator));
//
//                if (entry.isDirectory()) {
//                    Files.createDirectories(localPath);
//                    originalDirs.add(entryName);
//                    continue;
//                }
//
//                // 确保父目录存在
//                Files.createDirectories(localPath.getParent());
//
//                // 字节级复制文件内容
//                try (InputStream in = zip.getInputStream(entry);
//                     OutputStream out = Files.newOutputStream(localPath)) {
//                    byte[] buffer = new byte[8192];
//                    int bytesRead;
//                    while ((bytesRead = in.read(buffer)) != -1) {
//                        out.write(buffer, 0, bytesRead);
//                    }
//                }
//
//                originalFiles.add(entryName);
//            }
//        }
//    }
//
//    /**
//     * 列出所有文件（WAR内部路径格式）
//     */
//    private static Set<String> listAllFilesInWarFormat(Path warRoot) throws IOException {
//        return Files.walk(warRoot)
//                .filter(Files::isRegularFile)
//                .map(path -> warRoot.relativize(path).toString().replace(File.separator, "/"))
//                .collect(Collectors.toSet());
//    }
//
//    /**
//     * 列出所有目录（WAR内部路径格式）
//     */
//    private static Set<String> listAllDirsInWarFormat(Path warRoot) throws IOException {
//        return Files.walk(warRoot)
//                .filter(Files::isDirectory)
//                .map(path -> {
//                    String relPath = warRoot.relativize(path).toString().replace(File.separator, "/");
//                    return relPath.isEmpty() ? "" : relPath + "/";
//                })
//                .filter(dir -> !dir.isEmpty())
//                .collect(Collectors.toSet());
//    }
//
//    /**
//     * 严格按原始结构打包
//     */
//    private static void zipWithExactOriginalStructure(Path sourceDir, File zipFile,
//                                                      Set<String> originalFiles, Set<String> originalDirs,
//                                                      Set<String> finalFiles, Set<String> finalDirs) throws IOException {
//        // 确保输出目录存在
//        if (zipFile.getParentFile() != null && !zipFile.getParentFile().exists()) {
//            zipFile.getParentFile().mkdirs();
//        }
//
//        try (FileOutputStream fos = new FileOutputStream(zipFile);
//             ZipOutputStream zos = new ZipOutputStream(fos)) {
//
//            // 1. 添加所有原始目录
//            for (String dir : originalDirs) {
//                ZipEntry entry = new ZipEntry(dir);
//                zos.putNextEntry(entry);
//                zos.closeEntry();
//            }
//
//            // 2. 添加所有新增目录
//            for (String dir : finalDirs) {
//                if (!originalDirs.contains(dir)) {
//                    ZipEntry entry = new ZipEntry(dir);
//                    zos.putNextEntry(entry);
//                    zos.closeEntry();
//                }
//            }
//
//            // 3. 添加所有原始文件
//            for (String file : originalFiles) {
//                Path localPath = sourceDir.resolve(file.replace("/", File.separator));
//                if (Files.exists(localPath)) {
//                    try (InputStream in = Files.newInputStream(localPath)) {
//                        ZipEntry entry = new ZipEntry(file);
//                        zos.putNextEntry(entry);
//                        byte[] buffer = new byte[8192];
//                        int bytesRead;
//                        while ((bytesRead = in.read(buffer)) != -1) {
//                            zos.write(buffer, 0, bytesRead);
//                        }
//                        zos.closeEntry();
//                    }
//                } else {
//                    System.err.println("打包警告：原始文件不存在，跳过：" + file);
//                }
//            }
//
//            // 4. 添加所有新增文件
//            for (String file : finalFiles) {
//                if (!originalFiles.contains(file)) {
//                    Path localPath = sourceDir.resolve(file.replace("/", File.separator));
//                    if (Files.exists(localPath)) {
//                        try (InputStream in = Files.newInputStream(localPath)) {
//                            ZipEntry entry = new ZipEntry(file);
//                            zos.putNextEntry(entry);
//                            byte[] buffer = new byte[8192];
//                            int bytesRead;
//                            while ((bytesRead = in.read(buffer)) != -1) {
//                                zos.write(buffer, 0, bytesRead);
//                            }
//                            zos.closeEntry();
//                        }
//                    }
//                }
//            }
//        }
//    }
//
//    /**
//     * 删除目录（增强容错）
//     */
//    private static void deleteDirectory(File directory) throws IOException {
//        if (directory == null || !directory.exists()) return;
//
//        File[] files = directory.listFiles();
//        if (files != null) {
//            for (File file : files) {
//                if (file.isDirectory()) {
//                    deleteDirectory(file);
//                } else {
//                    // 强制删除（解决Windows文件占用问题）
//                    if (!file.delete()) {
//                        Files.deleteIfExists(file.toPath());
//                    }
//                }
//            }
//        }
//        if (!directory.delete()) {
//            Files.deleteIfExists(directory.toPath());
//        }
//    }
//
//    // 其他辅助方法
//    private static int countFiles(File directory) {
//        if (!directory.isDirectory()) return 0;
//        int count = 0;
//        File[] files = directory.listFiles();
//        if (files != null) {
//            for (File file : files) {
//                if (file.isFile()) {
//                    count++;
//                } else {
//                    count += countFiles(file);
//                }
//            }
//        }
//        return count;
//    }
//
//    private static int countDirectories(File directory) {
//        if (!directory.isDirectory()) return 0;
//        int count = 1;
//        File[] files = directory.listFiles();
//        if (files != null) {
//            for (File file : files) {
//                if (file.isDirectory()) {
//                    count += countDirectories(file);
//                }
//            }
//        }
//        return count;
//    }
//
//    private static void validateInputFile(String filePath, String description) throws IOException {
//        if (filePath == null || filePath.trim().isEmpty()) {
//            throw new IOException(description + "路径不能为空");
//        }
//        Path path = Paths.get(filePath);
//        if (!Files.exists(path) || !Files.isRegularFile(path)) {
//            throw new IOException(description + "不存在或不是文件: " + filePath);
//        }
//    }
//
//    private static void validateInputDirectory(String dirPath, String description) throws IOException {
//        if (dirPath == null || dirPath.trim().isEmpty()) {
//            throw new IOException(description + "路径不能为空");
//        }
//        Path path = Paths.get(dirPath);
//        if (!Files.exists(path) || !Files.isDirectory(path)) {
//            throw new IOException(description + "不存在或不是目录: " + dirPath);
//        }
//    }
//
//    /**
//     * 镜像仓库配置类
//     */
//    public static class RegistryConfig {
//        public String registry;
//        public String username;
//        public String password;
//
//        public RegistryConfig(String registry, String username, String password) {
//            this.registry = registry;
//            this.username = username;
//            this.password = password;
//        }
//    }
//
//    /**
//     * 使用Jib构建镜像
//     */
//    public static void buildImageWithJib(String restoredWarPath, String localTarImagePath,
//                                         String targetImage, RegistryConfig registryConfig)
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
//
//    /**
//     * 主方法 - 支持从配置文件读取参数
//     */
//    public static void main(String[] args) {
//        try {
//            System.out.println("===== 司库系统镜像重构工具=====");
//
//            // 获取配置管理器
//            ConfigManager configManager = ConfigManager.getInstance();
//            AppConfig.WarConfig warConfig = configManager.getWarConfig();
//            AppConfig.PathConfig pathConfig = configManager.getPathConfig();
//            AppConfig.RegistryConfig registryConfigFromFile = configManager.getRegistryConfig();
//
//            // 从配置读取参数，如果配置文件中没有则使用命令行参数或默认值
//            String dedupedWarPath = warConfig.getDedupedWarPath();
//            String manifestPath = warConfig.getManifestPath();
//            String publicJarDir = "";
//            String restoredWarPath = warConfig.getRestoredWarPath();
//            String localTarImagePath = warConfig.getLocalTarImagePath();
//            String targetImage = registryConfigFromFile.getTargetImage();
//
//            // 如果配置文件中的值为空，尝试使用默认路径或提示用户
//            if (dedupedWarPath == null || dedupedWarPath.trim().isEmpty()) {
//                System.err.println("去重后的WAR包路径未配置，请在配置文件中设置 war.dedupedWarPath");
//                System.exit(1);
//            }
//
//            if (manifestPath == null || manifestPath.trim().isEmpty()) {
//                System.err.println("JAR清单文件路径未配置，请在配置文件中设置 war.manifestPath");
//                System.exit(1);
//            }
//
//            if (publicJarDir == null || publicJarDir.trim().isEmpty()) {
//                System.err.println("公共JAR目录未配置，请在配置文件中设置 paths.publicJarDir");
//                System.exit(1);
//            }
//
//            if (restoredWarPath == null || restoredWarPath.trim().isEmpty()) {
//                // 使用默认路径
//                restoredWarPath = pathConfig.getWorkDir() + "/restored-app.war";
//                System.out.println("使用默认的恢复WAR路径: " + restoredWarPath);
//            }
//
//            if (localTarImagePath == null || localTarImagePath.trim().isEmpty()) {
//                System.err.println("本地tar镜像路径未配置，请在配置文件中设置 war.localTarImagePath");
//                System.exit(1);
//            }
//
//            if (targetImage == null || targetImage.trim().isEmpty()) {
//                targetImage = "restored-app:1.0.0";
//                System.out.println("使用默认的目标镜像名称: " + targetImage);
//            }
//
//            // 配置镜像仓库
//            RegistryConfig registryConfig = null;
//            if (registryConfigFromFile.getUrl() != null && !registryConfigFromFile.getUrl().trim().isEmpty()) {
//                registryConfig = new RegistryConfig(
//                        registryConfigFromFile.getUrl(),
//                        registryConfigFromFile.getUsername(),
//                        registryConfigFromFile.getPassword()
//                );
//                System.out.println("配置镜像仓库: " + registryConfigFromFile.getUrl());
//            } else {
//                System.out.println("未配置镜像仓库，将生成本地tar文件");
//            }
//
//            System.out.println("开始镜像重构...");
//            System.out.println("- 去重WAR包: " + dedupedWarPath);
//            System.out.println("- JAR清单文件: " + manifestPath);
//            System.out.println("- 公共JAR目录: " + publicJarDir);
//            System.out.println("- 恢复WAR路径: " + restoredWarPath);
//            System.out.println("- 本地tar镜像: " + localTarImagePath);
//            System.out.println("- 目标镜像: " + targetImage);
//
//            DockerImageMerger.restoreWarPackage(dedupedWarPath, manifestPath, publicJarDir, restoredWarPath);
//            DockerImageMerger.buildImageWithJib(restoredWarPath, localTarImagePath, targetImage, registryConfig);
//            System.out.println("镜像重构完成！");
//        } catch (Exception e) {
//            System.err.println("操作失败: " + e.getMessage());
//            e.printStackTrace();
//            System.exit(1);
//        }
//    }
}