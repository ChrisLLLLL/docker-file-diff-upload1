package com.icbc.sd.tmss.docker.diff.model;

import java.util.Map;

/**
 * 版本信息实体，包含版本号和所有JAR信息
 */
public class VersionInfo {
    private final int versionNumber;
    private final int previousVersionNumber;
    private final Map<String, JarInfo> allJarInfos; // 所有JAR的详细信息（包括重复的）
    private final Map<String, String> allJarFingerprints; // 所有JAR的指纹映射（用于version.json）
    private final Map<String, String> retainedJarFingerprints; // 仅保留的JAR指纹
    private final int retainedJarCount;
    private final int removedJarCount;

    public VersionInfo(int versionNumber, int previousVersionNumber,
                       Map<String, JarInfo> allJarInfos,
                       Map<String, String> allJarFingerprints,
                       Map<String, String> retainedJarFingerprints,
                       int retainedJarCount, int removedJarCount) {
        this.versionNumber = versionNumber;
        this.previousVersionNumber = previousVersionNumber;
        this.allJarInfos = allJarInfos;
        this.allJarFingerprints = allJarFingerprints;
        this.retainedJarFingerprints = retainedJarFingerprints;
        this.retainedJarCount = retainedJarCount;
        this.removedJarCount = removedJarCount;
    }

    public int getVersionNumber() { return versionNumber; }
    public int getPreviousVersionNumber() { return previousVersionNumber; }
    public Map<String, JarInfo> getAllJarInfos() { return allJarInfos; }
    public Map<String, String> getAllJarFingerprints() { return allJarFingerprints; }
    public Map<String, String> getRetainedJarFingerprints() { return retainedJarFingerprints; }
    public int getRetainedJarCount() { return retainedJarCount; }
    public int getRemovedJarCount() { return removedJarCount; }
}