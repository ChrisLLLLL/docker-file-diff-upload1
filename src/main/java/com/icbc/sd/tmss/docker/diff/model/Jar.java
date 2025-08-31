package com.icbc.sd.tmss.docker.diff.model;

/**
 * JAR文件信息实体，用于生成详细清单
 */
public class Jar {
    private String fingerprint;       // 指纹(SHA-256)
    private String fileName;          // 文件名
    private String version;           // 引入版本号
    private String imageName;         //引入镜像名字
    private String imageTag;         //引入镜像名字
    
    public String getFingerprint() {
        return fingerprint;
    }
    
    public void setFingerprint(String fingerprint) {
        this.fingerprint = fingerprint;
    }
    
    public String getFileName() {
        return fileName;
    }
    
    public void setFileName(String fileName) {
        this.fileName = fileName;
    }
    
    public String getVersion() {
        return version;
    }
    
    public void setVersion(String version) {
        this.version = version;
    }
    
    public String getImageName() {
        return imageName;
    }
    
    public void setImageName(String imageName) {
        this.imageName = imageName;
    }
    
    public String getImageTag() {
        return imageTag;
    }
    
    public void setImageTag(String imageTag) {
        this.imageTag = imageTag;
    }
}
