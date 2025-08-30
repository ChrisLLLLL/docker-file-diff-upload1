package com.icbc.sd.tmss.docker.diff.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * 配置管理器
 * 支持从多种配置文件格式读取配置，包括JSON和Properties
 * 支持外挂配置文件，可在JAR包外部进行配置
 */
public class ConfigManager {
    
    private static final Logger logger = LoggerFactory.getLogger(ConfigManager.class);
    private static final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    
    // 默认配置文件名
    private static final String DEFAULT_CONFIG_FILE = "application.json";
    private static final String DEFAULT_PROPERTIES_FILE = "application.properties";
    
    // 单例实例
    private static volatile ConfigManager instance;
    private AppConfig appConfig;
    
    private ConfigManager() {
        loadConfig();
    }
    
    /**
     * 获取单例实例
     */
    public static ConfigManager getInstance() {
        if (instance == null) {
            synchronized (ConfigManager.class) {
                if (instance == null) {
                    instance = new ConfigManager();
                }
            }
        }
        return instance;
    }
    
    /**
     * 加载配置
     */
    private void loadConfig() {
        appConfig = new AppConfig();
        
        // 按优先级尝试加载配置文件
        boolean loaded = false;
        
        // 1. 尝试从外部配置文件加载（JAR包同级目录）
        loaded = tryLoadExternalConfig();
        
        // 2. 尝试从系统属性指定的配置文件加载
        if (!loaded) {
            loaded = tryLoadFromSystemProperty();
        }
        
        // 3. 尝试从classpath加载
        if (!loaded) {
            loaded = tryLoadFromClasspath();
        }
        
        // 4. 如果都没有加载成功，使用默认配置
        if (!loaded) {
            logger.info("未找到配置文件，使用默认配置");
            initializeDefaultConfig();
        }
        
        // 应用环境变量覆盖
        applyEnvironmentVariables();
        
        logger.info("配置加载完成");
    }
    
    /**
     * 尝试从外部配置文件加载（JAR包同级目录）
     */
    private boolean tryLoadExternalConfig() {
        try {
            // 获取JAR包所在目录
            String jarDir = getJarDirectory();
            
            // 尝试JSON配置文件
            File jsonConfigFile = new File(jarDir, DEFAULT_CONFIG_FILE);
            if (jsonConfigFile.exists()) {
                logger.info("发现外部JSON配置文件: {}", jsonConfigFile.getAbsolutePath());
                appConfig = objectMapper.readValue(jsonConfigFile, AppConfig.class);
                return true;
            }
            
            // 尝试Properties配置文件
            File propertiesConfigFile = new File(jarDir, DEFAULT_PROPERTIES_FILE);
            if (propertiesConfigFile.exists()) {
                logger.info("发现外部Properties配置文件: {}", propertiesConfigFile.getAbsolutePath());
                loadFromProperties(new FileInputStream(propertiesConfigFile));
                return true;
            }
            
        } catch (Exception e) {
            logger.warn("加载外部配置文件失败: {}", e.getMessage());
        }
        return false;
    }
    
    /**
     * 尝试从系统属性指定的配置文件加载
     */
    private boolean tryLoadFromSystemProperty() {
        String configPath = System.getProperty("docker.diff.config");
        if (configPath != null && !configPath.trim().isEmpty()) {
            try {
                File configFile = new File(configPath);
                if (configFile.exists()) {
                    logger.info("从系统属性指定的配置文件加载: {}", configFile.getAbsolutePath());
                    if (configPath.endsWith(".json")) {
                        appConfig = objectMapper.readValue(configFile, AppConfig.class);
                    } else if (configPath.endsWith(".properties")) {
                        loadFromProperties(new FileInputStream(configFile));
                    }
                    return true;
                }
            } catch (Exception e) {
                logger.warn("从系统属性指定的配置文件加载失败: {}", e.getMessage());
            }
        }
        return false;
    }
    
    /**
     * 尝试从classpath加载
     */
    private boolean tryLoadFromClasspath() {
        try {
            // 尝试JSON配置文件
            InputStream jsonStream = getClass().getClassLoader().getResourceAsStream(DEFAULT_CONFIG_FILE);
            if (jsonStream != null) {
                logger.info("从classpath加载JSON配置文件");
                appConfig = objectMapper.readValue(jsonStream, AppConfig.class);
                jsonStream.close();
                return true;
            }
            
            // 尝试Properties配置文件
            InputStream propertiesStream = getClass().getClassLoader().getResourceAsStream(DEFAULT_PROPERTIES_FILE);
            if (propertiesStream != null) {
                logger.info("从classpath加载Properties配置文件");
                loadFromProperties(propertiesStream);
                propertiesStream.close();
                return true;
            }
            
        } catch (Exception e) {
            logger.warn("从classpath加载配置文件失败: {}", e.getMessage());
        }
        return false;
    }
    
    /**
     * 从Properties文件加载配置
     */
    private void loadFromProperties(InputStream inputStream) throws IOException {
        Properties props = new Properties();
        props.load(inputStream);
        
        appConfig = new AppConfig();
        
        // 路径配置
        AppConfig.PathConfig pathConfig = new AppConfig.PathConfig();
        pathConfig.setWorkDir(props.getProperty("paths.workDir", pathConfig.getWorkDir()));
        pathConfig.setImageTarPath(props.getProperty("paths.imageTarPath"));
        appConfig.setPaths(pathConfig);
        
        // 导出配置
        AppConfig.ExportConfig exportConfig = new AppConfig.ExportConfig();
        exportConfig.setRequireWebAppStructure(Boolean.parseBoolean(
                props.getProperty("export.requireWebAppStructure", "true")));
        exportConfig.setAlternativeWarSourceDir(props.getProperty("export.alternativeWarSourceDir"));
        exportConfig.setEnableCompression(Boolean.parseBoolean(
                props.getProperty("export.enableCompression", "true")));
        exportConfig.setEnableEncryption(Boolean.parseBoolean(
                props.getProperty("export.enableEncryption", "false")));
        exportConfig.setFilenamePattern(props.getProperty("export.filenamePattern", 
                exportConfig.getFilenamePattern()));
        appConfig.setExport(exportConfig);
        
        // 镜像仓库配置
        AppConfig.RegistryConfig registryConfig = new AppConfig.RegistryConfig();
        registryConfig.setUrl(props.getProperty("registry.url"));
        registryConfig.setUsername(props.getProperty("registry.username"));
        registryConfig.setPassword(props.getProperty("registry.password"));
        registryConfig.setAllowInsecure(Boolean.parseBoolean(
                props.getProperty("registry.allowInsecure", "true")));
        registryConfig.setTargetImage(props.getProperty("registry.targetImage"));
        appConfig.setRegistry(registryConfig);
        
        // 版本控制配置
        AppConfig.VersionConfig versionConfig = new AppConfig.VersionConfig();
        versionConfig.setEnabled(Boolean.parseBoolean(
                props.getProperty("version.enabled", "true")));
        versionConfig.setMaxVersions(Integer.parseInt(
                props.getProperty("version.maxVersions", "10")));
        versionConfig.setAutoCleanup(Boolean.parseBoolean(
                props.getProperty("version.autoCleanup", "true")));
        versionConfig.setCleanupIntervalDays(Integer.parseInt(
                props.getProperty("version.cleanupIntervalDays", "7")));
        appConfig.setVersion(versionConfig);
        
        // WAR包配置
        AppConfig.WarConfig warConfig = new AppConfig.WarConfig();
        warConfig.setPathPrefixToRemove(props.getProperty("war.pathPrefixToRemove", 
                warConfig.getPathPrefixToRemove()));
        warConfig.setRestoredWarPath(props.getProperty("war.restoredWarPath"));
        warConfig.setDedupedWarPath(props.getProperty("war.dedupedWarPath"));
        warConfig.setManifestPath(props.getProperty("war.manifestPath"));
        warConfig.setLocalTarImagePath(props.getProperty("war.localTarImagePath"));
        appConfig.setWar(warConfig);
    }
    
    /**
     * 应用环境变量覆盖
     */
    private void applyEnvironmentVariables() {
        // 路径配置的环境变量覆盖
        String workDir = System.getenv("DOCKER_DIFF_WORK_DIR");
        if (workDir != null) {
            if (appConfig.getPaths() == null) {
                appConfig.setPaths(new AppConfig.PathConfig());
            }
            appConfig.getPaths().setWorkDir(workDir);
            logger.info("通过环境变量DOCKER_DIFF_WORK_DIR覆盖工作目录: {}", workDir);
        }
        
        String imageTarPath = System.getenv("DOCKER_DIFF_IMAGE_TAR_PATH");
        if (imageTarPath != null) {
            if (appConfig.getPaths() == null) {
                appConfig.setPaths(new AppConfig.PathConfig());
            }
            appConfig.getPaths().setImageTarPath(imageTarPath);
            logger.info("通过环境变量DOCKER_DIFF_IMAGE_TAR_PATH覆盖镜像文件路径: {}", imageTarPath);
        }
        
        // 可以继续添加更多环境变量覆盖...
    }
    
    /**
     * 初始化默认配置
     */
    private void initializeDefaultConfig() {
        appConfig = new AppConfig();
        
        // 初始化默认路径配置
        AppConfig.PathConfig pathConfig = new AppConfig.PathConfig();
        appConfig.setPaths(pathConfig);
        
        // 初始化默认导出配置
        AppConfig.ExportConfig exportConfig = new AppConfig.ExportConfig();
        appConfig.setExport(exportConfig);
        
        // 初始化默认版本控制配置
        AppConfig.VersionConfig versionConfig = new AppConfig.VersionConfig();
        appConfig.setVersion(versionConfig);
        
        // 初始化默认WAR配置
        AppConfig.WarConfig warConfig = new AppConfig.WarConfig();
        appConfig.setWar(warConfig);
        
        // 初始化默认镜像仓库配置
        AppConfig.RegistryConfig registryConfig = new AppConfig.RegistryConfig();
        appConfig.setRegistry(registryConfig);
    }
    
    /**
     * 获取JAR包所在目录
     */
    private String getJarDirectory() {
        try {
            String jarPath = ConfigManager.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI().getPath();
            File jarFile = new File(jarPath);
            return jarFile.getParent();
        } catch (Exception e) {
            logger.warn("无法获取JAR包目录，使用当前工作目录: {}", e.getMessage());
            return System.getProperty("user.dir");
        }
    }
    
    /**
     * 保存配置到外部文件
     */
    public void saveConfigToFile(String filePath) throws IOException {
        File configFile = new File(filePath);
        if (filePath.endsWith(".json")) {
            objectMapper.writeValue(configFile, appConfig);
        } else {
            throw new IllegalArgumentException("目前只支持保存为JSON格式");
        }
        logger.info("配置已保存到文件: {}", filePath);
    }
    
    /**
     * 重新加载配置
     */
    public void reloadConfig() {
        logger.info("重新加载配置...");
        loadConfig();
    }
    
    /**
     * 获取应用配置
     */
    public AppConfig getAppConfig() {
        return appConfig;
    }
    
    /**
     * 获取路径配置
     */
    public AppConfig.PathConfig getPathConfig() {
        if (appConfig.getPaths() == null) {
            appConfig.setPaths(new AppConfig.PathConfig());
        }
        return appConfig.getPaths();
    }
    
    /**
     * 获取导出配置
     */
    public AppConfig.ExportConfig getExportConfig() {
        if (appConfig.getExport() == null) {
            appConfig.setExport(new AppConfig.ExportConfig());
        }
        return appConfig.getExport();
    }
    
    /**
     * 获取版本控制配置
     */
    public AppConfig.VersionConfig getVersionConfig() {
        if (appConfig.getVersion() == null) {
            appConfig.setVersion(new AppConfig.VersionConfig());
        }
        return appConfig.getVersion();
    }
    
    /**
     * 获取WAR配置
     */
    public AppConfig.WarConfig getWarConfig() {
        if (appConfig.getWar() == null) {
            appConfig.setWar(new AppConfig.WarConfig());
        }
        return appConfig.getWar();
    }
    
    /**
     * 获取镜像仓库配置
     */
    public AppConfig.RegistryConfig getRegistryConfig() {
        if (appConfig.getRegistry() == null) {
            appConfig.setRegistry(new AppConfig.RegistryConfig());
        }
        return appConfig.getRegistry();
    }
    
    /**
     * 验证配置是否有效
     */
    public boolean validateConfig() {
        try {
            AppConfig.PathConfig pathConfig = getPathConfig();
            
            // 验证必要的路径配置
            if (pathConfig.getImageTarPath() == null || pathConfig.getImageTarPath().trim().isEmpty()) {
                logger.error("镜像文件路径未配置");
                return false;
            }
            
            if (pathConfig.getWorkDir() == null || pathConfig.getWorkDir().trim().isEmpty()) {
                logger.error("工作目录未配置");
                return false;
            }
            
            // 验证工作目录是否可以创建
            File workDir = new File(pathConfig.getWorkDir());
            if (!workDir.exists()) {
                try {
                    workDir.mkdirs();
                } catch (Exception e) {
                    logger.error("无法创建工作目录: {}", pathConfig.getWorkDir());
                    return false;
                }
            }
            
            logger.info("配置验证通过");
            return true;
            
        } catch (Exception e) {
            logger.error("配置验证失败: {}", e.getMessage());
            return false;
        }
    }
}
