package com.icbc.sd.tmss.docker.diff.model;

import java.util.List;

/**
 * JAR版本记录
 */
public class VersionRecord {
    private int version;
    private long createdTime;
    private int totalJarNum;
    private List<Jar> jars;
    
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
    
    public List<Jar> getJars() {
        return jars;
    }
    
    public void setJars(List<Jar> jars) {
        this.jars = jars;
    }
    
    public int getTotalJarNum() {
        return totalJarNum;
    }
    
    public void setTotalJarNum(int totalJarNum) {
        this.totalJarNum = totalJarNum;
    }
}