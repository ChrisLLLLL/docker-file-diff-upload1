package com.icbc.sd.tmss.docker.diff.rebuilder;

import com.google.cloud.tools.jib.api.Containerizer;
import com.google.cloud.tools.jib.api.JavaContainerBuilder;
import com.google.cloud.tools.jib.api.JibContainerBuilder;
import com.google.cloud.tools.jib.api.TarImage;
import com.google.cloud.tools.jib.api.buildplan.AbsoluteUnixPath;
import com.google.cloud.tools.jib.api.buildplan.RelativeUnixPath;
import com.google.cloud.tools.jib.filesystem.DirectoryWalker;
import com.icbc.sd.tmss.docker.diff.config.AppConfig;
import com.icbc.sd.tmss.docker.diff.config.ConfigManager;
import com.icbc.sd.tmss.docker.diff.model.ManifestFile;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * Docker镜像重构器
 * 
 * <p>功能说明：</p>
 * <ul>
 *   <li>基于Google Jib工具重新构建Docker镜像</li>
 *   <li>支持从TAR格式的基础镜像进行构建</li>
 *   <li>按照标准的Java Web应用结构组织文件</li>
 *   <li>自动分类处理资源文件、类文件和依赖JAR包</li>
 *   <li>支持SNAPSHOT版本依赖的特殊处理</li>
 * </ul>
 * 
 * <p>构建过程：</p>
 * <ol>
 *   <li>加载基础镜像（从TAR文件）</li>
 *   <li>设置Web应用根目录路径</li>
 *   <li>分类添加资源文件到对应目录</li>
 *   <li>添加编译后的class文件</li>
 *   <li>添加依赖JAR包（区分普通依赖和SNAPSHOT依赖）</li>
 *   <li>生成新的Docker镜像TAR文件</li>
 * </ol>
 * 
 * @author ICBC
 * @version 1.0
 * @since 2024
 */
public class DockerImageRebuilder {
    
    /**
     * 日志记录器
     */
    private static final Logger logger = Logger.getLogger(DockerImageRebuilder.class.getName());
    
    /**
     * 清单文件对象，包含镜像构建所需的元数据
     */
    private ManifestFile manifestFile;
    
    /**
     * 工作根目录
     */
    private File workDir;
    
    /**
     * 临时目录
     */
    private File tempDir;
    
    /**
     * 第二临时目录
     */
    private File temp1Dir;
    
    /**
     * 目标输出目录
     */
    private File targetDir;
    
    /**
     * 基础镜像路径（TAR格式）
     */
    private String fromImage;
    
    /**
     * 构造函数
     * 
     * @param manifestFile 清单文件对象，包含镜像构建元数据
     * @param workDir 工作根目录
     * @param fromImage 基础镜像TAR文件路径
     */
    public DockerImageRebuilder(ManifestFile manifestFile, File workDir, String fromImage) {
        this.manifestFile = manifestFile;
        this.workDir = workDir;
        this.targetDir = new File(workDir, "target");
        this.tempDir = new File(workDir, "temp");
        this.temp1Dir = new File(workDir, "temp1");
        this.fromImage = fromImage;
        
        logger.info("Docker镜像重构器初始化完成 - 基础镜像: " + fromImage + ", 工作目录: " + workDir.getAbsolutePath());
    }
    
    /**
     * 重新构建Docker镜像
     * 
     * <p>该方法使用Google Jib工具将重构后的WAR文件打包成新的Docker镜像。</p>
     * <p>构建过程包括：</p>
     * <ul>
     *   <li>从TAR文件加载基础镜像</li>
     *   <li>设置Web应用部署路径</li>
     *   <li>分类添加资源文件、class文件和依赖JAR</li>
     *   <li>生成最终的镜像TAR文件</li>
     * </ul>
     * 
     * @param warFile 重构后的WAR文件目录
     * @throws RuntimeException 当镜像构建失败时抛出
     */
    public void rebuildImage(File warFile) {
        logger.info("开始重新构建Docker镜像，WAR文件路径: " + warFile.getAbsolutePath());
        
        // 获取配置信息
        ConfigManager configManager = ConfigManager.getInstance();
        AppConfig.CommonConfig commonConfig = configManager.getCommonConfig();
        String webAppPath = commonConfig.getWebAppPath();
        logger.info("获取Web应用部署路径: " + webAppPath);
        
        try {
            // 从本地TAR文件构建基础镜像
            Path baseImagePath = Paths.get(fromImage);
            logger.info("加载基础镜像: " + baseImagePath.toAbsolutePath());
            
            // 设置Tomcat的webapps目录路径
            AbsoluteUnixPath webappsPath = AbsoluteUnixPath.get(webAppPath);
            logger.info("设置Web应用根路径: " + webappsPath);
            
            // 将WAR文件路径转换为Path对象
            Path explodedWar = warFile.toPath();
            logger.info("准备处理解压后的WAR目录: " + explodedWar.toAbsolutePath());
            
            // 创建Java容器构建器，基于TAR基础镜像
            JavaContainerBuilder javaContainerBuilder = JavaContainerBuilder.from(TarImage.at(baseImagePath))
                    .setAppRoot(webappsPath);
            logger.info("Java容器构建器创建完成");
            
            // 定义关键路径
            Path webInfLib = explodedWar.resolve("WEB-INF/lib");
            Path webInfClasses = explodedWar.resolve("WEB-INF/classes");
            logger.info("WEB-INF/lib路径: " + webInfLib.toAbsolutePath());
            logger.info("WEB-INF/classes路径: " + webInfClasses.toAbsolutePath());
            
            // 定义文件分类谓词
            Predicate<Path> isDependency = path -> path.startsWith(webInfLib);
            Predicate<Path> isClassFile = path -> path.startsWith(webInfClasses) && path.getFileName().toString().endsWith(".class");
            Predicate<Path> isResource = isDependency.or(isClassFile).negate();
            Predicate<Path> isSnapshot = path -> path.getFileName().toString().contains("SNAPSHOT");
            logger.info("文件分类谓词定义完成");
            
            // 设置目标路径映射
            javaContainerBuilder
                    .setResourcesDestination(RelativeUnixPath.get(""))
                    .setClassesDestination(RelativeUnixPath.get("WEB-INF/classes"))
                    .setDependenciesDestination(RelativeUnixPath.get("WEB-INF/lib"));
            logger.info("目标路径映射设置完成");
            
            // 添加资源文件
            if (Files.exists(explodedWar)) {
                logger.info("开始添加资源文件...");
                javaContainerBuilder.addResources(explodedWar, isResource);
                logger.info("资源文件添加完成");
            } else {
                logger.warning("WAR解压目录不存在: " + explodedWar.toAbsolutePath());
            }
            
            // 添加class文件
            if (Files.exists(webInfClasses)) {
                logger.info("开始添加class文件...");
                javaContainerBuilder.addClasses(webInfClasses, isClassFile);
                logger.info("class文件添加完成");
            } else {
                logger.info("WEB-INF/classes目录不存在，跳过class文件添加");
            }
            
            // 添加依赖JAR包
            if (Files.exists(webInfLib)) {
                logger.info("开始添加依赖JAR包...");
                
                // 添加普通依赖（排除SNAPSHOT版本）
                javaContainerBuilder.addDependencies(
                        new DirectoryWalker(webInfLib)
                                .filterRoot()
                                .filter(isSnapshot.negate())
                                .walk());
                logger.info("普通依赖JAR包添加完成");
                
                // 单独添加SNAPSHOT依赖
                javaContainerBuilder.addSnapshotDependencies(
                        new DirectoryWalker(webInfLib).filterRoot().filter(isSnapshot).walk());
                logger.info("SNAPSHOT依赖JAR包添加完成");
            } else {
                logger.info("WEB-INF/lib目录不存在，跳过依赖JAR包添加");
            }
            
            // 转换为容器构建器
            JibContainerBuilder containerBuilder = javaContainerBuilder.toContainerBuilder();
            logger.info("Java容器构建器转换为通用容器构建器完成");
            
            // 获取镜像信息并生成输出文件名
            String imageName = manifestFile.getImageName();
            String imagesTag = manifestFile.getImageTag();
            String targetName = (imageName + "_" + imagesTag).replace('/', '_').replace('.', '_');
            logger.info("镜像信息 - 名称: " + imageName + ", 标签: " + imagesTag + ", 输出文件名: " + targetName);
            
            // 确保目标目录存在
            if (!targetDir.exists()) {
                targetDir.mkdirs();
                logger.info("创建目标目录: " + targetDir.getAbsolutePath());
            }
            
            // 创建容器化器，输出到TAR文件
            Path outputPath = Paths.get(targetDir.getAbsolutePath(), targetName + ".tar.gz");
            logger.info("输出镜像路径: " + outputPath.toAbsolutePath());
            
            // 配置TAR镜像输出
            TarImage image = TarImage.at(outputPath);
            image.named(manifestFile.getImageName() + ":" + manifestFile.getImageTag());
            logger.info("TAR镜像配置完成，镜像全名: " + manifestFile.getImageName() + ":" + manifestFile.getImageTag());
            
            // 创建容器化器
            Containerizer containerizer = Containerizer.to(image);
            logger.info("容器化器创建完成，开始执行镜像构建...");
            
            // 执行容器化构建
            containerBuilder.containerize(containerizer);
            logger.info("Docker镜像构建成功，输出文件: " + outputPath.toAbsolutePath());
            
        } catch (Exception e) {
            logger.severe("构建Docker镜像失败: " + e.getMessage());
            throw new RuntimeException("构建Docker镜像失败: " + e.getMessage(), e);
        }
        
        logger.info("Docker镜像重构过程完成");
    }
    
    
}
