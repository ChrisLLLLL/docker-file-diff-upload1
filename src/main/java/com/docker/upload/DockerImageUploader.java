package com.docker.upload;

import com.docker.upload.model.DockerImage;
import com.docker.upload.util.DockerImageParser;
import com.docker.upload.util.DockerLayerExporter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

/**
 * Docker镜像上传程序的主类
 */
public class DockerImageUploader {
    private static final Logger logger = LoggerFactory.getLogger(DockerImageUploader.class);

    public static void main(String[] args) {
        try {
            System.out.println("===== Docker镜像分层导出工具 - 增强版 =====");

            // 从命令行读取参数
//            Scanner scanner = new Scanner(System.in);

            // System.out.print("请输入Docker镜像tar文件路径: ");
//            String imageTarPath = scanner.nextLine().trim();
            String WORK_DIR = "/Users/shiqimeng/Downloads/docker-file-diff-record";

//            String imageTarPath = "/Users/shiqimeng/Downloads/2025.2.28.tar.gz";
            String imageTarPath = "/Users/shiqimeng/Downloads/2025.3.6.tar.gz";

            // 创建工作目录
            File workDir = new File(WORK_DIR, "temp");
            if (!workDir.exists()) {
                workDir.mkdirs();
            }

            // 本地记录文件
            File localRecordFile = new File(WORK_DIR, "local_layers.json");

            // 解析Docker镜像
            File imageTarFile = new File(imageTarPath);
            if (!imageTarFile.exists() || !imageTarFile.isFile()) {
                throw new RuntimeException("Docker镜像文件不存在: " + imageTarPath);
            }

            System.out.println("正在解析Docker镜像...");
            List<DockerImage> dockerImages = DockerImageParser.parseMultiImageTar(imageTarFile, workDir);
            
            if (dockerImages.isEmpty()) {
                throw new RuntimeException("未找到有效的Docker镜像");
            }
            
            System.out.println("找到 " + dockerImages.size() + " 个镜像:");
            for (DockerImage image : dockerImages) {
                System.out.println("- " + image.getName() + ":" + image.getTag() + " (ID: " + image.getId() + ", 层数: " + image.getLayers().size() + ")");
            }

            // 配置导出目录
            File exportDir = new File(workDir.getParent());
            if (!exportDir.exists()) {
                exportDir.mkdirs();
            }

            // 导出层
            System.out.println("正在准备导出镜像层...");
            DockerLayerExporter exporter = new DockerLayerExporter(exportDir, localRecordFile);

            File exportedDir;
            if (dockerImages.size() == 1) {
                // 单镜像模式
                DockerImage dockerImage = dockerImages.get(0);
                exportedDir = exporter.exportLayers(dockerImage);
                
                System.out.println("\n导出完成！");
                System.out.println("导出目录: " + exportedDir.getAbsolutePath());
                System.out.println("\n使用说明:");
                System.out.println("1. 将导出的目录上传到服务器");
                System.out.println("2. 在服务器上运行合并脚本:");
                System.out.println("   cd " + exportedDir.getName());
                System.out.println("   ./merge-image.sh [层目录路径]");
                System.out.println("3. 合并完成后，可以使用以下命令加载镜像:");
                System.out.println("   docker load -i " + dockerImage.getName().replace('/', '_') + "-" + dockerImage.getTag() + ".tar");
            } else {
                // 多镜像模式
                exportedDir = exporter.exportMultipleImages(dockerImages);
                
                System.out.println("\n导出完成！");
                System.out.println("导出目录: " + exportedDir.getAbsolutePath());
                System.out.println("\n使用说明:");
                System.out.println("1. 将导出的目录上传到服务器");
                System.out.println("2. 在服务器上运行合并脚本:");
                System.out.println("   cd " + exportedDir.getName());
                System.out.println("   ./merge-all.sh");
                System.out.println("3. 或者单独合并某个镜像:");
                for (DockerImage image : dockerImages) {
                    String safeName = image.getName().replace('/', '_');
                    System.out.println("   cd " + exportedDir.getName() + "/" + safeName + "-" + image.getTag());
                    System.out.println("   ./merge-image.sh ../layers");
                }
            }

        } catch (Exception e) {
            logger.error("处理Docker镜像时发生错误", e);
            System.err.println("错误: " + e.getMessage());
            e.printStackTrace();
        }
    }
} 