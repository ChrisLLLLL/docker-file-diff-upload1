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
import java.util.stream.Collectors;

public class DockerImageRebuilder {
    
    private ManifestFile manifestFile;
    
    private File workDir;
    private File tempDir;
    private File temp1Dir;
    private File targetDir;
    
    private String fromImage;
    
    public DockerImageRebuilder(ManifestFile manifestFile, File workDir, String fromImage) {
        this.manifestFile = manifestFile;
        this.workDir = workDir;
        this.targetDir = new File(workDir, "target");
        this.tempDir = new File(workDir, "temp");
        this.temp1Dir = new File(workDir, "temp1");
        
        this.fromImage = fromImage;
    }
    
    public void rebuildImage(File warFile) {
        ConfigManager configManager = ConfigManager.getInstance();
        AppConfig.CommonConfig commonConfig = configManager.getCommonConfig();
        String webAppPath = commonConfig.getWebAppPath();
        
        try {
            // 从本地tar文件构建基础镜像
            Path baseImagePath = Paths.get(fromImage);
            
            // 设置tomcat的webapps目录路径
            AbsoluteUnixPath webappsPath = AbsoluteUnixPath.get(webAppPath);
            
            // 将war文件路径转换为Path对象
            Path explodedWar = warFile.toPath();
            
            JavaContainerBuilder javaContainerBuilder = JavaContainerBuilder.from(TarImage.at(baseImagePath))
                    .setAppRoot(webappsPath);
            
            Path webInfLib = explodedWar.resolve("WEB-INF/lib");
            Path webInfClasses = explodedWar.resolve("WEB-INF/classes");
            
            Predicate<Path> isDependency = path -> path.startsWith(webInfLib);
            Predicate<Path> isClassFile = path -> path.startsWith(webInfClasses) && path.getFileName().toString().endsWith(".class");
            Predicate<Path> isResource = isDependency.or(isClassFile).negate();
            Predicate<Path> isSnapshot = path -> path.getFileName().toString().contains("SNAPSHOT");
//            Predicate<Path> isProjectDependency = path -> projectArtifactFilename.contains(path.getFileName().toString());
            
            javaContainerBuilder
                    .setResourcesDestination(RelativeUnixPath.get(""))
                    .setClassesDestination(RelativeUnixPath.get("WEB-INF/classes"))
                    .setDependenciesDestination(RelativeUnixPath.get("WEB-INF/lib"));
            
            if (Files.exists(explodedWar)) {
                javaContainerBuilder.addResources(explodedWar, isResource);
            }
            if (Files.exists(webInfClasses)) {
                javaContainerBuilder.addClasses(webInfClasses, isClassFile);
            }
            if (Files.exists(webInfLib)) {
                javaContainerBuilder.addDependencies(
                        new DirectoryWalker(webInfLib)
                                .filterRoot()
                                .filter(isSnapshot.negate())
//                                .filter(isProjectDependency.negate())
                                .walk());
                javaContainerBuilder.addSnapshotDependencies(
                        new DirectoryWalker(webInfLib).filterRoot().filter(isSnapshot).walk());
//                javaContainerBuilder.addProjectDependencies(
//                        new DirectoryWalker(webInfLib).filterRoot().filter(isProjectDependency).walk());
            }
            
            JibContainerBuilder containerBuilder = javaContainerBuilder.toContainerBuilder();
            
            
            String imageName = manifestFile.getImageName();
            String imagesTag = manifestFile.getImageTag();
            String targetName = (imageName + "_" + imagesTag).replace('/', '_').replace('.', '_');
            
            // 创建容器化器，输出到tar文件
            Path outputPath = Paths.get(targetDir.getAbsolutePath(), targetName + ".tar.gz");
            
            TarImage image = TarImage.at(outputPath);
            image.named(manifestFile.getImageName() + ":" + manifestFile.getImageTag());
            
            Containerizer containerizer = Containerizer.to(image);
            
            // 执行容器化构建
            containerBuilder.containerize(containerizer);
            
        } catch (Exception e) {
            throw new RuntimeException("构建Docker镜像失败: " + e.getMessage(), e);
        }
        
    }
    
    
}
