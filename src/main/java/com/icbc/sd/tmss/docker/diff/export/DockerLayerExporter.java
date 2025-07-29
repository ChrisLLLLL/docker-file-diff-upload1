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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 导出Docker镜像层到本地目录
 */
public class DockerLayerExporter {
    private static final Logger logger = LoggerFactory.getLogger(DockerLayerExporter.class);
    private static final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    
    private File exportDir; // 导出目录
    private LayerRecordManager localRecordManager; // 本地层记录管理器
    private JarRecordManager jarRecordManager; // JAR文件记录管理器
    
    /**
     * 创建一个新的Docker层导出器
     *
     * @param exportDir 导出目录
     */
    public DockerLayerExporter(File exportDir) {
        this.exportDir = exportDir;
        this.localRecordManager = new LayerRecordManager(exportDir);
        this.jarRecordManager = new JarRecordManager(exportDir);
    }
    
    /**
     * 导出Docker镜像
     *
     * @param dockerImage 要导出的Docker镜像
     * @return 包含导出信息的目录
     * @throws IOException 如果导出过程中发生IO错误
     */
    public void export(DockerImage dockerImage) {
        List<DockerImage> dockerImages = new ArrayList<>();
        dockerImages.add(dockerImage);
        
        export(dockerImages);
    }
    
    /**
     * 导出Docker镜像 - JAR优化版本
     *
     * @param dockerImages 要导出的Docker镜像列表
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
                
                // 步骤3: 将重复的jar去掉
                Map<String, String> jarFingerprints = removeDuplicateJars(integrationDir);
                logger.info("处理了 {} 个JAR文件，去除重复", jarFingerprints.size());
//
                // 步骤4: 形成最终外发的war和一个重复jar的清单
                File outputResult = createDuplicateJarManifest(image, integrationDir, jarFingerprints);
                logger.info("生成最终输出: {}", outputResult.getAbsolutePath());
//
//                // 步骤5: 压缩上一步的输出文件，并加密
//                File finalOutput = compressAndEncrypt(outputResult);
//                logger.info("最终加密输出: {}", finalOutput.getAbsolutePath());
            }
        } catch (Exception e) {
            logger.error("导出过程中发生错误", e);
            throw new RuntimeException("导出失败", e);
        }
    }
    
    /**
     * 步骤1: 抽取jib-maven插件打的几层
     * jib层通常包含应用jar、依赖jar、resources等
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
            //TODO isJib
            jibLayers.add(dockerLayer);
        }
        
        Collections.reverse(jibLayers);
        
        return jibLayers;
    }
    
    /**
     * 判断是否为jib层（包含jar文件或典型的jib目录结构）
     */
    private boolean isJibLayer(DockerLayer layer) throws IOException {
        if (layer.getLayerTarFile() == null || !layer.getLayerTarFile().exists()) {
            return false;
        }
        
        String layerId = layer.getId();
        String fingerprint = layer.getFingerprint();
        
        
        // 简单的启发式检查：包含jar文件或app目录
        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(
                new BufferedInputStream(new FileInputStream(layer.getLayerTarFile())))) {
            
            TarArchiveEntry entry;
            while ((entry = tarInput.getNextTarEntry()) != null) {
                String entryName = entry.getName();
                // 检查是否包含常见的jib目录结构
                if (entryName.contains("/app/") ||
                        entryName.contains("/libs/") ||
                        entryName.contains("/resources/") ||
                        entryName.endsWith(".jar")) {
                    return true;
                }
            }
        }
        
        return false;
    }
    
    /**
     * 步骤2: 整合进一个目录中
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
                if (!tarInput.canReadEntryData(entry) || entry.isDirectory()) {
                    continue;
                }
                
                logger.info("提取应用层tar条目：" + entry.getName());
                
                File outputFile = new File(targetDir, entry.getName());
                File parent = outputFile.getParentFile();
                if (!parent.exists()) {
                    parent.mkdirs();
                }
                
                try (FileOutputStream fos = new FileOutputStream(outputFile)) {
                    IOUtils.copy(tarInput, fos);
                }
            }
        }
    }
    
    /**
     * 步骤3: 将重复的jar去掉
     */
    private Map<String, String> removeDuplicateJars(File integrationDir) throws IOException {
        Map<String, String> jarFingerprints = new HashMap<>();
        
        // 找到所有jar文件
        Collection<File> jarFiles = FileUtils.listFiles(integrationDir, new String[]{"jar"}, true);
        logger.info("找到 {} 个JAR文件", jarFiles.size());
        
        // 为每个jar计算指纹，去除重复
        for (File jarFile : jarFiles) {
            String fingerprint = calculateJarFingerprint(jarFile);
            
            if (jarFingerprints.containsKey(fingerprint)) {
                // 发现重复jar，删除当前文件
                String existingPath = jarFingerprints.get(fingerprint);
                logger.debug("发现重复JAR: {} 与 {} 相同，删除后者", existingPath, jarFile.getAbsolutePath());
                jarFile.delete();
            } else {
                // 记录jar的指纹和路径
                String relativePath = integrationDir.toURI().relativize(jarFile.toURI()).getPath();
                jarFingerprints.put(fingerprint, relativePath);
            }
        }
        
        return jarFingerprints;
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
     * 步骤4: 形成重复jar的清单
     */
    private File createDuplicateJarManifest(DockerImage image, File integrationDir, Map<String, String> jarFingerprints) throws IOException {
        // 创建JAR清单文件
        File manifestFile = new File(integrationDir, "jar_manifest.json");
        createJarManifest(jarFingerprints, manifestFile);
        
        logger.info("创建WAR文件: {}", integrationDir.getAbsolutePath());
        logger.info("创建JAR清单: {}", manifestFile.getAbsolutePath());
        
        return manifestFile;
    }
    
    /**
     * 从目录创建WAR文件
     */
    private void createWarFromDirectory(File sourceDir, File warFile) throws IOException {
        try (TarArchiveOutputStream tarOutput = new TarArchiveOutputStream(
                new BufferedOutputStream(new FileOutputStream(warFile)))) {
            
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
     * 创建JAR清单文件
     */
    private void createJarManifest(Map<String, String> jarFingerprints, File manifestFile) throws IOException {
        Map<String, Object> manifest = new HashMap<>();
        manifest.put("jar_count", jarFingerprints.size());
        manifest.put("jars", jarFingerprints);
        manifest.put("created_time", new Date().toString());
        
        objectMapper.writeValue(manifestFile, manifest);
    }
    
    /**
     * 步骤5: 压缩上一步的输出文件，并加密
     */
    private File compressAndEncrypt(File outputDir) throws IOException {
        String dirName = outputDir.getName();
        File compressedFile = new File(exportDir, dirName + ".tar.gz");
        
        // 压缩
        try (TarArchiveOutputStream tarOutput = new TarArchiveOutputStream(
                new GZIPOutputStream(new FileOutputStream(compressedFile)))) {
            
            addDirectoryToTar(tarOutput, outputDir, "");
        }
        
        logger.info("压缩完成: {}", compressedFile.getAbsolutePath());
        
        // 简单的加密（实际项目中应使用更强的加密）
        File encryptedFile = new File(exportDir, dirName + ".encrypted");
        encryptFile(compressedFile, encryptedFile);
        
        // 清理临时文件
        compressedFile.delete();
        
        return encryptedFile;
    }
    
    /**
     * 简单的文件加密（示例实现）
     */
    private void encryptFile(File sourceFile, File targetFile) throws IOException {
        // 简单的XOR加密（仅作示例，实际项目应使用AES等）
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
     * 递归查找目录中的所有JAR文件，并计算它们的指纹
     *
     * @param directory       要搜索的目录
     * @param jarFingerprints JAR文件映射（JAR文件名 -> SHA-256指纹）
     * @throws IOException 如果计算指纹过程中发生IO错误
     */
    private void findJarFiles(File directory, Map<String, String> jarFingerprints) throws IOException {
        if (!directory.isDirectory()) {
            return;
        }
        
        File[] files = directory.listFiles();
        if (files == null) {
            return;
        }
        
        for (File file : files) {
            if (file.isDirectory()) {
                findJarFiles(file, jarFingerprints);
            } else if (file.getName().toLowerCase().endsWith(".jar")) {
                // 计算JAR文件的SHA-256指纹
                String fingerprint = calculateFileFingerprint(file);
                
                // 分析JAR文件的内容，提取主要信息
                String jarInfo = analyzeJarContent(file);
                
                // 使用相对路径作为键
                String relativePath = file.getAbsolutePath()
                        .substring(directory.getParentFile().getAbsolutePath().length() + 1);
                jarFingerprints.put(relativePath + " [" + jarInfo + "]", fingerprint);
            }
        }
    }
    
    /**
     * 计算文件的SHA-256指纹
     *
     * @param file 要计算指纹的文件
     * @return SHA-256指纹
     * @throws IOException 如果计算过程中发生IO错误
     */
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
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256算法不可用", e);
        }
    }
    
    /**
     * 分析JAR文件的内容，提取主要信息
     *
     * @param jarFile JAR文件
     * @return JAR文件的主要信息
     */
    private String analyzeJarContent(File jarFile) {
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(jarFile))) {
            ZipEntry entry;
            String version = "unknown";
            String groupId = "unknown";
            String artifactId = "unknown";
            
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                
                // 检查是否是Maven POM属性文件
                if (name.startsWith("META-INF/maven/") && name.endsWith("/pom.properties")) {
                    java.util.Properties props = new java.util.Properties();
                    props.load(zis);
                    
                    version = props.getProperty("version", version);
                    groupId = props.getProperty("groupId", groupId);
                    artifactId = props.getProperty("artifactId", artifactId);
                    
                    // 找到POM属性后退出循环
                    break;
                }
            }
            
            return artifactId + "-" + version;
        } catch (IOException e) {
            return "unknown";
        }
    }
}