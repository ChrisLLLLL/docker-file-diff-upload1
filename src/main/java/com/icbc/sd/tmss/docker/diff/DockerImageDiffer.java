package com.icbc.sd.tmss.docker.diff;

import com.icbc.sd.tmss.docker.diff.config.AppConfig;
import com.icbc.sd.tmss.docker.diff.config.ConfigManager;
import com.icbc.sd.tmss.docker.diff.export.DockerLayerExporter;
import com.icbc.sd.tmss.docker.diff.model.DockerImage;
import com.icbc.sd.tmss.docker.diff.parse.DockerImageParser;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.util.List;

public class DockerImageDiffer {

    private static final Logger logger = LoggerFactory.getLogger(DockerImageDiffer.class);

    public static void main(String[] args) {
        File tempDir = null;

        try {
            System.out.println("===== 司库系统增量发版工具=====");

            // 获取配置管理器
            ConfigManager configManager = ConfigManager.getInstance();

            // 验证配置
            if (!configManager.validateConfig()) {
                System.err.println("配置验证失败，请检查配置文件");
                System.exit(1);
            }

            if (args.length == 0) {
                System.err.println("未传入处理镜像路径参数");
                System.exit(1);
            }

            // 从配置获取路径
            AppConfig.DiffConfig config = configManager.getDiffConfig();
            String WORK_DIR = config.getWorkDir();

            String imageTarPath = args[0];

            // 创建工作目录
            File workDir = new File(WORK_DIR);
            if (!workDir.exists()) {
                workDir.mkdirs();
            }

            tempDir = new File(workDir, "temp");
            if (!tempDir.exists()) {
                tempDir.mkdirs();
            }

            // 解析Docker镜像
            File imageTarFile = new File(imageTarPath);
            if (!imageTarFile.exists() || !imageTarFile.isFile()) {
                throw new RuntimeException("Docker镜像文件不存在: " + imageTarPath);
            }

            System.out.println("正在解析Docker镜像: " + imageTarPath);
            List<DockerImage> dockerImages = DockerImageParser.parseMultiImageTar(imageTarFile, tempDir);

            if (dockerImages.isEmpty()) {
                throw new RuntimeException("未找到有效的Docker镜像");
            }

            System.out.println("找到 " + dockerImages.size() + " 个镜像:");
            for (DockerImage image : dockerImages) {
                System.out.println("- " + image.getName() + ":" + image.getTag() + " (ID: " + image.getId() + ", 层数: " + image.getLayers().size() + ")");
            }

            // 导出层
            System.out.println("正在准备导出镜像层到文件系统");

            DockerLayerExporter exporter = new DockerLayerExporter(workDir, true, null);

            exporter.export(dockerImages);


        } catch (Exception e) {
            logger.error("处理Docker镜像时发生错误", e);
            System.err.println("错误: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (tempDir != null) {
                try {
                    FileUtils.deleteDirectory(tempDir);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }

        }
    }

}
