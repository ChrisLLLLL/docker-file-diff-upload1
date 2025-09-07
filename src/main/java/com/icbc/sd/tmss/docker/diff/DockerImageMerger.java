package com.icbc.sd.tmss.docker.diff;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.icbc.sd.tmss.docker.diff.config.AppConfig;
import com.icbc.sd.tmss.docker.diff.config.ConfigManager;
import com.icbc.sd.tmss.docker.diff.model.ManifestFile;
import com.icbc.sd.tmss.docker.diff.rebuilder.DockerImageRebuilder;
import com.icbc.sd.tmss.docker.diff.rebuilder.TarFileDecrypter;
import com.icbc.sd.tmss.docker.diff.rebuilder.VersionProcessor;
import com.icbc.sd.tmss.docker.diff.rebuilder.WarFileRebuilder;

import java.io.File;
import java.util.Arrays;
import java.util.logging.Logger;

/**
 * Docker镜像重构工具主类
 * 
 * <p>功能说明：</p>
 * <ul>
 *   <li>完全保留原始WAR包的所有文件和目录结构</li>
 *   <li>仅补充缺失的JAR文件，不修改现有文件</li>
 *   <li>支持加密TAR文件的解密和处理</li>
 *   <li>支持多版本镜像的批量重构</li>
 * </ul>
 * 
 * <p>处理流程：</p>
 * <ol>
 *   <li>从配置文件读取工作目录和基础镜像信息</li>
 *   <li>解密并解压缩输入的TAR文件</li>
 *   <li>按时间戳排序处理多个版本</li>
 *   <li>解析manifest.json获取镜像信息</li>
 *   <li>重构WAR文件，补充缺失的JAR</li>
 *   <li>重新构建Docker镜像</li>
 * </ol>
 * 
 * @author ICBC
 * @version 1.0
 * @since 2024
 */
public class DockerImageMerger {

    /**
     * 日志记录器
     */
    private static final Logger logger = Logger.getLogger(DockerImageMerger.class.getName());

    /**
     * 主方法 - 支持从配置文件读取参数
     * 
     * @param args 命令行参数，args[0]为加密TAR文件路径
     */
    public static void main(String[] args) {
        logger.info("===== 司库系统镜像重构工具启动 =====");
        long startTime = System.currentTimeMillis();
        
        try {
            System.out.println("===== 司库系统镜像重构工具=====");

            // 获取配置管理器并读取配置
            logger.info("开始读取配置文件...");
            ConfigManager configManager = ConfigManager.getInstance();
            AppConfig appConfig = configManager.getAppConfig();

            AppConfig.MergeConfig config = appConfig.getMerge();

            String workDir = config.getWorkDir();
            String fromImage = config.getFromImage();
            
            logger.info("配置读取完成 - 工作目录: " + workDir + ", 基础镜像: " + fromImage);

            // 验证命令行参数
            if (args.length == 0) {
                logger.severe("未传入处理镜像介质路径参数");
                System.err.println("未传入处理镜像介质路径参数");
                System.exit(-1);
            }

            String encryptedTarFilePath = args[0];
            File encryptedTarFile = new File(encryptedTarFilePath);
            logger.info("准备处理加密TAR文件: " + encryptedTarFilePath);

            // 验证输入文件是否存在
            if (!encryptedTarFile.exists()) {
                logger.severe("传入镜像介质文件不存在: " + encryptedTarFile.getAbsolutePath());
                System.err.println("传入镜像介质文件不存在，" + encryptedTarFile.getAbsolutePath());
                System.exit(-1);
            }

            // 解密TAR文件
            logger.info("开始解密TAR文件...");
            TarFileDecrypter decrypter = new TarFileDecrypter(new File(workDir));
            File tempDir = decrypter.decryptTarFile(encryptedTarFile);
            logger.info("TAR文件解密完成，临时目录: " + tempDir.getAbsolutePath());

            // 获取所有子目录并按时间戳排序
            File[] files = tempDir.listFiles();
            if (files == null || files.length == 0) {
                logger.warning("解密后的目录中未找到任何文件");
                System.out.println("解密后的目录中未找到任何文件");
                return;
            }
            
            logger.info("找到 " + files.length + " 个待处理的目录，开始按时间戳排序...");
            Arrays.sort(files, (o1, o2) -> {
                String name1 = o1.getName();
                String name2 = o2.getName();

                String timestamp1 = name1.substring(name1.indexOf("-"));
                String timestamp2 = name2.substring(name2.indexOf("-"));

                return timestamp1.compareTo(timestamp2);
            });

            // 逐个处理每个版本目录
            int processedCount = 0;
            for (File rootDir : files) {
                logger.info("开始处理目录: " + rootDir.getName() + " (" + (processedCount + 1) + "/" + files.length + ")");
                
                // 解析manifest.json清单文件
                File manifestFile = new File(rootDir, "manifest.json");
                if (!manifestFile.exists()) {
                    logger.warning("目录 " + rootDir.getPath() + " 下未找到manifest.json文件，跳过处理");
                    continue;
                }
                
                // 查找WAR文件
                File[] warFiles = rootDir.listFiles(file -> file.getName().endsWith(".war"));
                if (warFiles == null || warFiles.length != 1) {
                    logger.warning("目录 " + rootDir.getPath() + " 下未找到war文件或war文件多于1个，跳过处理");
                    System.err.println(rootDir.getPath() + "下未找到war文件或war文件多余1个");
                    continue;
                }

                File warFile = warFiles[0];
                logger.info("找到WAR文件: " + warFile.getName());

                try {
                    // 解析manifest文件
                    logger.info("开始解析manifest.json文件...");
                    ObjectMapper objectMapper = new ObjectMapper();
                    ManifestFile manifest = objectMapper.readValue(manifestFile, ManifestFile.class);
                    logger.info("manifest解析完成，镜像名称: " + manifest.getImageName() + ", 标签: " + manifest.getImageTag());

                    // 处理版本信息
                    logger.info("开始处理版本信息...");
                    VersionProcessor processor = new VersionProcessor(new File(workDir));
                    processor.process(manifest);

                    // 重构WAR文件
                    logger.info("开始重构WAR文件...");
                    WarFileRebuilder warFileRebuilder = new WarFileRebuilder(manifest, new File(workDir));
                    File targetWarFile = warFileRebuilder.restoreWarFile(warFile);
                    logger.info("WAR文件重构完成: " + targetWarFile.getAbsolutePath());

                    // 重构Docker镜像
                    logger.info("开始重构Docker镜像...");
                    DockerImageRebuilder imageRebuilder = new DockerImageRebuilder(manifest, new File(workDir), fromImage);
                    imageRebuilder.rebuildImage(targetWarFile);
                    logger.info("Docker镜像重构完成");
                    
                    processedCount++;
                } catch (Exception e) {
                    logger.severe("处理目录 " + rootDir.getName() + " 时发生错误: " + e.getMessage());
                    System.err.println("处理目录 " + rootDir.getName() + " 时发生错误: " + e.getMessage());
                    e.printStackTrace();
                    // 继续处理下一个目录而不是退出
                }
            }

            long endTime = System.currentTimeMillis();
            long duration = endTime - startTime;
            logger.info("镜像重构全部完成！共处理 " + processedCount + " 个版本，耗时: " + duration + "ms");
            System.out.println("镜像重构完成！共处理 " + processedCount + " 个版本");
        } catch (Exception e) {
            logger.severe("镜像重构过程中发生严重错误: " + e.getMessage());
            System.err.println("操作失败: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}