package com.icbc.sd.tmss.docker.diff.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.icbc.sd.tmss.docker.diff.model.DockerImage;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 管理Docker层中JAR文件的指纹记录
 * 支持版本管理、公共目录存储和JAR去重
 */
public class JarRecordManager {
    private static final Logger logger = LoggerFactory.getLogger(JarRecordManager.class);
    private static final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    
    // 目录结构
    private File baseDir;
    private File jarsDir;        // 公共JAR存储目录
    private File tempDir;        // 公共JAR存储目录
    private File versionsDir;    // 版本记录目录
    private File currentVersionFile; // 当前版本文件
    
    // 记录结构: 指纹 -> JAR记录
    private Map<String, JarRecord> jarRecords = new HashMap<>();
    private int currentVersion = 0;
    
    /**
     * 创建一个新的JAR记录管理器
     *
     * @param baseDir 基础目录
     */
    public JarRecordManager(File baseDir) {
        this.baseDir = baseDir;
        this.jarsDir = new File(baseDir, "jars");
        this.tempDir = new File(new File(baseDir, "temp"), "jars");
        this.versionsDir = new File(baseDir, "versions");
        this.currentVersionFile = new File(baseDir, "current_jar_version");
        initializeDirectories();
        loadCurrentVersion();
        loadRecords();
    }
    
    /**
     * 初始化目录结构
     */
    private void initializeDirectories() {
        try {
            if (!baseDir.exists()) {
                baseDir.mkdirs();
            }
            if (!jarsDir.exists()) {
                jarsDir.mkdirs();
            }
            if (!tempDir.exists()) {
                tempDir.mkdirs();
            }
            if (!versionsDir.exists()) {
                versionsDir.mkdirs();
            }
            logger.info("初始化JAR目录结构: {}", baseDir.getAbsolutePath());
        } catch (Exception e) {
            logger.error("初始化JAR目录结构失败: {}", e.getMessage());
        }
    }
    
    /**
     * 加载当前版本号
     */
    private void loadCurrentVersion() {
        if (currentVersionFile.exists()) {
            try {
                byte[] bytes = Files.readAllBytes(currentVersionFile.toPath());
                String versionStr = new String(bytes).trim();
                currentVersion = Integer.parseInt(versionStr);
                logger.info("当前JAR版本: {}", currentVersion);
            } catch (Exception e) {
                logger.warn("无法加载当前JAR版本号: {}", e.getMessage());
                currentVersion = 0;
            }
        } else {
            currentVersion = 0;
            logger.info("首次运行，当前JAR版本设置为: {}", currentVersion);
        }
    }
    
    /**
     * 保存当前版本号
     */
    private void saveCurrentVersion() throws IOException {
        Files.write(currentVersionFile.toPath(), String.valueOf(currentVersion).getBytes());
        logger.info("保存当前JAR版本: {}", currentVersion);
    }
    
    /**
     * 加载指定版本的记录
     */
    private void loadRecords() {
        if (currentVersion > 0) {
            loadVersionRecords(currentVersion);
        } else {
            logger.info("没有JAR版本记录需要加载");
        }
    }
    
    /**
     * 加载指定版本的记录
     */
    private void loadVersionRecords(int version) {
        File versionFile = new File(versionsDir, "jar_version_" + version + ".json");
        if (versionFile.exists()) {
            try {
                JarVersionRecord versionRecord = objectMapper.readValue(versionFile, JarVersionRecord.class);
                jarRecords.clear();
                if (versionRecord.getJarRecords() != null) {
                    for (JarRecord record : versionRecord.getJarRecords()) {
                        if (record.getFingerprint() != null) {
                            jarRecords.put(record.getFingerprint(), record);
                        }
                    }
                }
                logger.info("已加载JAR版本 {} 的 {} 条记录", version, jarRecords.size());
            } catch (IOException e) {
                logger.warn("无法加载JAR版本 {} 的记录: {}", version, e.getMessage());
            }
        }
    }
    
    /**
     * 处理JAR文件，移动到公共目录
     */
    private JarRecord processJar(File jarFile, String relativePath, String layerId) throws IOException {
        String fingerprint = calculateFileFingerprint(jarFile);
        File publicJarFile = new File(jarsDir, fingerprint + ".jar");
        
        // 如果公共目录中没有该JAR，则复制过去
        if (!publicJarFile.exists()) {
            Files.copy(jarFile.toPath(), publicJarFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            logger.debug("JAR {} 已复制到公共目录: {}", relativePath, publicJarFile.getAbsolutePath());
        }
        
        // 创建JAR记录
        JarRecord record = new JarRecord();
        record.setFingerprint(fingerprint);
        record.setRelativePath(relativePath);
        record.setSize(jarFile.length());
        record.setLastUpdated(System.currentTimeMillis());
        record.setStoragePath(publicJarFile.getAbsolutePath());
        record.setSourceLayerId(layerId);
        
        // 分析JAR内容
        record.setJarInfo(analyzeJarContent(jarFile));
        
        return record;
    }
    
    /**
     * 处理层中的所有JAR文件
     *
     * @param layerTarFile 层tar文件
     * @param layerId      层ID
     * @return 处理的JAR文件映射
     */
    public Map<String, String> processLayerJars(File layerTarFile, String layerId) throws IOException {
        Map<String, String> jarFingerprints = new HashMap<>();
        
        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(
                new BufferedInputStream(new FileInputStream(layerTarFile)))) {
            
            TarArchiveEntry entry;
            while ((entry = tarInput.getNextTarEntry()) != null) {
                if (!tarInput.canReadEntryData(entry)) {
                    logger.warn("无法读取条目: {}", entry.getName());
                    continue;
                }
                String entryName = entry.getName();
                logger.debug("处理tar条目: {}", entryName);
                
                if (!entryName.endsWith(".jar")) {
                    continue;
                }
                
                File tempJarFile = new File(tempDir, entryName);
                extractFile(tarInput, tempJarFile);
                String fingerprint = calculateFileFingerprint(tempJarFile);
                
                if (!hasJar(fingerprint)) {
                    FileUtils.copyFile(tempJarFile, new File(jarsDir, fingerprint + ".jar"));
                    continue;
                }
                
                // 处理JAR文件
                jarFingerprints.put(fingerprint, entryName);
                
                
            }
        }
        return jarFingerprints;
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
     * 递归查找并处理目录中的所有JAR文件
     */
    private List<JarRecord> findAndProcessJarFiles(File directory, String layerId) throws IOException {
        List<JarRecord> jarRecords = new ArrayList<>();
        findJarFilesRecursive(directory, directory, jarRecords, layerId);
        return jarRecords;
    }
    
    /**
     * 递归查找JAR文件
     */
    private void findJarFilesRecursive(File currentDir, File baseDir, List<JarRecord> jarRecords, String layerId) throws IOException {
        if (!currentDir.isDirectory()) {
            return;
        }
        
        File[] files = currentDir.listFiles();
        if (files == null) {
            return;
        }
        
        for (File file : files) {
            if (file.isDirectory()) {
                findJarFilesRecursive(file, baseDir, jarRecords, layerId);
            } else if (file.getName().toLowerCase().endsWith(".jar")) {
                // 计算相对路径
                String relativePath = file.getAbsolutePath().substring(baseDir.getAbsolutePath().length() + 1);
                
                // 检查是否已存在
                String fingerprint = calculateFileFingerprint(file);
                if (!this.jarRecords.containsKey(fingerprint)) {
                    JarRecord record = processJar(file, relativePath, layerId);
                    jarRecords.add(record);
                }
            }
        }
    }
    
    /**
     * 创建新版本
     */
    public int createNewVersion(DockerImage image, Map<String, Map<String, String>> allLayerJars) throws IOException {
        int newVersion = currentVersion + 1;
        
        // 统计新JAR文件数量
        int newJarsCount = 0;
        for (JarRecord record : jarRecords.values()) {
            if (record.getLastUpdated() > System.currentTimeMillis() - 60000) { // 最近1分钟添加的
                newJarsCount++;
            }
        }
        
        // 保存版本记录
        JarVersionRecord versionRecord = new JarVersionRecord();
        versionRecord.setVersion(newVersion);
        versionRecord.setImageId(image.getId());
        versionRecord.setImageTag(image.getTag());
        versionRecord.setJarRecords(new ArrayList<>(jarRecords.values()));
        versionRecord.setCreatedTime(System.currentTimeMillis());
        versionRecord.setNewJarsCount(newJarsCount);
        
        File versionFile = new File(versionsDir, "jar_version_" + newVersion + ".json");
        objectMapper.writeValue(versionFile, versionRecord);
        
        // 更新当前版本
        currentVersion = newVersion;
        saveCurrentVersion();
        
        logger.info("创建JAR版本 {}，包含 {} 个JAR文件，其中 {} 个是新的",
                newVersion, jarRecords.size(), newJarsCount);
        
        return newVersion;
    }
    
    /**
     * 检查JAR是否已存在
     */
    public boolean hasJar(String fingerprint) {
        return jarRecords.containsKey(fingerprint);
    }
    
    /**
     * 获取所有JAR记录
     */
    public Collection<JarRecord> getAllRecords() {
        return jarRecords.values();
    }
    
    /**
     * 获取当前版本
     */
    public int getCurrentVersion() {
        return currentVersion;
    }
    
    /**
     * 获取JAR目录
     */
    public File getJarsDir() {
        return jarsDir;
    }
    
    /**
     * 保存记录
     */
    public void saveRecords() throws IOException {
        if (currentVersion > 0) {
            File versionFile = new File(versionsDir, "jar_version_" + currentVersion + ".json");
            JarVersionRecord versionRecord = new JarVersionRecord();
            versionRecord.setVersion(currentVersion);
            versionRecord.setJarRecords(new ArrayList<>(jarRecords.values()));
            versionRecord.setCreatedTime(System.currentTimeMillis());
            
            objectMapper.writeValue(versionFile, versionRecord);
            logger.info("已保存JAR记录到版本 {}", currentVersion);
        }
    }
    
    public String copyToPublicDir(File jarFile, String fingerprint) {
        try {
            File newJarFile = new File(jarsDir, fingerprint + ".jar");
            FileUtils.copyFile(jarFile, newJarFile);
            return newJarFile.getAbsolutePath();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
    
    /**
     * 计算文件的SHA-256指纹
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
                    Properties props = new Properties();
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
    
    /**
     * 删除目录及其所有内容
     */
    private void deleteDirectory(File directory) {
        if (directory.exists()) {
            File[] files = directory.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isDirectory()) {
                        deleteDirectory(file);
                    } else {
                        file.delete();
                    }
                }
            }
            directory.delete();
        }
    }
    
    /**
     * JAR版本记录
     */
    public static class JarVersionRecord {
        private int version;
        private String imageId;
        private String imageTag;
        private List<JarRecord> jarRecords;
        private long createdTime;
        private int newJarsCount;
        
        public int getVersion() {
            return version;
        }
        
        public void setVersion(int version) {
            this.version = version;
        }
        
        public String getImageId() {
            return imageId;
        }
        
        public void setImageId(String imageId) {
            this.imageId = imageId;
        }
        
        public String getImageTag() {
            return imageTag;
        }
        
        public void setImageTag(String imageTag) {
            this.imageTag = imageTag;
        }
        
        public List<JarRecord> getJarRecords() {
            return jarRecords;
        }
        
        public void setJarRecords(List<JarRecord> jarRecords) {
            this.jarRecords = jarRecords;
        }
        
        public long getCreatedTime() {
            return createdTime;
        }
        
        public void setCreatedTime(long createdTime) {
            this.createdTime = createdTime;
        }
        
        public int getNewJarsCount() {
            return newJarsCount;
        }
        
        public void setNewJarsCount(int newJarsCount) {
            this.newJarsCount = newJarsCount;
        }
    }
    
    /**
     * JAR记录
     */
    public static class JarRecord {
        private String fingerprint;
        private String relativePath;
        private long size;
        private long lastUpdated;
        private String storagePath;
        private String sourceLayerId;
        private String jarInfo;
        
        public String getFingerprint() {
            return fingerprint;
        }
        
        public void setFingerprint(String fingerprint) {
            this.fingerprint = fingerprint;
        }
        
        public String getRelativePath() {
            return relativePath;
        }
        
        public void setRelativePath(String relativePath) {
            this.relativePath = relativePath;
        }
        
        public long getSize() {
            return size;
        }
        
        public void setSize(long size) {
            this.size = size;
        }
        
        public long getLastUpdated() {
            return lastUpdated;
        }
        
        public void setLastUpdated(long lastUpdated) {
            this.lastUpdated = lastUpdated;
        }
        
        public String getStoragePath() {
            return storagePath;
        }
        
        public void setStoragePath(String storagePath) {
            this.storagePath = storagePath;
        }
        
        public String getSourceLayerId() {
            return sourceLayerId;
        }
        
        public void setSourceLayerId(String sourceLayerId) {
            this.sourceLayerId = sourceLayerId;
        }
        
        public String getJarInfo() {
            return jarInfo;
        }
        
        public void setJarInfo(String jarInfo) {
            this.jarInfo = jarInfo;
        }
    }
} 