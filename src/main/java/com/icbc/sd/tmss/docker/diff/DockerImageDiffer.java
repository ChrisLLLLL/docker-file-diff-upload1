package com.icbc.sd.tmss.docker.diff;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.icbc.sd.tmss.docker.diff.config.AppConfig;
import com.icbc.sd.tmss.docker.diff.config.ConfigManager;
import com.icbc.sd.tmss.docker.diff.export.DockerLayerExporter;
import com.icbc.sd.tmss.docker.diff.model.DockerImage;
import com.icbc.sd.tmss.docker.diff.model.Jar;
import com.icbc.sd.tmss.docker.diff.model.VersionRecord;
import com.icbc.sd.tmss.docker.diff.parse.DockerImageParser;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;

public class DockerImageDiffer {

    private static final Logger logger = LoggerFactory.getLogger(DockerImageDiffer.class);
    private static final Scanner scanner = new Scanner(System.in);
    private static final ObjectMapper objectMapper = new ObjectMapper();
    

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

            // 版本管理前置校验
            int newVersion = performVersionManagement(WORK_DIR);
            logger.info("当前处理版本: {}", newVersion);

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

    /**
     * 执行版本管理前置校验
     * @param workDir 工作目录
     * @return 新的版本号
     */
    private static int performVersionManagement(String workDir) {
        try {
            File versionsDir = new File(workDir, "versions");
            File currentVersionFile = new File(versionsDir, "current_version");
            
            // 创建版本目录
            if (!versionsDir.exists()) {
                versionsDir.mkdirs();
            }
            
            // 读取当前版本号
            int currentVersion = getCurrentVersion(currentVersionFile);
            

            // 显示版本历史
            displayVersionHistory(versionsDir, currentVersion);
            
            // 版本号管理
            int newVersion = manageVersionNumber(currentVersion);
            
            // 保存新版本号
            saveCurrentVersion(currentVersionFile, newVersion);
            
            printSuccess("版本号已更新: " + newVersion);
            return newVersion;
            
        } catch (Exception e) {
            logger.error("版本管理前置校验失败", e);
            System.err.println("版本管理失败: " + e.getMessage());
            System.exit(1);
            return -1;
        }
    }
    
    /**
     * 获取当前版本号
     */
    private static int getCurrentVersion(File currentVersionFile) {
        if (currentVersionFile.exists()) {
            try {
                String versionStr = new String(Files.readAllBytes(currentVersionFile.toPath())).trim();
                return Integer.parseInt(versionStr);
            } catch (Exception e) {
                printWarning("无法读取版本文件，版本号重置为0");
                return 0;
            }
        } else {
            printWarning("版本文件不存在，当前版本设置为: 0");
            return 0;
        }
    }
    
    /**
     * 显示版本历史
     */
    private static void displayVersionHistory(File versionsDir, int currentVersion) {
        System.out.println();
        printHeader("近期版本历史");
        System.out.println("版本历史信息:");
        
        boolean hasHistory = false;
        for (int i = 1; i <= 3; i++) {
            int versionNum = currentVersion - i + 1;
            if (versionNum > 0) {
                File versionFile = new File(versionsDir, "version_" + versionNum + ".json");
                if (versionFile.exists()) {
                    hasHistory = true;
                    displayVersionInfo(versionNum, versionFile);
                } else {
                    printWarning("  版本 " + versionNum + ": 记录文件不存在");
                }
            }
        }
        
        if (!hasHistory) {
            printWarning("暂无版本历史记录");
        }
    }
    
    /**
     * 显示单个版本信息
     */
    private static void displayVersionInfo(int versionNum, File versionFile) {
        try {
            VersionRecord versionRecord = parseVersionFile(versionFile);
            
            System.out.println("  版本 " + versionNum + ":");
            
            // 显示创建时间
            if (versionRecord.getCreatedTime() > 0) {
                String timeStr = formatTimestamp(versionRecord.getCreatedTime());
                System.out.println("    创建时间: " + timeStr);
            } else {
                System.out.println("    创建时间: 未知");
            }
            
            // 显示JAR总数
            if (versionRecord.getTotalJarNum() > 0) {
                System.out.println("    JAR总数: " + versionRecord.getTotalJarNum());
            }
            
            // 显示JAR文件列表（限制显示数量）
            if (versionRecord.getJars() != null && !versionRecord.getJars().isEmpty()) {
                System.out.println("    本次新增的jar文件:");
                int count = 0;
                for (Jar jar : versionRecord.getJars()) {
                    if (count >= 5) { // 最多显示5个
                        System.out.println("      ... ");
                        break;
                    }
                    if (jar.getFileName() != null && String.valueOf(versionNum).equals(jar.getVersion())) {
                        System.out.println("      - " + jar.getFileName());
                    }
                    count++;
                }
            }
            
        } catch (Exception e) {
            System.out.println("    无法解析版本信息: " + e.getMessage());
        }
    }
    
    /**
     * 解析版本文件
     */
    private static VersionRecord parseVersionFile(File versionFile) throws IOException {
        // 使用Jackson直接反序列化为VersionRecord对象
        return objectMapper.readValue(versionFile, VersionRecord.class);
    }
    
    /**
     * 格式化时间戳
     */
    private static String formatTimestamp(long timestamp) {
        try {
            // 处理毫秒时间戳（13位）
            if (String.valueOf(timestamp).length() == 13) {
                timestamp = timestamp / 1000;
            }
            
            LocalDateTime dateTime = LocalDateTime.ofInstant(
                Instant.ofEpochSecond(timestamp), 
                ZoneId.systemDefault()
            );
            
            return dateTime.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception e) {
            return "时间戳: " + timestamp;
        }
    }
    
    /**
     * 版本号管理
     */
    private static int manageVersionNumber(int currentVersion) {
        System.out.println();

        while (true) {
            System.out.println("当前版本号: " + currentVersion);
            System.out.println("请选择操作:");
            System.out.println("  1) 保持当前版本号不变");
            System.out.println("  2) 手动设置新的版本号");
            System.out.println();
            System.out.print("请输入选择 (1/2): ");
            
            String choice = scanner.nextLine().trim();
            
            switch (choice) {
                case "1":
                    printSuccess("保持当前版本号: " + currentVersion);
                    return currentVersion;
                    
                case "2":
                    while (true) {
                        System.out.print("请输入新的版本号: ");
                        String userInput = scanner.nextLine().trim();
                        try {
                            int userVersion = Integer.parseInt(userInput);
                            if (userVersion >= 1) {
                                printSuccess("设置新版本号: " + userVersion);
                                return userVersion;
                            } else {
                                printError("版本号必须是大于等于1的整数，请重新输入");
                            }
                        } catch (NumberFormatException e) {
                            printError("版本号必须是大于等于1的整数，请重新输入");
                        }
                    }
                    
                default:
                    printError("无效选择，请输入 1 或 2");
                    break;
            }
        }
    }
    
    /**
     * 保存当前版本号
     */
    private static void saveCurrentVersion(File currentVersionFile, int version) throws IOException {
        Files.write(currentVersionFile.toPath(), 
                   String.valueOf(version).getBytes(), 
                   StandardOpenOption.CREATE, 
                   StandardOpenOption.WRITE, 
                   StandardOpenOption.TRUNCATE_EXISTING);
    }
    
    // 打印工具方法
    private static void printHeader(String message) {
        System.out.println("===== " + message + " =====");
    }
    
    private static void printSuccess(String message) {
        System.out.println("[成功] " + message);
    }
    
    private static void printWarning(String message) {
        System.out.println("[警告] " + message);
    }
    
    private static void printError(String message) {
        System.out.println("[错误] " + message);
    }

}
