package com.icbc.sd.tmss.docker.diff.rebuilder;

import com.icbc.sd.tmss.docker.diff.model.JarEx;
import com.icbc.sd.tmss.docker.diff.model.ManifestFile;
import com.icbc.sd.tmss.docker.diff.utils.FingerPrintUtil;
import org.apache.commons.io.FileUtils;

import java.io.*;
import java.nio.file.Files;
import java.util.Collection;
import java.util.Enumeration;
import java.util.List;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * WAR文件重构器
 * 
 * <p>功能说明：</p>
 * <ul>
 *   <li>完全保留原始WAR包的所有文件和目录结构</li>
 *   <li>仅补充缺失的JAR文件，不修改现有文件</li>
 *   <li>基于文件指纹进行JAR去重和恢复</li>
 *   <li>支持WAR包的解压、修复和重新打包</li>
 * </ul>
 * 
 * <p>重构流程：</p>
 * <ol>
 *   <li>解压原始WAR文件到临时目录</li>
 *   <li>将现有JAR文件复制到公共JAR库（基于指纹去重）</li>
 *   <li>根据清单文件信息恢复缺失的JAR文件</li>
 *   <li>保持原始文件结构不变</li>
 * </ol>
 * 
 * @author ICBC
 * @version 1.0
 * @since 2024
 */
public class WarFileRebuilder {
    
    /**
     * 日志记录器
     */
    private static final Logger logger = Logger.getLogger(WarFileRebuilder.class.getName());
    
    /**
     * 清单文件对象，包含JAR恢复所需的元数据
     */
    private ManifestFile manifestFile;
    
    /**
     * 工作根目录
     */
    private File workDir;
    
    /**
     * 临时目录，用于WAR文件解压
     */
    private File tempDir;
    
    /**
     * 第二临时目录
     */
    private File temp1Dir;
    
    /**
     * 目标输出目录
     */
    private File targetDir;
    
    /**
     * 公共JAR库目录，存储去重后的JAR文件
     */
    private File jarDir;
    
    /**
     * 构造函数
     * 
     * @param manifestFile 清单文件对象，包含JAR恢复所需的元数据
     * @param workDir 工作根目录
     */
    public WarFileRebuilder(ManifestFile manifestFile, File workDir) {
        this.manifestFile = manifestFile;
        this.workDir = workDir;
        this.tempDir = new File(workDir, "temp");
        this.temp1Dir = new File(workDir, "temp1");
        this.jarDir = new File(workDir, "jar");
        this.targetDir = new File(workDir, "target");
        
        // 确保必要的目录存在
        if (!jarDir.exists()) {
            jarDir.mkdirs();
            logger.info("创建公共JAR库目录: " + jarDir.getAbsolutePath());
        }
        
        if (!targetDir.exists()) {
            targetDir.mkdirs();
            logger.info("创建目标输出目录: " + targetDir.getAbsolutePath());
        }
        
        logger.info("WAR文件重构器初始化完成 - 工作目录: " + workDir.getAbsolutePath());
    }
    
    /**
     * 恢复WAR文件
     * 
     * <p>该方法执行完整的WAR文件恢复流程：</p>
     * <ol>
     *   <li>准备临时工作目录</li>
     *   <li>解压原始WAR文件</li>
     *   <li>将现有JAR文件复制到公共库</li>
     *   <li>恢复缺失的JAR文件</li>
     * </ol>
     * 
     * @param originWarFile 原始WAR文件
     * @return 重构后的WAR文件目录
     */
    public File restoreWarFile(File originWarFile) {
        logger.info("开始恢复WAR文件: " + originWarFile.getAbsolutePath());
        long startTime = System.currentTimeMillis();
        
        // 准备临时目录
        logger.info("准备临时工作目录...");
        prepareTempDir(tempDir);
        
        // 解压WAR文件
        logger.info("开始解压WAR文件...");
        unzipWarFile(originWarFile, tempDir);
        logger.info("WAR文件解压完成");
        
        // 复制JAR文件到公共库
        logger.info("开始复制JAR文件到公共库...");
        duplcateJarToPublic(tempDir);
        logger.info("JAR文件复制到公共库完成");
        
        // 恢复缺失的JAR文件（仅添加，不修改任何原始文件）
        logger.info("开始恢复缺失的JAR文件...");
        restoreJarFiles(tempDir);
        logger.info("缺失JAR文件恢复完成");
        
        long endTime = System.currentTimeMillis();
        long duration = endTime - startTime;
        logger.info("WAR文件恢复完成，耗时: " + duration + "ms，输出目录: " + tempDir.getAbsolutePath());
        
        return tempDir;
    }
    
    /**
     * 准备临时目录
     * 
     * <p>如果目录已存在，则先删除再重新创建，确保干净的工作环境。</p>
     * 
     * @param dir 要准备的目录
     * @throws RuntimeException 当清理临时目录失败时抛出
     */
    private void prepareTempDir(File dir) {
        logger.info("准备临时目录: " + dir.getAbsolutePath());
        
        if (dir.exists()) {
            try {
                FileUtils.deleteDirectory(dir);
                logger.info("已清理现有临时目录: " + dir.getAbsolutePath());
            } catch (Exception e) {
                logger.warning("无法清理临时目录 " + dir + "，请手动删除");
                System.out.println("警告: 无法清理临时目录 " + dir + "，请手动删除");
                throw new RuntimeException("清理临时目录失败", e);
            }
        }
        
        dir.mkdirs();
        logger.info("临时目录准备完成: " + dir.getAbsolutePath());
    }
    
    /**
     * 解压WAR文件并完整保留所有文件和目录结构
     * 
     * <p>该方法会：</p>
     * <ul>
     *   <li>逐个处理ZIP条目，保持原始目录结构</li>
     *   <li>确保所有父目录都被正确创建</li>
     *   <li>使用字节级复制确保文件完整性</li>
     * </ul>
     * 
     * @param warFile 要解压的WAR文件
     * @param targetDir 解压目标目录
     * @throws RuntimeException 当解压失败时抛出
     */
    private static void unzipWarFile(File warFile, File targetDir) {
        Logger staticLogger = Logger.getLogger(WarFileRebuilder.class.getName());
        staticLogger.info("开始解压WAR文件: " + warFile.getAbsolutePath() + " 到目录: " + targetDir.getAbsolutePath());
        
        int totalEntries = 0;
        int fileCount = 0;
        int dirCount = 0;
        
        try (ZipFile zip = new ZipFile(warFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                totalEntries++;
                String entryName = entry.getName();
                File localFile = new File(targetDir, entryName.replace("/", File.separator));
                
                if (entry.isDirectory()) {
                    // 处理目录
                    localFile.mkdirs();
                    dirCount++;
                    staticLogger.fine("创建目录: " + entryName);
                    continue;
                }
                
                // 确保父目录存在
                File parentDir = localFile.getParentFile();
                if (parentDir != null && !parentDir.exists()) {
                    parentDir.mkdirs();
                    staticLogger.fine("创建父目录: " + parentDir.getPath());
                }
                
                // 字节级复制文件内容
                try (InputStream in = zip.getInputStream(entry); 
                     FileOutputStream out = new FileOutputStream(localFile)) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    long totalBytes = 0;
                    while ((bytesRead = in.read(buffer)) != -1) {
                        out.write(buffer, 0, bytesRead);
                        totalBytes += bytesRead;
                    }
                    fileCount++;
                    staticLogger.fine("解压文件: " + entryName + " (大小: " + totalBytes + " 字节)");
                }
            }
            
            staticLogger.info("WAR文件解压完成 - 总条目: " + totalEntries + ", 文件: " + fileCount + ", 目录: " + dirCount);
        } catch (ZipException e) {
            staticLogger.severe("ZIP文件格式错误: " + e.getMessage());
            throw new RuntimeException("ZIP文件格式错误", e);
        } catch (IOException e) {
            staticLogger.severe("解压WAR文件时发生IO错误: " + e.getMessage());
            throw new RuntimeException("解压WAR文件失败", e);
        }
    }
    
    /**
     * 将JAR文件复制到公共库并进行去重
     * 
     * <p>该方法会：</p>
     * <ul>
     *   <li>递归查找WAR包中的所有JAR文件</li>
     *   <li>计算每个JAR文件的指纹</li>
     *   <li>基于指纹去重，避免存储重复的JAR文件</li>
     *   <li>验证指纹一致性，防止文件冲突</li>
     * </ul>
     * 
     * @param tempDir WAR解压后的临时目录
     * @throws RuntimeException 当发生IO错误或指纹冲突时抛出
     */
    private void duplcateJarToPublic(File tempDir) {
        logger.info("开始将JAR文件复制到公共库，临时目录: " + tempDir.getAbsolutePath());
        
        try {
            // 递归查找所有JAR文件
            Collection<File> jarFiles = FileUtils.listFiles(tempDir, new String[]{"jar"}, true);
            logger.info("找到 " + jarFiles.size() + " 个JAR文件需要处理");
            
            int copiedCount = 0;
            int skippedCount = 0;
            
            for (File jarFile : jarFiles) {
                logger.fine("处理JAR文件: " + jarFile.getAbsolutePath());
                
                // 计算文件指纹
                String fingerprint = FingerPrintUtil.calculateFileFingerprint(jarFile);
                File targetJarFile = new File(jarDir, fingerprint + ".jar");
                logger.fine("JAR文件指纹: " + fingerprint);
                
                // 检查目标文件是否已存在
                if (targetJarFile.exists()) {
                    // 验证指纹一致性
                    String targetFingerPrint = FingerPrintUtil.calculateFileFingerprint(targetJarFile);
                    if (fingerprint.equals(targetFingerPrint)) {
                        logger.fine("JAR文件已存在且指纹匹配，跳过: " + jarFile.getName());
                        skippedCount++;
                        continue;
                    }
                    
                    // 指纹不匹配，说明有冲突
                    String errorMsg = targetJarFile.getAbsolutePath() + "已存在，且指纹不匹配，无法覆盖";
                    logger.severe(errorMsg);
                    throw new RuntimeException(errorMsg);
                }
                
                // 复制文件到公共库
                FileUtils.copyFile(jarFile, targetJarFile);
                copiedCount++;
                logger.fine("JAR文件已复制到公共库: " + jarFile.getName() + " -> " + targetJarFile.getName());
            }
            
            logger.info("JAR文件复制到公共库完成 - 复制: " + copiedCount + " 个, 跳过: " + skippedCount + " 个");
        } catch (IOException e) {
            logger.severe("复制JAR文件到公共库时发生IO错误: " + e.getMessage());
            throw new RuntimeException("复制JAR文件到公共库失败", e);
        }
    }
    
    /**
     * 恢复缺失的JAR文件
     * 
     * <p>该方法会：</p>
     * <ul>
     *   <li>从清单文件中读取重复JAR信息</li>
     *   <li>验证JAR文件指纹的有效性</li>
     *   <li>从公共JAR库中恢复缺失的JAR文件</li>
     *   <li>确保目标目录结构正确</li>
     * </ul>
     * 
     * @param warRootDir WAR文件的根目录
     * @throws RuntimeException 当发生IO错误时抛出
     */
    private void restoreJarFiles(File warRootDir) {
        logger.info("开始恢复缺失的JAR文件，WAR根目录: " + warRootDir.getAbsolutePath());
        
        List<JarEx> duplicateJars = manifestFile.getDuplicateJars();
        
        if (duplicateJars == null || duplicateJars.isEmpty()) {
            logger.info("无重复JAR信息，跳过恢复");
            System.out.println("无重复JAR信息，跳过恢复");
            return;
        }
        
        logger.info("找到 " + duplicateJars.size() + " 个需要恢复的JAR文件");
        
        int restoredCount = 0;
        int skippedCount = 0;
        
        try {
            for (JarEx jarInfo : duplicateJars) {
                logger.fine("处理JAR恢复信息: " + jarInfo.getFileName());
                
                // 验证指纹
                if (jarInfo.getFingerprint() == null || jarInfo.getFingerprint().trim().isEmpty()) {
                    logger.warning("JAR[" + jarInfo.getFileName() + "]缺少指纹，跳过");
                    System.err.println("警告: JAR[" + jarInfo.getFileName() + "]缺少指纹，跳过");
                    skippedCount++;
                    continue;
                }
                
                // 定位公共JAR文件
                File jarFile = new File(jarDir, jarInfo.getFingerprint() + ".jar");
                if (!jarFile.exists()) {
                    logger.warning("公共JAR不存在: " + jarFile.getAbsolutePath());
                    System.err.println("警告: 公共JAR不存在: " + jarFile.getAbsolutePath());
                    skippedCount++;
                    continue;
                }
                
                // 计算目标路径
                String relativeFilePath = jarInfo.getFilePath();
                File targetFile = new File(warRootDir, relativeFilePath);
                File parentFile = targetFile.getParentFile();
                
                // 确保父目录存在
                if (!parentFile.exists()) {
                    parentFile.mkdirs();
                    logger.fine("创建目标目录: " + parentFile.getAbsolutePath());
                }
                
                // 检查目标文件是否已存在
                if (targetFile.exists()) {
                    logger.fine("目标JAR文件已存在，跳过: " + targetFile.getAbsolutePath());
                    skippedCount++;
                    continue;
                }
                
                // 复制JAR文件到目标位置
                FileUtils.copyFile(jarFile, targetFile);
                restoredCount++;
                
                logger.info("已添加缺失JAR: " + targetFile.getAbsolutePath());
                System.out.println("已添加缺失JAR: " + targetFile.getAbsolutePath());
            }
            
            logger.info("JAR文件恢复完成 - 恢复: " + restoredCount + " 个, 跳过: " + skippedCount + " 个");
        } catch (IOException e) {
            logger.severe("恢复JAR文件时发生IO错误: " + e.getMessage());
            throw new RuntimeException("恢复JAR文件失败", e);
        }
    }
    
    /**
     * 严格按原始结构将目录打包为WAR文件
     * 
     * <p>该方法会保持原始目录结构，将所有文件和子目录压缩到WAR文件中。</p>
     * <p>注意：当前代码中此方法未被使用，但保留以备将来可能的需要。</p>
     * 
     * @param sourceDir 源目录
     * @param warFile 目标WAR文件
     * @throws RuntimeException 当压缩失败时抛出
     */
    private static void zipToWarFile(File sourceDir, File warFile) {
        Logger staticLogger = Logger.getLogger(WarFileRebuilder.class.getName());
        staticLogger.info("开始将目录打包为WAR文件: " + sourceDir.getAbsolutePath() + " -> " + warFile.getAbsolutePath());
        
        // 确保输出目录存在
        if (warFile.getParentFile() != null && !warFile.getParentFile().exists()) {
            warFile.getParentFile().mkdirs();
            staticLogger.fine("创建输出目录: " + warFile.getParentFile().getAbsolutePath());
        }
        
        try (FileOutputStream fos = new FileOutputStream(warFile); 
             ZipOutputStream zos = new ZipOutputStream(fos)) {
            
            staticLogger.info("开始递归压缩目录...");
            // 递归压缩sourceDir目录下的所有文件和文件夹
            addDirectoryToZip(sourceDir, sourceDir, zos);
            staticLogger.info("WAR文件打包完成: " + warFile.getAbsolutePath());
        } catch (FileNotFoundException e) {
            staticLogger.severe("WAR文件创建失败，文件未找到: " + e.getMessage());
            throw new RuntimeException("WAR文件创建失败", e);
        } catch (IOException e) {
            staticLogger.severe("WAR文件打包时发生IO错误: " + e.getMessage());
            throw new RuntimeException("WAR文件打包失败", e);
        }
    }
    
    /**
     * 递归添加目录到ZIP文件
     * 
     * <p>该方法会：</p>
     * <ul>
     *   <li>递归遍历源目录中的所有文件和子目录</li>
     *   <li>为每个目录创建ZIP条目</li>
     *   <li>为每个文件添加内容到ZIP流中</li>
     *   <li>保持相对路径结构不变</li>
     * </ul>
     * 
     * @param rootDir 根目录，用于计算相对路径
     * @param sourceDir 当前处理的源目录
     * @param zos ZIP输出流
     * @throws IOException 当发生IO错误时抛出
     */
    private static void addDirectoryToZip(File rootDir, File sourceDir, ZipOutputStream zos) throws IOException {
        Logger staticLogger = Logger.getLogger(WarFileRebuilder.class.getName());
        File[] files = sourceDir.listFiles();
        if (files == null) {
            staticLogger.fine("目录为空或无法访问: " + sourceDir.getAbsolutePath());
            return;
        }
        
        staticLogger.fine("处理目录: " + sourceDir.getAbsolutePath() + " (包含 " + files.length + " 个条目)");
        
        for (File file : files) {
            if (file.isDirectory()) {
                // 添加目录条目
                String entryName = getRelativePath(rootDir, file) + "/";
                ZipEntry dirEntry = new ZipEntry(entryName);
                zos.putNextEntry(dirEntry);
                zos.closeEntry();
                staticLogger.fine("添加目录条目: " + entryName);
                
                // 递归处理子目录
                addDirectoryToZip(rootDir, file, zos);
            } else {
                // 添加文件
                String entryName = getRelativePath(rootDir, file);
                ZipEntry fileEntry = new ZipEntry(entryName);
                zos.putNextEntry(fileEntry);
                
                long totalBytes = 0;
                try (InputStream in = Files.newInputStream(file.toPath())) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = in.read(buffer)) != -1) {
                        zos.write(buffer, 0, bytesRead);
                        totalBytes += bytesRead;
                    }
                }
                zos.closeEntry();
                staticLogger.fine("添加文件条目: " + entryName + " (大小: " + totalBytes + " 字节)");
            }
        }
    }
    
    /**
     * 获取文件相对于根目录的相对路径
     * 
     * <p>该方法计算文件相对于根目录的路径，确保ZIP条目使用正确的相对路径。</p>
     * 
     * @param rootDir 根目录
     * @param file 目标文件
     * @return 相对路径字符串，使用"/"作为路径分隔符
     */
    private static String getRelativePath(File rootDir, File file) {
        String rootPath = rootDir.getAbsolutePath();
        String filePath = file.getAbsolutePath();
        
        if (filePath.startsWith(rootPath)) {
            String relativePath = filePath.substring(rootPath.length());
            if (relativePath.startsWith(File.separator)) {
                relativePath = relativePath.substring(1);
            }
            // 统一使用Unix风格的路径分隔符
            return relativePath.replace(File.separator, "/");
        }
        
        // 如果无法计算相对路径，则返回文件名
        return file.getName();
    }
    
}
