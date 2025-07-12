package com.icbc.sd.tmss.docker.diff.util;

import com.icbc.sd.tmss.docker.diff.model.DockerImage;
import com.icbc.sd.tmss.docker.diff.model.DockerLayer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.*;

/**
 * 管理Docker镜像层的指纹记录
 * 支持版本管理、公共目录存储和软连接机制
 */
public class LayerRecordManager {
    private static final Logger logger = LoggerFactory.getLogger(LayerRecordManager.class);
    private static final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    
    // 目录结构
    private File baseDir;
    private File layersDir;      // 公共层存储目录
    private File versionsDir;    // 版本记录目录
    private File currentVersionFile; // 当前版本文件
    
    // 记录结构: 指纹 -> 层记录
    private Map<String, LayerRecord> layerRecords = new HashMap<>();
    private int currentVersion = 0;
    
    /**
     * 创建一个新的层记录管理器
     * 支持向后兼容：可以接受目录或文件
     * 
     * @param fileOrDir 基础目录或记录文件
     */
    public LayerRecordManager(File fileOrDir) {
        // 判断是文件还是目录
        if (fileOrDir.isDirectory()) {
            // 如果是目录，使用新的API
            this.baseDir = fileOrDir;
            this.layersDir = new File(baseDir, "layers");
            this.versionsDir = new File(baseDir, "versions");
            this.currentVersionFile = new File(baseDir, "current_version");
            
            initializeDirectories();
            loadCurrentVersion();
            loadRecords();
        } else {
            // 如果是文件，使用兼容模式
            this.baseDir = fileOrDir.getParentFile();
            this.layersDir = new File(baseDir, "layers");
            this.versionsDir = new File(baseDir, "versions");
            this.currentVersionFile = new File(baseDir, "current_version");
            
            initializeDirectories();
            loadCurrentVersion();
            
            // 兼容模式：如果旧的记录文件存在，则加载它
            if (fileOrDir.exists()) {
                loadOldRecords(fileOrDir);
            } else {
                loadRecords();
            }
        }
    }
    
    /**
     * 初始化目录结构
     */
    private void initializeDirectories() {
        try {
            if (!baseDir.exists()) {
                baseDir.mkdirs();
            }
            if (!layersDir.exists()) {
                layersDir.mkdirs();
            }
            if (!versionsDir.exists()) {
                versionsDir.mkdirs();
            }
            logger.info("初始化目录结构: {}", baseDir.getAbsolutePath());
        } catch (Exception e) {
            logger.error("初始化目录结构失败: {}", e.getMessage());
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
                logger.info("当前版本: {}", currentVersion);
            } catch (Exception e) {
                logger.warn("无法加载当前版本号: {}", e.getMessage());
                currentVersion = 0;
            }
        } else {
            currentVersion = 0;
            logger.info("首次运行，当前版本设置为: {}", currentVersion);
        }
    }
    
    /**
     * 保存当前版本号
     */
    private void saveCurrentVersion() throws IOException {
        Files.write(currentVersionFile.toPath(), String.valueOf(currentVersion).getBytes());
        logger.info("保存当前版本: {}", currentVersion);
    }
    
    /**
     * 加载指定版本的记录
     */
    private void loadRecords() {
        if (currentVersion > 0) {
            loadVersionRecords(currentVersion);
        } else {
            logger.info("没有版本记录需要加载");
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
                layerRecords.clear();
                if (versionRecord.getLayerRecords() != null) {
                    for (LayerRecord record : versionRecord.getLayerRecords()) {
                        if (record.getFingerprint() != null) {
                            layerRecords.put(record.getFingerprint(), record);
                        }
                    }
                }
                logger.info("已加载版本 {} 的 {} 条层记录", version, layerRecords.size());
            } catch (IOException e) {
                logger.warn("无法加载版本 {} 的记录: {}", version, e.getMessage());
            }
        }
    }
    
    /**
     * 加载旧格式的记录文件（兼容性方法）
     */
    private void loadOldRecords(File recordFile) {
        try {
            LayerRecordSet recordSet = objectMapper.readValue(recordFile, LayerRecordSet.class);
            if (recordSet.getRecords() != null) {
                for (LayerRecord record : recordSet.getRecords()) {
                    if (record.getFingerprint() != null) {
                        layerRecords.put(record.getFingerprint(), record);
                    }
                }
            }
            logger.info("已加载 {} 条层记录（兼容模式）", layerRecords.size());
            
            // 如果加载了旧记录且没有版本记录，则创建版本1
            if (!layerRecords.isEmpty() && currentVersion == 0) {
                currentVersion = 1;
                saveCurrentVersion();
                
                // 创建版本1的记录
                VersionRecord versionRecord = new VersionRecord();
                versionRecord.setVersion(1);
                versionRecord.setImageId("legacy");
                versionRecord.setImageTag("imported");
                versionRecord.setLayerRecords(new ArrayList<>(layerRecords.values()));
                versionRecord.setCreatedTime(System.currentTimeMillis());
                versionRecord.setNewLayersCount(layerRecords.size());
                
                File versionFile = new File(versionsDir, "version_1.json");
                objectMapper.writeValue(versionFile, versionRecord);
                logger.info("已从旧记录创建版本1");
            }
        } catch (IOException e) {
            logger.warn("无法加载旧记录文件: {}", e.getMessage());
            loadRecords();
        }
    }
    
    /**
     * 创建新版本
     */
    public int createNewVersion(DockerImage image) throws IOException {
        int newVersion = currentVersion + 1;
        
        // 处理镜像的每一层
        List<LayerRecord> newLayerRecords = new ArrayList<>();
        for (DockerLayer layer : image.getLayers()) {
            if (layer.getFingerprint() == null) {
                layer.calculateFingerprint();
            }
            
            LayerRecord record = processLayer(layer);
            newLayerRecords.add(record);
            layerRecords.put(record.getFingerprint(), record);
        }
        
        // 保存版本记录
        VersionRecord versionRecord = new VersionRecord();
        versionRecord.setVersion(newVersion);
        versionRecord.setImageId(image.getId());
        versionRecord.setImageTag(image.getTag());
        versionRecord.setLayerRecords(new ArrayList<>(layerRecords.values()));
        versionRecord.setCreatedTime(System.currentTimeMillis());
        versionRecord.setNewLayersCount(newLayerRecords.size());
        
        File versionFile = new File(versionsDir, "version_" + newVersion + ".json");
        objectMapper.writeValue(versionFile, versionRecord);
        
        // 更新当前版本
        currentVersion = newVersion;
        saveCurrentVersion();
        
        logger.info("创建新版本 {} 成功，包含 {} 层", newVersion, layerRecords.size());
        return newVersion;
    }
    
    /**
     * 处理单个层 - 移动到公共目录
     */
    private LayerRecord processLayer(DockerLayer layer) throws IOException {
        String fingerprint = layer.getFingerprint();
        File layerFile = new File(layersDir, fingerprint);
        
        // 如果公共目录中没有该层，则移动过去
        if (!layerFile.exists() && layer.getLayerTarFile() != null && layer.getLayerTarFile().exists()) {
            Files.copy(layer.getLayerTarFile().toPath(), layerFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            logger.debug("层 {} 已移动到公共目录: {}", layer.getId(), layerFile.getAbsolutePath());
        }
        
        // 创建或更新层记录
        LayerRecord record = new LayerRecord();
        record.setId(layer.getId());
        record.setFingerprint(fingerprint);
        record.setSize(layer.getSize());
        record.setLastUpdated(System.currentTimeMillis());
        record.setStoragePath(layerFile.getAbsolutePath());
        
        return record;
    }
    
    /**
     * 在工作目录中创建软连接
     */
    public void createSymlinksInWorkDir(File workDir, DockerImage image) throws IOException {
        if (!workDir.exists()) {
            workDir.mkdirs();
        }
        
        for (DockerLayer layer : image.getLayers()) {
            if (layer.getFingerprint() == null) {
                layer.calculateFingerprint();
            }
            
            File sourceFile = new File(layersDir, layer.getFingerprint());
            File linkFile = new File(workDir, layer.getId() + ".tar");
            
            if (sourceFile.exists()) {
                // 删除已存在的文件或链接
                if (linkFile.exists()) {
                    linkFile.delete();
                }
                
                // 创建软连接
                Path sourcePath = sourceFile.toPath();
                Path linkPath = linkFile.toPath();
                Files.createSymbolicLink(linkPath, sourcePath);
                
                logger.debug("创建软连接: {} -> {}", linkFile.getAbsolutePath(), sourceFile.getAbsolutePath());
            }
        }
        
        logger.info("在工作目录 {} 中创建了 {} 个软连接", workDir.getAbsolutePath(), image.getLayers().size());
    }
    
    /**
     * 回滚到指定版本
     */
    public boolean rollbackToVersion(int targetVersion) throws IOException {
        if (targetVersion < 1 || targetVersion > currentVersion) {
            logger.error("无效的版本号: {}，当前版本: {}", targetVersion, currentVersion);
            return false;
        }
        
        File versionFile = new File(versionsDir, "version_" + targetVersion + ".json");
        if (!versionFile.exists()) {
            logger.error("版本 {} 的记录文件不存在", targetVersion);
            return false;
        }
        
        // 加载目标版本的记录
        loadVersionRecords(targetVersion);
        
        // 更新当前版本
        currentVersion = targetVersion;
        saveCurrentVersion();
        
        logger.info("成功回滚到版本 {}", targetVersion);
        return true;
    }
    
    /**
     * 获取版本历史
     */
    public List<VersionRecord> getVersionHistory() throws IOException {
        List<VersionRecord> history = new ArrayList<>();
        
        for (int i = 1; i <= currentVersion; i++) {
            File versionFile = new File(versionsDir, "version_" + i + ".json");
            if (versionFile.exists()) {
                try {
                    VersionRecord record = objectMapper.readValue(versionFile, VersionRecord.class);
                    history.add(record);
                } catch (IOException e) {
                    logger.warn("无法加载版本 {} 的记录: {}", i, e.getMessage());
                }
            }
        }
        
        return history;
    }
    
    /**
     * 清理未使用的层文件
     */
    public void cleanupUnusedLayers() throws IOException {
        Set<String> usedFingerprints = new HashSet<>();
        
        // 收集所有版本中使用的指纹
        for (int i = 1; i <= currentVersion; i++) {
            File versionFile = new File(versionsDir, "version_" + i + ".json");
            if (versionFile.exists()) {
                try {
                    VersionRecord record = objectMapper.readValue(versionFile, VersionRecord.class);
                    if (record.getLayerRecords() != null) {
                        for (LayerRecord layerRecord : record.getLayerRecords()) {
                            usedFingerprints.add(layerRecord.getFingerprint());
                        }
                    }
                } catch (IOException e) {
                    logger.warn("读取版本 {} 记录失败: {}", i, e.getMessage());
                }
            }
        }
        
        // 删除未使用的层文件
        File[] layerFiles = layersDir.listFiles();
        if (layerFiles != null) {
            int deletedCount = 0;
            for (File layerFile : layerFiles) {
                if (!usedFingerprints.contains(layerFile.getName())) {
                    if (layerFile.delete()) {
                        deletedCount++;
                        logger.debug("删除未使用的层文件: {}", layerFile.getName());
                    }
                }
            }
            logger.info("清理完成，删除了 {} 个未使用的层文件", deletedCount);
        }
    }
    
    /**
     * 添加或更新层记录
     */
    public void addLayerRecord(DockerLayer layer) {
        if (layer.getFingerprint() == null) {
            try {
                layer.calculateFingerprint();
            } catch (IOException e) {
                logger.error("计算层指纹失败: {}", e.getMessage());
                return;
            }
        }
        
        LayerRecord record = layerRecords.get(layer.getFingerprint());
        if (record == null) {
            record = new LayerRecord();
        }
        
        record.setId(layer.getId());
        record.setFingerprint(layer.getFingerprint());
        record.setSize(layer.getSize());
        record.setLastUpdated(System.currentTimeMillis());
        
        layerRecords.put(layer.getFingerprint(), record);
    }
    
    /**
     * 添加Docker镜像的所有层记录
     */
    public void addImageLayers(DockerImage image) {
        for (DockerLayer layer : image.getLayers()) {
            addLayerRecord(layer);
        }
    }
    
    /**
     * 检查层在记录中是否存在
     */
    public boolean hasLayer(String fingerprint) {
        return layerRecords.containsKey(fingerprint);
    }
    
    /**
     * 将当前记录与服务器记录进行比较，确定需要上传的层
     */
    public List<DockerLayer> compareWithServerRecord(File serverRecordFile, DockerImage image) throws IOException {
        List<DockerLayer> layersToUpload = new ArrayList<>();
        
        // 如果服务器记录文件不存在，则需要上传所有层
        if (!serverRecordFile.exists()) {
            logger.info("服务器记录文件不存在，需要上传所有层");
            return new ArrayList<>(image.getLayers());
        }
        
        // 加载服务器记录
        LayerRecordManager serverRecords = new LayerRecordManager(serverRecordFile.getParentFile());
        
        // 比较每一层
        for (DockerLayer layer : image.getLayers()) {
            if (layer.getFingerprint() == null) {
                try {
                    layer.calculateFingerprint();
                } catch (IOException e) {
                    logger.error("计算层指纹失败: {}", e.getMessage());
                    // 如果计算失败，则假设需要上传
                    layersToUpload.add(layer);
                    continue;
                }
            }
            
            // 检查层是否存在于服务器记录中
            if (serverRecords.hasLayer(layer.getFingerprint())) {
                layer.setExistsOnServer(true);
                logger.debug("层 {} 已存在于服务器", layer.getId());
            } else {
                layer.setExistsOnServer(false);
                layersToUpload.add(layer);
                logger.debug("层 {} 需要上传到服务器", layer.getId());
            }
        }
        
        return layersToUpload;
    }
    
    /**
     * 获取所有的层记录
     */
    public Collection<LayerRecord> getAllRecords() {
        return layerRecords.values();
    }
    
    /**
     * 获取当前版本号
     */
    public int getCurrentVersion() {
        return currentVersion;
    }
    
    /**
     * 获取基础目录
     */
    public File getBaseDir() {
        return baseDir;
    }
    
    /**
     * 获取层存储目录
     */
    public File getLayersDir() {
        return layersDir;
    }
    
    /**
     * 保存层记录到文件（兼容性方法）
     */
    public void saveRecords() throws IOException {
        if (currentVersion > 0) {
            // 更新当前版本的记录
            VersionRecord versionRecord = new VersionRecord();
            versionRecord.setVersion(currentVersion);
            versionRecord.setImageId("updated");
            versionRecord.setImageTag("current");
            versionRecord.setLayerRecords(new ArrayList<>(layerRecords.values()));
            versionRecord.setCreatedTime(System.currentTimeMillis());
            versionRecord.setNewLayersCount(layerRecords.size());
            
            File versionFile = new File(versionsDir, "version_" + currentVersion + ".json");
            objectMapper.writeValue(versionFile, versionRecord);
            logger.info("已保存 {} 条层记录到版本 {}", layerRecords.size(), currentVersion);
        } else {
            // 如果没有版本，创建版本1
            currentVersion = 1;
            saveCurrentVersion();
            
            VersionRecord versionRecord = new VersionRecord();
            versionRecord.setVersion(1);
            versionRecord.setImageId("initial");
            versionRecord.setImageTag("v1");
            versionRecord.setLayerRecords(new ArrayList<>(layerRecords.values()));
            versionRecord.setCreatedTime(System.currentTimeMillis());
            versionRecord.setNewLayersCount(layerRecords.size());
            
            File versionFile = new File(versionsDir, "version_1.json");
            objectMapper.writeValue(versionFile, versionRecord);
            logger.info("已创建版本1，保存 {} 条层记录", layerRecords.size());
        }
    }
    
    /**
     * 获取记录文件（兼容性方法）
     * 
     * @return 记录文件
     */
    public File getRecordFile() {
        // 为了兼容性，生成一个临时的记录文件
        File recordFile = new File(baseDir, "layers_record.json");
        
        try {
            // 如果文件不存在，创建一个包含当前层记录的文件
            if (!recordFile.exists()) {
                LayerRecordSet recordSet = new LayerRecordSet();
                recordSet.setRecords(new ArrayList<>(layerRecords.values()));
                recordSet.setLastUpdated(System.currentTimeMillis());
                objectMapper.writeValue(recordFile, recordSet);
                logger.debug("创建兼容性记录文件: {}", recordFile.getAbsolutePath());
            }
        } catch (IOException e) {
            logger.warn("创建兼容性记录文件失败: {}", e.getMessage());
        }
        
        return recordFile;
    }
    
    /**
     * 版本记录类
     */
    public static class VersionRecord {
        private int version;
        private String imageId;
        private String imageTag;
        private List<LayerRecord> layerRecords;
        private long createdTime;
        private int newLayersCount;
        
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
        
        public List<LayerRecord> getLayerRecords() {
            return layerRecords;
        }
        
        public void setLayerRecords(List<LayerRecord> layerRecords) {
            this.layerRecords = layerRecords;
        }
        
        public long getCreatedTime() {
            return createdTime;
        }
        
        public void setCreatedTime(long createdTime) {
            this.createdTime = createdTime;
        }
        
        public int getNewLayersCount() {
            return newLayersCount;
        }
        
        public void setNewLayersCount(int newLayersCount) {
            this.newLayersCount = newLayersCount;
        }
    }
    
    /**
     * 表示一组层记录的类
     */
    public static class LayerRecordSet {
        private List<LayerRecord> records;
        private long lastUpdated;
        
        public List<LayerRecord> getRecords() {
            return records;
        }
        
        public void setRecords(List<LayerRecord> records) {
            this.records = records;
        }
        
        public long getLastUpdated() {
            return lastUpdated;
        }
        
        public void setLastUpdated(long lastUpdated) {
            this.lastUpdated = lastUpdated;
        }
    }
    
    /**
     * 表示一个层记录的类
     */
    public static class LayerRecord {
        private String id;
        private String fingerprint;
        private long size;
        private long lastUpdated;
        private String storagePath;
        
        public String getId() {
            return id;
        }
        
        public void setId(String id) {
            this.id = id;
        }
        
        public String getFingerprint() {
            return fingerprint;
        }
        
        public void setFingerprint(String fingerprint) {
            this.fingerprint = fingerprint;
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
    }
} 