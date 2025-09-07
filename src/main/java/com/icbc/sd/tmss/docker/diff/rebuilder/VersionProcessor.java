package com.icbc.sd.tmss.docker.diff.rebuilder;

import com.icbc.sd.tmss.docker.diff.model.ManifestFile;
import org.apache.commons.io.FileUtils;

import java.io.File;
import java.io.IOException;
import java.util.logging.Logger;

/**
 * 版本处理器
 * 
 * <p>功能说明：</p>
 * <ul>
 *   <li>处理镜像版本信息</li>
 *   <li>将版本号写入版本文件</li>
 *   <li>管理版本目录</li>
 *   <li>支持版本跟踪和管理</li>
 * </ul>
 * 
 * <p>该类主要用于：</p>
 * <ol>
 *   <li>从清单文件中提取版本信息</li>
 *   <li>将当前版本号保存到文件系统</li>
 *   <li>为后续的版本管理提供支持</li>
 * </ol>
 * 
 * @author ICBC
 * @version 1.0
 * @since 2024
 */
public class VersionProcessor {
    
    /**
     * 日志记录器
     */
    private static final Logger logger = Logger.getLogger(VersionProcessor.class.getName());
    
    /**
     * 工作根目录
     */
    private File workDir;
    
    /**
     * 版本信息存储目录
     */
    private File versionDir;
    
    /**
     * 构造函数
     * 
     * @param workDir 工作根目录
     */
    public VersionProcessor(File workDir) {
        this.workDir = workDir;
        this.versionDir = new File(workDir, "version");
        
        // 确保版本目录存在
        if (!versionDir.exists()) {
            versionDir.mkdirs();
            logger.info("创建版本目录: " + versionDir.getAbsolutePath());
        }
        
        logger.info("版本处理器初始化完成 - 工作目录: " + workDir.getAbsolutePath() + ", 版本目录: " + versionDir.getAbsolutePath());
    }
    
    /**
     * 处理版本信息
     * 
     * <p>该方法会：</p>
     * <ol>
     *   <li>从清单文件中提取版本号</li>
     *   <li>将版本号写入版本文件</li>
     *   <li>使用UTF-8编码确保兼容性</li>
     * </ol>
     * 
     * @param manifestFile 清单文件对象，包含版本信息
     * @throws RuntimeException 当写入版本文件失败时抛出
     */
    public void process(ManifestFile manifestFile) {
        logger.info("开始处理版本信息...");
        
        try {
            // 从清单文件中获取版本号
            int version = manifestFile.getVersion();
            logger.info("从清单文件中提取版本号: " + version);
            
            // 定义版本文件路径
            File versionFile = new File(versionDir, "current_version");
            logger.info("版本文件路径: " + versionFile.getAbsolutePath());
            
            // 将版本号写入文件
            FileUtils.writeStringToFile(versionFile, String.valueOf(version), "UTF-8");
            logger.info("版本号已写入文件: " + version);
            
            logger.info("版本信息处理完成");
        } catch (IOException e) {
            logger.severe("写入版本文件时发生IO错误: " + e.getMessage());
            throw new RuntimeException("版本信息处理失败", e);
        }
    }
    
}
