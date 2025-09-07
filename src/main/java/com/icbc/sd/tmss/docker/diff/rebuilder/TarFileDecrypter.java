package com.icbc.sd.tmss.docker.diff.rebuilder;

import com.icbc.sd.tmss.docker.diff.config.AppConfig;
import com.icbc.sd.tmss.docker.diff.config.ConfigManager;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;

import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.security.MessageDigest;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;

/**
 * TAR文件解密器
 * 
 * <p>功能说明：</p>
 * <ul>
 *   <li>解密AES加密的TAR文件</li>
 *   <li>解压缩GZIP压缩的TAR归档文件</li>
 *   <li>支持密钥管理和初始化向量(IV)处理</li>
 *   <li>自动管理临时工作目录</li>
 * </ul>
 * 
 * <p>解密流程：</p>
 * <ol>
 *   <li>准备工作目录，清理现有临时文件</li>
 *   <li>从配置中获取解密密钥</li>
 *   <li>读取文件头部的初始化向量(IV)</li>
 *   <li>使用AES/CBC/PKCS5Padding算法解密</li>
 *   <li>解压缩GZIP格式的TAR文件</li>
 *   <li>展开TAR归档到目标目录</li>
 * </ol>
 * 
 * @author ICBC
 * @version 1.0
 * @since 2024
 */
public class TarFileDecrypter {
    
    /**
     * 日志记录器
     */
    private static final Logger logger = Logger.getLogger(TarFileDecrypter.class.getName());
    
    /**
     * 工作根目录
     */
    private File workDir;
    
    /**
     * 临时目录，用于存放解密后的文件
     */
    private File tempDir;
    
    /**
     * 第二临时目录，用于存放解压后的内容
     */
    private File temp1Dir;
    
    /**
     * 构造函数
     * 
     * @param workDir 工作根目录
     */
    public TarFileDecrypter(File workDir) {
        this.workDir = workDir;
        this.tempDir = new File(workDir, "temp");
        this.temp1Dir = new File(workDir, "temp1");
        
        logger.info("TAR文件解密器初始化完成 - 工作目录: " + workDir.getAbsolutePath());
    }
    
    /**
     * 解密TAR文件
     * 
     * <p>该方法执行完整的TAR文件解密和解压流程：</p>
     * <ol>
     *   <li>准备临时工作目录</li>
     *   <li>解密加密的TAR文件</li>
     *   <li>解压缩TAR归档文件</li>
     * </ol>
     * 
     * @param encryptTarFile 加密的TAR文件
     * @return 解压后的目录
     * @throws RuntimeException 当解密或解压失败时抛出
     */
    public File decryptTarFile(File encryptTarFile) {
        logger.info("开始解密TAR文件: " + encryptTarFile.getAbsolutePath());
        long startTime = System.currentTimeMillis();
        
        // 准备临时目录
        logger.info("准备临时工作目录...");
        prepareTempDir(tempDir);
        prepareTempDir(temp1Dir);
        
        // 生成解密后的文件名
        String decryptedFileName = encryptTarFile.getName().replace(".encrypted", "");
        File tarFile = new File(tempDir, decryptedFileName);
        logger.info("解密目标文件: " + tarFile.getAbsolutePath());
        
        // 解密文件
        logger.info("开始AES解密...");
        decryptFile(encryptTarFile, tarFile);
        
        // 解压TAR文件
        logger.info("开始解压TAR文件...");
        unzioTarFile(tarFile, temp1Dir);
        
        long endTime = System.currentTimeMillis();
        long duration = endTime - startTime;
        logger.info("TAR文件解密和解压完成，耗时: " + duration + "ms，输出目录: " + temp1Dir.getAbsolutePath());
        
        return temp1Dir;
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
     * 解密文件
     * 
     * <p>使用AES/CBC/PKCS5Padding算法解密文件。密钥通过SHA-256哈希处理确保长度为32字节。</p>
     * <p>解密流程：</p>
     * <ol>
     *   <li>从配置中获取解密密钥</li>
     *   <li>使用SHA-256生成AES密钥</li>
     *   <li>从文件头部读取16字节的初始化向量(IV)</li>
     *   <li>初始化AES解密器</li>
     *   <li>流式解密文件内容</li>
     * </ol>
     * 
     * @param encryptedFile 加密的源文件
     * @param decryptedFile 解密后的目标文件
     * @throws RuntimeException 当解密失败时抛出
     */
    private void decryptFile(File encryptedFile, File decryptedFile) {
        logger.info("开始解密文件: " + encryptedFile.getAbsolutePath() + " -> " + decryptedFile.getAbsolutePath());
        try {
            // 从配置中获取解密密钥
            ConfigManager manager = ConfigManager.getInstance();
            AppConfig.DiffConfig diffConfig = manager.getDiffConfig();
            String encryptionKey = diffConfig.getEncryptKey();
            logger.info("从配置中获取解密密钥成功");
            
            // 生成AES密钥（使用SHA-256确保密钥长度为32字节）
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] keyBytes = digest.digest(encryptionKey.getBytes("UTF-8"));
            SecretKeySpec secretKey = new SecretKeySpec(keyBytes, "AES");
            logger.info("AES密钥生成完成，密钥长度: " + keyBytes.length + " 字节");
            
            // 初始化AES解密器
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            logger.info("AES解密器初始化完成，算法: AES/CBC/PKCS5Padding");
            
            long totalBytesProcessed = 0;
            
            try (FileInputStream fis = new FileInputStream(encryptedFile); 
                 BufferedInputStream bis = new BufferedInputStream(fis)) {
                
                // 读取IV（初始化向量）从文件开头
                byte[] iv = new byte[16];
                int ivBytesRead = bis.read(iv);
                if (ivBytesRead != 16) {
                    throw new RuntimeException("无法读取完整的初始化向量，期望16字节，实际读取: " + ivBytesRead);
                }
                IvParameterSpec ivSpec = new IvParameterSpec(iv);
                logger.info("初始化向量(IV)读取完成，长度: 16 字节");
                
                // 初始化解密模式
                cipher.init(Cipher.DECRYPT_MODE, secretKey, ivSpec);
                logger.info("AES解密器已初始化为解密模式");
                
                try (FileOutputStream fos = new FileOutputStream(decryptedFile); 
                     BufferedOutputStream bos = new BufferedOutputStream(fos); 
                     CipherInputStream cis = new CipherInputStream(bis, cipher)) {
                    
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    
                    while ((bytesRead = cis.read(buffer)) != -1) {
                        bos.write(buffer, 0, bytesRead);
                        totalBytesProcessed += bytesRead;
                    }
                    bos.flush();
                    
                    logger.info("文件解密完成，总共处理: " + totalBytesProcessed + " 字节");
                }
                
                logger.info("文件AES解密完成: " + decryptedFile.getAbsolutePath());
                System.out.println("文件AES解密完成: " + decryptedFile.getAbsolutePath());
            }
        } catch (Exception e) {
            logger.severe("文件解密失败: " + e.getMessage());
            throw new RuntimeException("文件解密失败", e);
        }
    }
    
    /**
     * 解压TAR.GZ文件
     * 
     * <p>该方法会：</p>
     * <ul>
     *   <li>使用GZIP流读取压缩的TAR文件</li>
     *   <li>逐个处理TAR归档条目</li>
     *   <li>创建必要的目录结构</li>
     *   <li>提取文件内容到目标目录</li>
     * </ul>
     * 
     * @param tarFile TAR.GZ文件
     * @param targetDir 解压目标目录
     * @throws RuntimeException 当解压失败时抛出
     */
    private static void unzioTarFile(File tarFile, File targetDir) {
        Logger staticLogger = Logger.getLogger(TarFileDecrypter.class.getName());
        staticLogger.info("开始解压TAR.GZ文件: " + tarFile.getAbsolutePath() + " 到目录: " + targetDir.getAbsolutePath());
        
        int totalEntries = 0;
        int fileCount = 0;
        int dirCount = 0;
        long totalBytes = 0;
        
        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(new GZIPInputStream(new FileInputStream(tarFile)))) {
            TarArchiveEntry entry;
            
            while ((entry = tarInput.getNextTarEntry()) != null) {
                totalEntries++;
                
                // 检查是否可以读取条目数据
                if (!tarInput.canReadEntryData(entry)) {
                    staticLogger.warning("无法读取TAR条目数据: " + entry.getName());
                    continue;
                }
                
                File outputFile = new File(targetDir, entry.getName());
                File parent = outputFile.getParentFile();
                
                // 确保父目录存在
                if (!parent.exists()) {
                    parent.mkdirs();
                    staticLogger.fine("创建目录: " + parent.getPath());
                }
                
                if (entry.isDirectory()) {
                    // 处理目录条目
                    if (!outputFile.exists()) {
                        outputFile.mkdirs();
                        dirCount++;
                        staticLogger.fine("创建目录条目: " + entry.getName());
                    }
                } else {
                    // 处理文件条目
                    try (FileOutputStream fos = new FileOutputStream(outputFile)) {
                        long bytesWritten = IOUtils.copy(tarInput, fos);
                        totalBytes += bytesWritten;
                        fileCount++;
                        staticLogger.fine("提取文件: " + entry.getName() + " (大小: " + bytesWritten + " 字节)");
                    }
                }
            }
            
            staticLogger.info("TAR.GZ文件解压完成 - 总条目: " + totalEntries + 
                            ", 文件: " + fileCount + 
                            ", 目录: " + dirCount + 
                            ", 总大小: " + totalBytes + " 字节");
        } catch (IOException e) {
            staticLogger.severe("解压TAR.GZ文件时发生IO错误: " + e.getMessage());
            throw new RuntimeException("解压tar.gz文件失败", e);
        }
    }
    
}
