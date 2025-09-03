package com.icbc.sd.tmss.docker.diff.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public class ManifestFile {
    private int version;
    
    private long createdTime;
    
    private int totalJarCount;
    private int duplicatedJarCount;
    private int retainedJarCount;
    
    private String tarFileName;

    private String imageName;
    private String imageTag;
    
    private List<JarEx> duplicateJars;
    
    public int getVersion() {
        return version;
    }
    
    public void setVersion(int version) {
        this.version = version;
    }
    
    public long getCreatedTime() {
        return createdTime;
    }
    
    public void setCreatedTime(long createdTime) {
        this.createdTime = createdTime;
    }
    
    public int getTotalJarCount() {
        return totalJarCount;
    }
    
    public void setTotalJarCount(int totalJarCount) {
        this.totalJarCount = totalJarCount;
    }
    
    public int getDuplicatedJarCount() {
        return duplicatedJarCount;
    }
    
    public void setDuplicatedJarCount(int duplicatedJarCount) {
        this.duplicatedJarCount = duplicatedJarCount;
    }
    
    public int getRetainedJarCount() {
        return retainedJarCount;
    }
    
    public void setRetainedJarCount(int retainedJarCount) {
        this.retainedJarCount = retainedJarCount;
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
    
    public List<JarEx> getDuplicateJars() {
        return duplicateJars;
    }
    
    public void setDuplicateJars(List<JarEx> duplicateJars) {
        this.duplicateJars = duplicateJars;
    }

    public String getTarFileName() {
        return tarFileName;
    }

    public void setTarFileName(String tarFileName) {
        this.tarFileName = tarFileName;
    }
}