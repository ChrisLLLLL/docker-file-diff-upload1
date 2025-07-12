package com.icbc.sd.tmss.docker.diff;

import com.icbc.sd.tmss.docker.diff.model.DockerImage;
import com.icbc.sd.tmss.docker.diff.util.DockerImageParser;
import com.icbc.sd.tmss.docker.diff.util.DockerLayerExporter;
import com.icbc.sd.tmss.docker.diff.util.LayerRecordManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.List;

public class DockerImageDiff {
    
    private static final Logger logger = LoggerFactory.getLogger(DockerImageDiff.class);
    private DockerImageParser parser = new DockerImageParser();
    
    public static void main(String[] args) {
        try {
            System.out.println("===== Docker镜像分层导出工具 - 增强版 =====");
            
            String WORK_DIR = "/Users/shiqimeng/Downloads/docker-file-diff-record";

            String imageTarPath = "/Users/shiqimeng/Downloads/2025.5.30.tar.gz";
            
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

    /**
     * 主要的差异分析方法
     */
    public void analyzeDifference(String imagePath, String outputDir) {
        try {
            logger.info("开始分析Docker镜像: {}", imagePath);
            
            // 解析Docker镜像
            File imageTarFile = new File(imagePath);
            if (!imageTarFile.exists() || !imageTarFile.isFile()) {
                throw new RuntimeException("Docker镜像文件不存在: " + imagePath);
            }
            
            // 创建输出目录
            File outputDirectory = new File(outputDir);
            if (!outputDirectory.exists()) {
                outputDirectory.mkdirs();
            }
            
            // 创建临时工作目录
            File tempWorkDir = new File(outputDirectory, "temp");
            if (!tempWorkDir.exists()) {
                tempWorkDir.mkdirs();
            }
            
            // 解析Docker镜像
            List<DockerImage> dockerImages = DockerImageParser.parseMultiImageTar(imageTarFile, tempWorkDir);
            
            if (dockerImages.isEmpty()) {
                throw new RuntimeException("未找到有效的Docker镜像");
            }
            
            // 使用第一个镜像进行分析
            DockerImage image = dockerImages.get(0);
            
            // 初始化层记录管理器
            File recordDir = new File(outputDirectory, "layer_records");
            LayerRecordManager recordManager = new LayerRecordManager(recordDir);
            
            // 创建新版本
            int newVersion = recordManager.createNewVersion(image);
            logger.info("创建新版本: {} (镜像: {})", newVersion, image.getId());
            
            // 创建工作目录
            File workDir = new File(outputDirectory, "work_v" + newVersion);
            
            // 在工作目录中创建软连接
            recordManager.createSymlinksInWorkDir(workDir, image);
            
            // 显示版本历史
            displayVersionHistory(recordManager);
            
            logger.info("Docker镜像分析完成，版本: {}，工作目录: {}", newVersion, workDir.getAbsolutePath());
            
        } catch (Exception e) {
            logger.error("分析Docker镜像时发生错误: {}", e.getMessage(), e);
        }
    }
    
    /**
     * 显示版本历史
     */
    private void displayVersionHistory(LayerRecordManager recordManager) {
        try {
            List<LayerRecordManager.VersionRecord> history = recordManager.getVersionHistory();
            logger.info("版本历史:");
            logger.info("----------------------------------------");
            for (LayerRecordManager.VersionRecord record : history) {
                logger.info("版本 {}: 镜像 {} ({}), 创建时间: {}, 层数: {}", 
                    record.getVersion(), 
                    record.getImageId(), 
                    record.getImageTag(),
                    new java.util.Date(record.getCreatedTime()),
                    record.getLayerRecords().size());
            }
            logger.info("----------------------------------------");
            logger.info("当前版本: {}", recordManager.getCurrentVersion());
        } catch (Exception e) {
            logger.warn("显示版本历史失败: {}", e.getMessage());
        }
    }
    
    /**
     * 回滚到指定版本
     */
    public void rollbackToVersion(String outputDir, int targetVersion) {
        try {
            File recordDir = new File(outputDir, "layer_records");
            LayerRecordManager recordManager = new LayerRecordManager(recordDir);
            
            if (recordManager.rollbackToVersion(targetVersion)) {
                logger.info("成功回滚到版本: {}", targetVersion);
                
                // 显示回滚后的版本历史
                displayVersionHistory(recordManager);
            } else {
                logger.error("回滚到版本 {} 失败", targetVersion);
            }
        } catch (Exception e) {
            logger.error("回滚操作失败: {}", e.getMessage(), e);
        }
    }
    
    /**
     * 清理未使用的层文件
     */
    public void cleanupUnusedLayers(String outputDir) {
        try {
            File recordDir = new File(outputDir, "layer_records");
            LayerRecordManager recordManager = new LayerRecordManager(recordDir);
            
            recordManager.cleanupUnusedLayers();
            logger.info("清理未使用的层文件完成");
        } catch (Exception e) {
            logger.error("清理未使用的层文件失败: {}", e.getMessage(), e);
        }
    }
}
