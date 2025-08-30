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
         * 路径配置
         */
        @JsonProperty("paths")
        private PathConfig paths;
        
        // Getters and Setters
        public PathConfig getPaths() {
            return paths;
        }
        
        public void setPaths(PathConfig paths) {
            this.paths = paths;
        }
    }
    
    /**
     * 合并配置类
     */
    public static class MergeConfig {
        /**
         * 路径配置
         */
        @JsonProperty("paths")
        private PathConfig paths;
        
        // Getters and Setters
        public PathConfig getPaths() {
            return paths;
        }
        
        public void setPaths(PathConfig paths) {
            this.paths = paths;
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
    
    /**
     * 路径配置类
     */
    public static class PathConfig {
        /**
         * 工作目录
         */
        @JsonProperty("workDir")
        private String workDir = System.getProperty("user.home") + "/docker-diff-work";
        
        // Getters and Setters
        public String getWorkDir() {
            return workDir;
        }
        
        public void setWorkDir(String workDir) {
            this.workDir = workDir;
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