package com.icbc.sd.tmss.docker.diff.model;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 表示Docker镜像的一个层
 */
public class DockerLayer {
    private String id; // 层ID
    private String parentId; // 父层ID
    private File layerFile; // 层的tar文件
    private File layerTarFile; // 层的tar文件
    private long size; // 层大小(字节)
    private String fingerprint; // 层内容指纹(SHA-256哈希值)
    private boolean existsOnServer; // 该层是否已存在于服务器
    
    public DockerLayer() {
    }
    
    public DockerLayer(String id, String parentId, File layerFile, File layerTarFile, long size) {
        this.id = id;
        this.parentId = parentId;
        this.layerFile = layerFile;
        this.layerTarFile = layerTarFile;
        this.size = size;
    }
    
    /**
     * 计算层文件的SHA-256指纹
     *
     * @throws IOException 如果读取文件失败
     */
    public void calculateFingerprint() throws IOException {
        if (layerTarFile == null || !layerTarFile.exists()) {
            throw new IOException("层文件不存在");
        }
        
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (FileInputStream fis = new FileInputStream(layerTarFile)) {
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
            this.fingerprint = hexString.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256算法不可用", e);
        }
    }
    
    // Getters and setters
    public String getId() {
        return id;
    }
    
    public void setId(String id) {
        this.id = id;
    }
    
    public String getParentId() {
        return parentId;
    }
    
    public void setParentId(String parentId) {
        this.parentId = parentId;
    }
    
    public File getLayerFile() {
        return layerFile;
    }
    
    public void setLayerFile(File layerFile) {
        this.layerFile = layerFile;
    }
    
    public File getLayerTarFile() {
        return layerTarFile;
    }
    
    public void setLayerTarFile(File layerTarFile) {
        this.layerTarFile = layerTarFile;
    }
    
    public long getSize() {
        return size;
    }
    
    public void setSize(long size) {
        this.size = size;
    }
    
    public String getFingerprint() {
        return fingerprint;
    }
    
    public void setFingerprint(String fingerprint) {
        this.fingerprint = fingerprint;
    }
    
    public boolean isExistsOnServer() {
        return existsOnServer;
    }
    
    public void setExistsOnServer(boolean existsOnServer) {
        this.existsOnServer = existsOnServer;
    }
    
    @Override
    public String toString() {
        return "DockerLayer{" +
                "id='" + id + '\'' +
                ", parentId='" + parentId + '\'' +
                ", size=" + size +
                ", fingerprint='" + fingerprint + '\'' +
                ", existsOnServer=" + existsOnServer +
                '}';
    }
}