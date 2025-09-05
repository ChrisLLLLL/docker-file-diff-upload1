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

            if (args.length == 0) {
                System.err.println("未传入处理镜像介质路径参数");
                System.exit(-1);
            }

            String encryptedTarFilePath = args[0];
            File encryptedTarFile = new File(encryptedTarFilePath);

            if (!encryptedTarFile.exists()) {
                System.err.println("传入镜像介质文件不存在，" + encryptedTarFile.getAbsolutePath());
                System.exit(-1);
            }

            TarFileDecrypter decrypter = new TarFileDecrypter(new File(workDir));
            File tempDir = decrypter.decryptTarFile(encryptedTarFile);

            File[] files = tempDir.listFiles();
            Arrays.sort(files, (o1, o2) -> {
                String name1 = o1.getName();
                String name2 = o2.getName();

                String timestamp1 = name1.substring(name1.indexOf("-"));
                String timestamp2 = name2.substring(name2.indexOf("-"));

                return timestamp1.compareTo(timestamp2);
            });

            for (File rootDir : files) {
                // 解析清单
                File manifestFile = new File(rootDir, "manifest.json");
                File[] warFiles = rootDir.listFiles(file -> file.getName().endsWith(".war"));
                if (warFiles == null || warFiles.length != 1) {
                    System.err.println(rootDir.getPath() + "下未找到war文件或war文件多余1个");
                    System.exit(-1);
                }

                File warFile = warFiles[0];

                ObjectMapper objectMapper = new ObjectMapper();
                ManifestFile manifest = objectMapper.readValue(manifestFile, ManifestFile.class);

                VersionProcessor processor = new VersionProcessor(new File(workDir));
                processor.process(manifest);

                WarFileRebuilder warFileRebuilder = new WarFileRebuilder(manifest, new File(workDir));
                File targetWarFile = warFileRebuilder.restoreWarFile(warFile);

                DockerImageRebuilder imageRebuilder = new DockerImageRebuilder(manifest, new File(workDir), fromImage);
                imageRebuilder.rebuildImage(targetWarFile);
            }

            System.out.println("镜像重构完成！");
        } catch (Exception e) {
            System.err.println("操作失败: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}