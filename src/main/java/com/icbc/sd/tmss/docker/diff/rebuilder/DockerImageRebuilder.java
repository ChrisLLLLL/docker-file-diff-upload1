package com.icbc.sd.tmss.docker.diff.rebuilder;

import com.google.cloud.tools.jib.api.Containerizer;
import com.google.cloud.tools.jib.api.Jib;
import com.google.cloud.tools.jib.api.JibContainerBuilder;
import com.google.cloud.tools.jib.api.TarImage;
import com.google.cloud.tools.jib.api.buildplan.AbsoluteUnixPath;
import com.icbc.sd.tmss.docker.diff.config.AppConfig;
import com.icbc.sd.tmss.docker.diff.config.ConfigManager;
import com.icbc.sd.tmss.docker.diff.model.ManifestFile;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;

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
            JibContainerBuilder builder = Jib.from(TarImage.at(baseImagePath));

            // 设置tomcat的webapps目录路径
            AbsoluteUnixPath webappsPath = AbsoluteUnixPath.get(webAppPath);

            // 将war文件路径转换为Path对象
            Path warPath = warFile.toPath();

            // 添加war文件层到镜像中
            builder.addLayer(Collections.singletonList(warPath), webappsPath);

            String imageName = manifestFile.getImageName();
            String imagesTag = manifestFile.getImageTag();
            String targetName = (imageName + "_" + imagesTag).replace('/', '_').replace('.', '_');

            // 创建容器化器，输出到tar文件
            Path outputPath = Paths.get(targetDir.getAbsolutePath(), targetName + ".tar.gz");

            TarImage image = TarImage.at(outputPath);
            image.named(manifestFile.getImageName() + ":" + manifestFile.getImageTag());

            Containerizer containerizer = Containerizer.to(image);

            // 执行容器化构建
            builder.containerize(containerizer);

        } catch (Exception e) {
            throw new RuntimeException("构建Docker镜像失败: " + e.getMessage(), e);
        }

    }


}
