package com.icbc.sd.tmss.docker.diff.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.icbc.sd.tmss.docker.diff.model.Jar;
import com.icbc.sd.tmss.docker.diff.model.JarEx;
import com.icbc.sd.tmss.docker.diff.model.VersionRecord;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
    
    private int currentVersion = 0;
    
    // 记录结构: 指纹 -> JAR记录
    private Map<String, Jar> jarRecords = new HashMap<>();
    
    private List<Jar> retainedJars = new ArrayList<>();
    private List<JarEx> duplicateJars = new ArrayList<>();
    
    /**
     * 创建一个新的JAR记录管理器
     *
     * @param baseDir 基础目录
     */
    public JarRecordManager(File baseDir) {
        this.baseDir = baseDir;
        this.jarsDir = new File(baseDir, "jars");
        this.versionsDir = new File(baseDir, "versions");
        this.currentVersionFile = new File(versionsDir, "current_version");
        initializeDirectories();
        loadCurrentVersion();
        loadRecords();
        
        currentVersion++;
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
            if (!versionsDir.exists()) {
                versionsDir.mkdirs();
            }
            logger.info("初始化目录结构: {}", baseDir.getAbsolutePath());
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
        File versionFile = new File(versionsDir, "version_" + version + ".json");
        if (versionFile.exists()) {
            try {
                VersionRecord versionRecord = objectMapper.readValue(versionFile, VersionRecord.class);
                jarRecords.clear();
                if (versionRecord.getJars() != null) {
                    for (Jar record : versionRecord.getJars()) {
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
    
    public void processJar(File jarFile) throws IOException {
        String fingerprint = calculateFileFingerprint(jarFile);
        
        if (hasJar(fingerprint)) {
            // 重复JAR - 移除文件但保留记录
            JarEx jar = new JarEx();
            jar.setFingerprint(fingerprint);
            jar.setFileName(jarFile.getName());
            jar.setFilePath(jarFile.getPath());
            
            duplicateJars.add(jar);
            
            FileUtils.deleteQuietly(jarFile);
        } else {
            // 新JAR - 保留文件并记录
            copyToPublicDir(jarFile, fingerprint);
            
            Jar jar = new Jar();
            jar.setFileName(jarFile.getName());
            jar.setFingerprint(fingerprint);
            jar.setVersion(String.valueOf(currentVersion));
            
            jarRecords.put(fingerprint, jar);
            
            retainedJars.add(jar);
        }
    }
    
    
    /**
     * 检查JAR是否已存在
     */
    public boolean hasJar(String fingerprint) {
        return jarRecords.containsKey(fingerprint);
    }
    
    /**
     * 获取当前版本
     */
    public int getCurrentVersion() {
        return currentVersion;
    }
   
    /**
     * 保存记录
     */
    public void saveRecords() throws IOException {
        if (currentVersion > 0) {
            File versionFile = new File(versionsDir, "version_" + currentVersion + ".json");
            VersionRecord versionRecord = new VersionRecord();
            versionRecord.setVersion(currentVersion);
            versionRecord.setJars(new ArrayList<>(jarRecords.values()));
            versionRecord.setTotalJarNum(jarRecords.size());
            versionRecord.setCreatedTime(System.currentTimeMillis());
            
            objectMapper.writeValue(versionFile, versionRecord);
            
            saveCurrentVersion();
            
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
    
    public List<JarEx> getDuplicateJars() {
        return duplicateJars;
    }
    
    public List<Jar> getRetainedJars() {
        return retainedJars;
    }
    
}