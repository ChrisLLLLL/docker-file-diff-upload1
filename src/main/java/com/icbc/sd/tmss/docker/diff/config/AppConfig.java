package com.icbc.sd.tmss.docker.diff.config;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 应用配置类
 * 完全按照 application.json 的结构设计
 */
public class AppConfig {

    /**
     * 差异化配置
     */
    @JsonProperty("diff")
    private DiffConfig diff;

    /**
     * 合并配置
     */
    @JsonProperty("merge")
    private MergeConfig merge;

    /**
     * 通用配置
     */
    @JsonProperty("common")
    private CommonConfig common;

    /**
     * 差异化配置类
     */
    public static class DiffConfig {
        /**
         * 工作目录
         */
        @JsonProperty("workDir")
        private String workDir = System.getProperty("user.home") + "/docker-diff-work";

        @JsonProperty("encryptKey")
        private String encryptKey;

        // Getters and Setters
        public String getWorkDir() {
            return workDir;
        }

        public void setWorkDir(String workDir) {
            this.workDir = workDir;
        }

        public String getEncryptKey() {
            return encryptKey;
        }

        public void setEncryptKey(String encryptKey) {
            this.encryptKey = encryptKey;
        }
    }

    /**
     * 合并配置类
     */
    public static class MergeConfig {
        /**
         * 工作目录
         */
        @JsonProperty("workDir")
        private String workDir = System.getProperty("user.home") + "/docker-merge-work";

        /**
         * 基础镜像
         */
        @JsonProperty("fromImage")
        private String fromImage ;

        @JsonProperty("encryptKey")
        private String encryptKey;

        // Getters and Setters
        public String getWorkDir() {
            return workDir;
        }

        public void setWorkDir(String workDir) {
            this.workDir = workDir;
        }

        public String getFromImage() {
            return fromImage;
        }

        public void setFromImage(String fromImage) {
            this.fromImage = fromImage;
        }

        public String getEncryptKey() {
            return encryptKey;
        }

        public void setEncryptKey(String encryptKey) {
            this.encryptKey = encryptKey;
        }
    }

    /**
     * 通用配置类
     */
    public static class CommonConfig {
        /**
         * Web应用路径
         */
        @JsonProperty("webAppPath")
        private String webAppPath = "content\\usr\\local\\tomcat\\webapps\\ROOT\\";

        // Getters and Setters
        public String getWebAppPath() {
            return webAppPath;
        }

        public void setWebAppPath(String webAppPath) {
            this.webAppPath = webAppPath;
        }
    }

    // 主配置类的 Getters and Setters
    public DiffConfig getDiff() {
        return diff;
    }

    public void setDiff(DiffConfig diff) {
        this.diff = diff;
    }

    public MergeConfig getMerge() {
        return merge;
    }

    public void setMerge(MergeConfig merge) {
        this.merge = merge;
    }

    public CommonConfig getCommon() {
        return common;
    }

    public void setCommon(CommonConfig common) {
        this.common = common;
    }
}