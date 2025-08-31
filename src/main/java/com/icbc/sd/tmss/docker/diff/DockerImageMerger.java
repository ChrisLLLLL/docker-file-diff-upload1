package com.icbc.sd.tmss.docker.diff;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.icbc.sd.tmss.docker.diff.config.AppConfig;
import com.icbc.sd.tmss.docker.diff.config.ConfigManager;
import com.icbc.sd.tmss.docker.diff.model.ManifestFile;
import com.icbc.sd.tmss.docker.diff.rebuilder.DockerImageRebuilder;
import com.icbc.sd.tmss.docker.diff.rebuilder.VersionProcessor;
import com.icbc.sd.tmss.docker.diff.rebuilder.WarFileRebuilder;

import java.io.File;

/**
 * 镜像重构工具：完全保留原始WAR所有文件和结构，仅补充缺失JAR
 */
public class DockerImageMerger {
    
    
    /**
     * 主方法 - 支持从配置文件读取参数
     */
    public static void main(String[] args) {
        try {
            System.out.println("===== 司库系统镜像重构工具=====");
            
            // 获取配置管理器
            ConfigManager configManager = ConfigManager.getInstance();
            AppConfig appConfig = configManager.getAppConfig();
            
            AppConfig.MergeConfig config = appConfig.getMerge();
            
            String workDir = config.getWorkDir();
            String fromImage = config.getFromImage();
            
            String manifestPath = "/Users/shiqimeng/Downloads/docker-file-diff-record/export/73.134.32.176_luliang_cms.tshd.war-2025.4.11_20250831_134032/manifest.json";
            String warFile = "/Users/shiqimeng/Downloads/docker-file-diff-record/export/73.134.32.176_luliang_cms.tshd.war-2025.4.11_20250831_134032/73.134.32.176_luliang_cms.tshd.war.war";

//            String manifestPath = "/Users/shiqimeng/Downloads/docker-file-diff-record/export/73.134.32.176_wenlv_cms.fdrb.war-2025.5.30_20250831_133941/manifest.json";
//            String warFile = "/Users/shiqimeng/Downloads/docker-file-diff-record/export/73.134.32.176_wenlv_cms.fdrb.war-2025.5.30_20250831_133941/73.134.32.176_wenlv_cms.fdrb.war.war";
            
            // 解析清单
            ObjectMapper objectMapper = new ObjectMapper();
            ManifestFile manifest = objectMapper.readValue(new File(manifestPath), ManifestFile.class);
            
            VersionProcessor processor = new VersionProcessor(new File(workDir));
            processor.process(manifest);
            
            WarFileRebuilder warFileRebuilder = new WarFileRebuilder(manifest, new File(workDir));
            File targetWarFile = warFileRebuilder.restoreWarFile(new File(warFile));
            
            DockerImageRebuilder imageRebuilder = new DockerImageRebuilder(manifest, new File(workDir), fromImage);
            imageRebuilder.rebuildImage(targetWarFile);
            
            System.out.println("镜像重构完成！");
        } catch (Exception e) {
            System.err.println("操作失败: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}