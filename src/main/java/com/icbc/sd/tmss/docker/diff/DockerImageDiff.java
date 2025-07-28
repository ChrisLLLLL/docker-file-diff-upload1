package com.icbc.sd.tmss.docker.diff;

import com.icbc.sd.tmss.docker.diff.export.DockerLayerExporter;
import com.icbc.sd.tmss.docker.diff.manager.LayerRecordManager;
import com.icbc.sd.tmss.docker.diff.model.DockerImage;
import com.icbc.sd.tmss.docker.diff.parse.DockerImageParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.List;

public class DockerImageDiff {
    
    private static final Logger logger = LoggerFactory.getLogger(DockerImageDiff.class);
    private DockerImageParser parser = new DockerImageParser();
    
    public static void main(String[] args) {
        try {
            
            System.out.println("===== 司库系统增量发版工具=====");
            
            String WORK_DIR = "/Users/shiqimeng/Downloads/docker-file-diff-record";
            
            String imageTarPath = "/Users/shiqimeng/Downloads/2025.5.30.tar.gz";
            
            // 创建工作目录
            File workDir = new File(WORK_DIR, "temp");
            if (!workDir.exists()) {
                workDir.mkdirs();
            }
            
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
            DockerLayerExporter exporter = new DockerLayerExporter(exportDir);
            exporter.export(dockerImages);
            
        } catch (Exception e) {
            logger.error("处理Docker镜像时发生错误", e);
            System.err.println("错误: " + e.getMessage());
            e.printStackTrace();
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
