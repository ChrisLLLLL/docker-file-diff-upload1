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
 * 完全按照 application.json 的结构进行配置管理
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
        
        // 差异化配置
        AppConfig.DiffConfig diffConfig = new AppConfig.DiffConfig();
        AppConfig.PathConfig diffPathConfig = new AppConfig.PathConfig();
        diffPathConfig.setWorkDir(props.getProperty("diff.paths.workDir", diffPathConfig.getWorkDir()));
        diffConfig.setPaths(diffPathConfig);
        appConfig.setDiff(diffConfig);
        
        // 合并配置
        AppConfig.MergeConfig mergeConfig = new AppConfig.MergeConfig();
        AppConfig.PathConfig mergePathConfig = new AppConfig.PathConfig();
        mergePathConfig.setWorkDir(props.getProperty("merge.paths.workDir", mergePathConfig.getWorkDir()));
        mergeConfig.setPaths(mergePathConfig);
        appConfig.setMerge(mergeConfig);
        
        // 通用配置
        AppConfig.CommonConfig commonConfig = new AppConfig.CommonConfig();
        commonConfig.setWebAppPath(props.getProperty("common.webAppPath", commonConfig.getWebAppPath()));
        appConfig.setCommon(commonConfig);
    }
    
    /**
     * 应用环境变量覆盖
     */
    private void applyEnvironmentVariables() {
        // 差异化工作目录环境变量覆盖
        String diffWorkDir = System.getenv("DOCKER_DIFF_WORK_DIR");
        if (diffWorkDir != null) {
            if (appConfig.getDiff() == null) {
                appConfig.setDiff(new AppConfig.DiffConfig());
            }
            if (appConfig.getDiff().getPaths() == null) {
                appConfig.getDiff().setPaths(new AppConfig.PathConfig());
            }
            appConfig.getDiff().getPaths().setWorkDir(diffWorkDir);
            logger.info("通过环境变量DOCKER_DIFF_WORK_DIR覆盖差异化工作目录: {}", diffWorkDir);
        }
        
        // 合并工作目录环境变量覆盖
        String mergeWorkDir = System.getenv("DOCKER_MERGE_WORK_DIR");
        if (mergeWorkDir != null) {
            if (appConfig.getMerge() == null) {
                appConfig.setMerge(new AppConfig.MergeConfig());
            }
            if (appConfig.getMerge().getPaths() == null) {
                appConfig.getMerge().setPaths(new AppConfig.PathConfig());
            }
            appConfig.getMerge().getPaths().setWorkDir(mergeWorkDir);
            logger.info("通过环境变量DOCKER_MERGE_WORK_DIR覆盖合并工作目录: {}", mergeWorkDir);
        }
        
        // 通用Web应用路径环境变量覆盖
        String webAppPath = System.getenv("DOCKER_WEBAPP_PATH");
        if (webAppPath != null) {
            if (appConfig.getCommon() == null) {
                appConfig.setCommon(new AppConfig.CommonConfig());
            }
            appConfig.getCommon().setWebAppPath(webAppPath);
            logger.info("通过环境变量DOCKER_WEBAPP_PATH覆盖Web应用路径: {}", webAppPath);
        }
    }
    
    /**
     * 初始化默认配置
     */
    private void initializeDefaultConfig() {
        appConfig = new AppConfig();
        
        // 初始化默认差异化配置
        AppConfig.DiffConfig diffConfig = new AppConfig.DiffConfig();
        diffConfig.setPaths(new AppConfig.PathConfig());
        appConfig.setDiff(diffConfig);
        
        // 初始化默认合并配置
        AppConfig.MergeConfig mergeConfig = new AppConfig.MergeConfig();
        mergeConfig.setPaths(new AppConfig.PathConfig());
        appConfig.setMerge(mergeConfig);
        
        // 初始化默认通用配置
        AppConfig.CommonConfig commonConfig = new AppConfig.CommonConfig();
        appConfig.setCommon(commonConfig);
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
     * 获取差异化配置
     */
    public AppConfig.DiffConfig getDiffConfig() {
        if (appConfig.getDiff() == null) {
            appConfig.setDiff(new AppConfig.DiffConfig());
        }
        return appConfig.getDiff();
    }
    
    /**
     * 获取合并配置
     */
    public AppConfig.MergeConfig getMergeConfig() {
        if (appConfig.getMerge() == null) {
            appConfig.setMerge(new AppConfig.MergeConfig());
        }
        return appConfig.getMerge();
    }
    
    /**
     * 获取通用配置
     */
    public AppConfig.CommonConfig getCommonConfig() {
        if (appConfig.getCommon() == null) {
            appConfig.setCommon(new AppConfig.CommonConfig());
        }
        return appConfig.getCommon();
    }
    
    /**
     * 获取差异化路径配置
     */
    public AppConfig.PathConfig getDiffPathConfig() {
        AppConfig.DiffConfig diffConfig = getDiffConfig();
        if (diffConfig.getPaths() == null) {
            diffConfig.setPaths(new AppConfig.PathConfig());
        }
        return diffConfig.getPaths();
    }
    
    /**
     * 获取合并路径配置
     */
    public AppConfig.PathConfig getMergePathConfig() {
        AppConfig.MergeConfig mergeConfig = getMergeConfig();
        if (mergeConfig.getPaths() == null) {
            mergeConfig.setPaths(new AppConfig.PathConfig());
        }
        return mergeConfig.getPaths();
    }
    
    /**
     * 验证配置是否有效
     */
    public boolean validateConfig() {
        try {
            // 验证差异化配置
            AppConfig.PathConfig diffPathConfig = getDiffPathConfig();
            if (diffPathConfig.getWorkDir() == null || diffPathConfig.getWorkDir().trim().isEmpty()) {
                logger.error("差异化工作目录未配置");
                return false;
            }
            
            // 验证差异化工作目录是否可以创建
            File diffWorkDir = new File(diffPathConfig.getWorkDir());
            if (!diffWorkDir.exists()) {
                try {
                    diffWorkDir.mkdirs();
                } catch (Exception e) {
                    logger.error("无法创建差异化工作目录: {}", diffPathConfig.getWorkDir());
                    return false;
                }
            }
            
            // 验证合并配置
            AppConfig.PathConfig mergePathConfig = getMergePathConfig();
            if (mergePathConfig.getWorkDir() == null || mergePathConfig.getWorkDir().trim().isEmpty()) {
                logger.error("合并工作目录未配置");
                return false;
            }
            
            // 验证合并工作目录是否可以创建
            File mergeWorkDir = new File(mergePathConfig.getWorkDir());
            if (!mergeWorkDir.exists()) {
                try {
                    mergeWorkDir.mkdirs();
                } catch (Exception e) {
                    logger.error("无法创建合并工作目录: {}", mergePathConfig.getWorkDir());
                    return false;
                }
            }
            
            // 验证通用配置
            AppConfig.CommonConfig commonConfig = getCommonConfig();
            if (commonConfig.getWebAppPath() == null || commonConfig.getWebAppPath().trim().isEmpty()) {
                logger.error("Web应用路径未配置");
                return false;
            }
            
            logger.info("配置验证通过");
            return true;
            
        } catch (Exception e) {
            logger.error("配置验证失败: {}", e.getMessage());
            return false;
        }
    }
}