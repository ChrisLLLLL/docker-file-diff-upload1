package com.docker.upload.util;

import com.docker.upload.model.DockerImage;
import com.docker.upload.model.DockerLayer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 管理Docker镜像层的指纹记录
 */
public class LayerRecordManager {
    private static final Logger logger = LoggerFactory.getLogger(LayerRecordManager.class);
    private static final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    
    // 记录结构: 指纹 -> 层记录
    private Map<String, LayerRecord> layerRecords = new HashMap<>();
    private File recordFile;
    
    /**
     * 创建一个新的层记录管理器
     * 
     * @param recordFile 记录文件
     */
    public LayerRecordManager(File recordFile) {
        this.recordFile = recordFile;
        loadRecords();
    }
    
    /**
     * 加载现有的层记录
     */
    private void loadRecords() {
        if (recordFile.exists()) {
            try {
                LayerRecordSet recordSet = objectMapper.readValue(recordFile, LayerRecordSet.class);
                if (recordSet.getRecords() != null) {
                    for (LayerRecord record : recordSet.getRecords()) {
                        if (record.getFingerprint() != null) {
                            layerRecords.put(record.getFingerprint(), record);
                        }
                    }
                }
                logger.info("已加载 {} 条层记录", layerRecords.size());
            } catch (IOException e) {
                logger.warn("无法加载层记录文件: {}", e.getMessage());
            }
        }
    }
    
    /**
     * 保存层记录到文件
     */
    public void saveRecords() throws IOException {
        LayerRecordSet recordSet = new LayerRecordSet();
        recordSet.setRecords(new ArrayList<>(layerRecords.values()));
        recordSet.setLastUpdated(System.currentTimeMillis());
        objectMapper.writeValue(recordFile, recordSet);
        logger.info("已保存 {} 条层记录到 {}", layerRecords.size(), recordFile.getAbsolutePath());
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
     * 
     * @param serverRecordFile 服务器记录文件
     * @param image 要上传的Docker镜像
     * @return 需要上传的层列表
     */
    public List<DockerLayer> compareWithServerRecord(File serverRecordFile, DockerImage image) throws IOException {
        List<DockerLayer> layersToUpload = new ArrayList<>();
        
        // 如果服务器记录文件不存在，则需要上传所有层
        if (!serverRecordFile.exists()) {
            logger.info("服务器记录文件不存在，需要上传所有层");
            return new ArrayList<>(image.getLayers());
        }
        
        // 加载服务器记录
        LayerRecordManager serverRecords = new LayerRecordManager(serverRecordFile);
        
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
     * 获取记录文件
     * @return 记录文件
     */
    public File getRecordFile() {
        return recordFile;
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
    }
} 