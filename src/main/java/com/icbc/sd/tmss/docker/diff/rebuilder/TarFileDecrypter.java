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
import java.util.zip.GZIPInputStream;

public class TarFileDecrypter {
    
    private File workDir;
    private File tempDir;
    private File temp1Dir;
    
    public TarFileDecrypter(File workDir) {
        this.workDir = workDir;
        this.tempDir = new File(workDir, "temp");
        this.temp1Dir = new File(workDir, "temp1");
    }
    
    
    public File decryptTarFile(File encryptTarFile) {
        // 准备临时目录
        prepareTempDir(tempDir);
        prepareTempDir(temp1Dir);
        
        File tarFile = new File(tempDir, encryptTarFile.getName().replace(".encrypted", ""));
        
        decryptFile(encryptTarFile, tarFile);
        
        unzioTarFile(tarFile, temp1Dir);
        
        return temp1Dir;
    }
    
    private void prepareTempDir(File dir) {
        if (dir.exists()) {
            try {
                FileUtils.deleteDirectory(dir);
            } catch (Exception e) {
                System.out.println("警告: 无法清理临时目录 " + dir + "，请手动删除");
                throw new RuntimeException("清理临时目录失败");
            }
        }
        
        dir.mkdirs();
    }
    
    private void decryptFile(File encryptedFile, File decryptedFile) {
        try {
            // 从配置中获取解密密钥
            ConfigManager manager = ConfigManager.getInstance();
            AppConfig.DiffConfig diffConfig = manager.getDiffConfig();
            
            String encryptionKey = diffConfig.getEncryptKey();
            
            // 生成AES密钥（使用SHA-256确保密钥长度为32字节）
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] keyBytes = digest.digest(encryptionKey.getBytes("UTF-8"));
            SecretKeySpec secretKey = new SecretKeySpec(keyBytes, "AES");
            
            // 初始化AES解密器
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            
            try (FileInputStream fis = new FileInputStream(encryptedFile); BufferedInputStream bis = new BufferedInputStream(fis)) {
                
                // 读取IV（初始化向量）从文件开头
                byte[] iv = new byte[16];
                bis.read(iv);
                IvParameterSpec ivSpec = new IvParameterSpec(iv);
                
                cipher.init(Cipher.DECRYPT_MODE, secretKey, ivSpec);
                
                try (FileOutputStream fos = new FileOutputStream(decryptedFile); BufferedOutputStream bos = new BufferedOutputStream(fos); CipherInputStream cis = new CipherInputStream(bis, cipher)) {
                    
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    
                    while ((bytesRead = cis.read(buffer)) != -1) {
                        bos.write(buffer, 0, bytesRead);
                    }
                    bos.flush();
                }
                
                System.out.println("文件AES解密完成: " + decryptedFile.getAbsolutePath());
            }
        } catch (Exception e) {
            throw new RuntimeException("文件解密失败", e);
        }
    }
    
    private static void unzioTarFile(File tarFile, File targetDir) {
        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(new GZIPInputStream(new FileInputStream(tarFile)))) {
            TarArchiveEntry entry;
            while ((entry = tarInput.getNextTarEntry()) != null) {
                if (!tarInput.canReadEntryData(entry)) {
                    continue;
                }
                
                File outputFile = new File(targetDir, entry.getName());
                File parent = outputFile.getParentFile();
                if (!parent.exists()) {
                    parent.mkdirs();
                }
                
                if (entry.isDirectory()) {
                    if (!outputFile.exists()) {
                        outputFile.mkdirs();
                    }
                } else {
                    try (FileOutputStream fos = new FileOutputStream(outputFile)) {
                        IOUtils.copy(tarInput, fos);
                    }
                }
            }
        } catch (IOException e) {
            throw new RuntimeException("解压tar.gz文件失败", e);
        }
    }
    
}
