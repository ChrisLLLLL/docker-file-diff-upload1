package com.icbc.sd.tmss.docker.diff.util;

import com.icbc.sd.tmss.docker.diff.manager.LayerRecordManager;
import com.icbc.sd.tmss.docker.diff.model.DockerImage;
import com.icbc.sd.tmss.docker.diff.model.DockerLayer;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * LayerRecordManager测试类
 */
public class LayerRecordManagerTest {
    
    /**
     * 测试版本管理功能
     */
    public void testVersionManagement() throws IOException {
        // 创建临时目录
        File tempDir = Files.createTempDirectory("test_layer_record").toFile();
        tempDir.deleteOnExit();
        
        System.out.println("测试目录: " + tempDir.getAbsolutePath());
        
        // 创建层记录管理器
        LayerRecordManager recordManager = new LayerRecordManager(tempDir);
        
        // 创建测试Docker镜像
        DockerImage testImage = createTestImage();
        
        // 创建第一个版本
        int version1 = recordManager.createNewVersion(testImage);
        System.out.println("创建版本: " + version1);
        
        // 创建工作目录并生成软连接
        File workDir1 = new File(tempDir, "work_v" + version1);
        recordManager.createSymlinksInWorkDir(workDir1, testImage);
        
        // 显示版本历史
        System.out.println("\n版本历史:");
        List<LayerRecordManager.VersionRecord> history = recordManager.getVersionHistory();
        for (LayerRecordManager.VersionRecord record : history) {
            System.out.println("版本 " + record.getVersion() + 
                             ": 镜像 " + record.getImageId() + 
                             ", 层数: " + record.getLayerRecords().size());
        }
        
        // 创建第二个版本
        DockerImage testImage2 = createTestImage2();
        int version2 = recordManager.createNewVersion(testImage2);
        System.out.println("\n创建版本: " + version2);
        
        // 创建工作目录并生成软连接
        File workDir2 = new File(tempDir, "work_v" + version2);
        recordManager.createSymlinksInWorkDir(workDir2, testImage2);
        
        // 显示更新后的版本历史
        System.out.println("\n更新后的版本历史:");
        history = recordManager.getVersionHistory();
        for (LayerRecordManager.VersionRecord record : history) {
            System.out.println("版本 " + record.getVersion() + 
                             ": 镜像 " + record.getImageId() + 
                             ", 层数: " + record.getLayerRecords().size());
        }
        
        // 测试回滚
        System.out.println("\n测试回滚到版本1...");
        boolean rollbackSuccess = recordManager.rollbackToVersion(1);
        System.out.println("回滚结果: " + rollbackSuccess);
        System.out.println("当前版本: " + recordManager.getCurrentVersion());
        
        // 清理测试
        cleanupDirectory(tempDir);
        System.out.println("\n测试完成！");
    }
    
    /**
     * 创建测试Docker镜像
     */
    private DockerImage createTestImage() throws IOException {
        DockerImage image = new DockerImage();
        image.setId("test-image-1");
        image.setName("test/app");
        image.setTag("v1.0");
        
        List<DockerLayer> layers = new ArrayList<>();
        
        // 创建测试层
        DockerLayer layer1 = new DockerLayer();
        layer1.setId("layer-1");
        layer1.setSize(1024);
        layer1.setFingerprint("sha256:abc123");
        layers.add(layer1);
        
        DockerLayer layer2 = new DockerLayer();
        layer2.setId("layer-2");
        layer2.setSize(2048);
        layer2.setFingerprint("sha256:def456");
        layers.add(layer2);
        
        image.setLayers(layers);
        return image;
    }
    
    /**
     * 创建第二个测试Docker镜像
     */
    private DockerImage createTestImage2() throws IOException {
        DockerImage image = new DockerImage();
        image.setId("test-image-2");
        image.setName("test/app");
        image.setTag("v2.0");
        
        List<DockerLayer> layers = new ArrayList<>();
        
        // 创建测试层（包含一些重复的层）
        DockerLayer layer1 = new DockerLayer();
        layer1.setId("layer-1");
        layer1.setSize(1024);
        layer1.setFingerprint("sha256:abc123"); // 重复的层
        layers.add(layer1);
        
        DockerLayer layer2 = new DockerLayer();
        layer2.setId("layer-3");
        layer2.setSize(3072);
        layer2.setFingerprint("sha256:ghi789"); // 新的层
        layers.add(layer2);
        
        DockerLayer layer3 = new DockerLayer();
        layer3.setId("layer-4");
        layer3.setSize(4096);
        layer3.setFingerprint("sha256:jkl012"); // 新的层
        layers.add(layer3);
        
        image.setLayers(layers);
        return image;
    }
    
    /**
     * 清理测试目录
     */
    private void cleanupDirectory(File dir) {
        if (dir.exists()) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isDirectory()) {
                        cleanupDirectory(file);
                    } else {
                        file.delete();
                    }
                }
            }
            dir.delete();
        }
    }
    
    /**
     * 主方法，用于直接运行测试
     */
    public static void main(String[] args) {
        try {
            LayerRecordManagerTest test = new LayerRecordManagerTest();
            test.testVersionManagement();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
} 