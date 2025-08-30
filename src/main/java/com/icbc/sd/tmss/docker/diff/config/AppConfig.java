package com.icbc.sd.tmss.docker.diff.config;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 应用配置类
 * 支持从配置文件中读取各种参数，避免硬编码
 */
public class AppConfig {
    
    /**
     * 路径配置
     */
    @JsonProperty("paths")
    private PathConfig paths;
    
    /**
     * 导出配置
     */
    @JsonProperty("export")
    private ExportConfig export;
    
    /**
     * 镜像仓库配置
     */
    @JsonProperty("registry")
    private RegistryConfig registry;
    
    /**
     * 版本控制配置
     */
    @JsonProperty("version")
    private VersionConfig version;
    
    /**
     * WAR包配置
     */
    @JsonProperty("war")
    private WarConfig war;
    
    /**
     * 路径配置类
     */
    public static class PathConfig {
        /**
         * 工作目录
         */
        @JsonProperty("workDir")
        private String workDir = System.getProperty("user.home") + "/docker-diff-work";
        
        /**
         * Docker镜像文件路径
         */
        @JsonProperty("imageTarPath")
        private String imageTarPath;
        
        // Getters and Setters
        public String getWorkDir() {
            return workDir;
        }
        
        public void setWorkDir(String workDir) {
            this.workDir = workDir;
        }
        
        public String getImageTarPath() {
            return imageTarPath;
        }
        
        public void setImageTarPath(String imageTarPath) {
            this.imageTarPath = imageTarPath;
        }
        
    }
    
    /**
     * 导出配置类
     */
    public static class ExportConfig {
        /**
         * 是否要求Web应用结构
         */
        @JsonProperty("requireWebAppStructure")
        private boolean requireWebAppStructure = true;
        
        /**
         * 备选WAR源目录
         */
        @JsonProperty("alternativeWarSourceDir")
        private String alternativeWarSourceDir;
        
        /**
         * 是否启用压缩
         */
        @JsonProperty("enableCompression")
        private boolean enableCompression = true;
        
        /**
         * 是否启用加密
         */
        @JsonProperty("enableEncryption")
        private boolean enableEncryption = false;
        
        /**
         * 导出文件名模式
         */
        @JsonProperty("filenamePattern")
        private String filenamePattern = "{imageName}-{imageTag}_v{version}";
        
        // Getters and Setters
        public boolean isRequireWebAppStructure() {
            return requireWebAppStructure;
        }
        
        public void setRequireWebAppStructure(boolean requireWebAppStructure) {
            this.requireWebAppStructure = requireWebAppStructure;
        }
        
        public String getAlternativeWarSourceDir() {
            return alternativeWarSourceDir;
        }
        
        public void setAlternativeWarSourceDir(String alternativeWarSourceDir) {
            this.alternativeWarSourceDir = alternativeWarSourceDir;
        }
        
        public boolean isEnableCompression() {
            return enableCompression;
        }
        
        public void setEnableCompression(boolean enableCompression) {
            this.enableCompression = enableCompression;
        }
        
        public boolean isEnableEncryption() {
            return enableEncryption;
        }
        
        public void setEnableEncryption(boolean enableEncryption) {
            this.enableEncryption = enableEncryption;
        }
        
        public String getFilenamePattern() {
            return filenamePattern;
        }
        
        public void setFilenamePattern(String filenamePattern) {
            this.filenamePattern = filenamePattern;
        }
    }
    
    /**
     * 镜像仓库配置类
     */
    public static class RegistryConfig {
        /**
         * 仓库地址
         */
        @JsonProperty("url")
        private String url;
        
        /**
         * 用户名
         */
        @JsonProperty("username")
        private String username;
        
        /**
         * 密码
         */
        @JsonProperty("password")
        private String password;
        
        /**
         * 是否允许不安全的仓库
         */
        @JsonProperty("allowInsecure")
        private boolean allowInsecure = true;
        
        /**
         * 目标镜像名称
         */
        @JsonProperty("targetImage")
        private String targetImage;
        
        // Getters and Setters
        public String getUrl() {
            return url;
        }
        
        public void setUrl(String url) {
            this.url = url;
        }
        
        public String getUsername() {
            return username;
        }
        
        public void setUsername(String username) {
            this.username = username;
        }
        
        public String getPassword() {
            return password;
        }
        
        public void setPassword(String password) {
            this.password = password;
        }
        
        public boolean isAllowInsecure() {
            return allowInsecure;
        }
        
        public void setAllowInsecure(boolean allowInsecure) {
            this.allowInsecure = allowInsecure;
        }
        
        public String getTargetImage() {
            return targetImage;
        }
        
        public void setTargetImage(String targetImage) {
            this.targetImage = targetImage;
        }
    }
    
    /**
     * 版本控制配置类
     */
    public static class VersionConfig {
        /**
         * 是否启用版本控制
         */
        @JsonProperty("enabled")
        private boolean enabled = true;
        
        /**
         * 最大保留版本数
         */
        @JsonProperty("maxVersions")
        private int maxVersions = 10;
        
        /**
         * 是否自动清理未使用的文件
         */
        @JsonProperty("autoCleanup")
        private boolean autoCleanup = true;
        
        /**
         * 清理间隔天数
         */
        @JsonProperty("cleanupIntervalDays")
        private int cleanupIntervalDays = 7;
        
        // Getters and Setters
        public boolean isEnabled() {
            return enabled;
        }
        
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
        
        public int getMaxVersions() {
            return maxVersions;
        }
        
        public void setMaxVersions(int maxVersions) {
            this.maxVersions = maxVersions;
        }
        
        public boolean isAutoCleanup() {
            return autoCleanup;
        }
        
        public void setAutoCleanup(boolean autoCleanup) {
            this.autoCleanup = autoCleanup;
        }
        
        public int getCleanupIntervalDays() {
            return cleanupIntervalDays;
        }
        
        public void setCleanupIntervalDays(int cleanupIntervalDays) {
            this.cleanupIntervalDays = cleanupIntervalDays;
        }
    }
    
    /**
     * WAR包配置类
     */
    public static class WarConfig {
        /**
         * 路径前缀移除规则
         */
        @JsonProperty("pathPrefixToRemove")
        private String pathPrefixToRemove = "content\\usr\\local\\tomcat\\webapps\\ROOT\\";
        
        /**
         * 恢复后的WAR包路径
         */
        @JsonProperty("restoredWarPath")
        private String restoredWarPath;
        
        /**
         * 去重后的WAR包路径
         */
        @JsonProperty("dedupedWarPath")
        private String dedupedWarPath;
        
        /**
         * JAR清单文件路径
         */
        @JsonProperty("manifestPath")
        private String manifestPath;
        
        /**
         * 本地tar镜像路径
         */
        @JsonProperty("localTarImagePath")
        private String localTarImagePath;
        
        // Getters and Setters
        public String getPathPrefixToRemove() {
            return pathPrefixToRemove;
        }
        
        public void setPathPrefixToRemove(String pathPrefixToRemove) {
            this.pathPrefixToRemove = pathPrefixToRemove;
        }
        
        public String getRestoredWarPath() {
            return restoredWarPath;
        }
        
        public void setRestoredWarPath(String restoredWarPath) {
            this.restoredWarPath = restoredWarPath;
        }
        
        public String getDedupedWarPath() {
            return dedupedWarPath;
        }
        
        public void setDedupedWarPath(String dedupedWarPath) {
            this.dedupedWarPath = dedupedWarPath;
        }
        
        public String getManifestPath() {
            return manifestPath;
        }
        
        public void setManifestPath(String manifestPath) {
            this.manifestPath = manifestPath;
        }
        
        public String getLocalTarImagePath() {
            return localTarImagePath;
        }
        
        public void setLocalTarImagePath(String localTarImagePath) {
            this.localTarImagePath = localTarImagePath;
        }
    }
    
    // 主配置类的 Getters and Setters
    public PathConfig getPaths() {
        return paths;
    }
    
    public void setPaths(PathConfig paths) {
        this.paths = paths;
    }
    
    public ExportConfig getExport() {
        return export;
    }
    
    public void setExport(ExportConfig export) {
        this.export = export;
    }
    
    public RegistryConfig getRegistry() {
        return registry;
    }
    
    public void setRegistry(RegistryConfig registry) {
        this.registry = registry;
    }
    
    public VersionConfig getVersion() {
        return version;
    }
    
    public void setVersion(VersionConfig version) {
        this.version = version;
    }
    
    public WarConfig getWar() {
        return war;
    }
    
    public void setWar(WarConfig war) {
        this.war = war;
    }
}
