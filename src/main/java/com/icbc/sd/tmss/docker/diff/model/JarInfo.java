package com.icbc.sd.tmss.docker.diff.model;

/**
 * JAR文件信息实体，用于生成详细清单
 */
public class JarInfo {
    private String originalPath;      // 原始路径
    private String fingerprint;       // 指纹(SHA-256)
    private String publicPath;        // 公共存储路径
    private String fileName;          // 文件名
    private boolean isNew;            // 是否为新增/修改的JAR

    public JarInfo(String originalPath, String fingerprint, String publicPath, String fileName, boolean isNew) {
        this.originalPath = originalPath;
        this.fingerprint = fingerprint;
        this.publicPath = publicPath;
        this.fileName = fileName;
        this.isNew = isNew;
    }

    public void setOriginalPath(String originalPath) {
        this.originalPath = originalPath;
    }

    public void setFingerprint(String fingerprint) {
        this.fingerprint = fingerprint;
    }

    public void setPublicPath(String publicPath) {
        this.publicPath = publicPath;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public void setIsNew(boolean isNew) {
        this.isNew = isNew;
    }

    public String getOriginalPath() { return originalPath; }
    public String getFingerprint() { return fingerprint; }
    public String getPublicPath() { return publicPath; }
    public String getFileName() { return fileName; }
    public boolean isNew() { return isNew; }
}
