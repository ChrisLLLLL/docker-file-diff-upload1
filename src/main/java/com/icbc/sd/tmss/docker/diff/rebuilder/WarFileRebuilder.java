package com.icbc.sd.tmss.docker.diff.rebuilder;

import com.icbc.sd.tmss.docker.diff.model.JarEx;
import com.icbc.sd.tmss.docker.diff.model.ManifestFile;
import com.icbc.sd.tmss.docker.diff.utils.FingerPrintUtil;
import org.apache.commons.io.FileUtils;

import java.io.*;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Collection;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public class WarFileRebuilder {
    
    private ManifestFile manifestFile;
    
    private File workDir;
    private File tempDir;
    private File targetDir;
    private File jarDir;
    
    public WarFileRebuilder(ManifestFile manifestFile, File workDir) {
        this.manifestFile = manifestFile;
        this.workDir = workDir;
        this.tempDir = new File(workDir, "temp");
        this.jarDir = new File(workDir, "jar");
        this.targetDir = new File(workDir, "target");
        
        if (!jarDir.exists()) {
            jarDir.mkdirs();
        }
        
        if (!targetDir.exists()) {
            targetDir.mkdirs();
        }
    }
    
    public File restoreWarFile(File originWarFile) {
        try {
            // 准备临时目录
            prepareTempDir();
            
            //解压WarFile
            unzipWarFile(originWarFile, tempDir);
            
            duplcateJarToPublic(tempDir);
            
            //恢复缺失的JAR（仅添加，不修改任何原始文件）
            restoreJarFiles(tempDir);
            
            String imageName = manifestFile.getImageName();
            String imagesTag = manifestFile.getImageTag();
            
            String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
            
            String targetName = (imageName + "_" + imagesTag + "_" + timestamp).replace('/', '_').replace('.', '_');
            
            File targetWarFile = new File(targetDir, targetName + ".war");
            
            //严格按原始结构打包
            zipToWarFile(tempDir, targetWarFile);
            
            return targetWarFile;
            
        } finally {
            try {
                FileUtils.deleteDirectory(tempDir);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }
        
    }
    
    private void prepareTempDir() {
        if (tempDir.exists()) {
            try {
                FileUtils.deleteDirectory(tempDir);
            } catch (Exception e) {
                System.out.println("警告: 无法清理临时目录 " + tempDir + "，请手动删除");
                throw new RuntimeException("清理临时目录失败");
            }
        } else {
            tempDir.mkdirs();
        }
    }
    
    /**
     * 解压并完整记录所有文件和目录
     */
    private static void unzipWarFile(File warFile, File targetDir) {
        try (ZipFile zip = new ZipFile(warFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String entryName = entry.getName();
                File localFile = new File(targetDir, entryName.replace("/", File.separator));
                
                if (entry.isDirectory()) {
                    localFile.mkdirs();
                    continue;
                }
                
                // 确保父目录存在
                File parentDir = localFile.getParentFile();
                if (parentDir != null && !parentDir.exists()) {
                    parentDir.mkdirs();
                }
                
                // 字节级复制文件内容
                try (InputStream in = zip.getInputStream(entry);
                     FileOutputStream out = new FileOutputStream(localFile)) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = in.read(buffer)) != -1) {
                        out.write(buffer, 0, bytesRead);
                    }
                }
            }
        } catch (ZipException e) {
            throw new RuntimeException(e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
    
    private void duplcateJarToPublic(File tempDir) {
        try {
            Collection<File> jarFiles = FileUtils.listFiles(tempDir, new String[]{"jar"}, true);
            for (File jarFile : jarFiles) {
                String fingerprint = FingerPrintUtil.calculateFileFingerprint(jarFile);
                File targetJarFile = new File(jarDir, fingerprint + ".jar");
                
                
                if (targetJarFile.exists()) {
                    String targetFingerPrint = FingerPrintUtil.calculateFileFingerprint(targetJarFile);
                    if (fingerprint.equals(targetFingerPrint)) {
                        continue;
                    }
                    
                    throw new RuntimeException(targetJarFile.getAbsolutePath() + "已存在，且指纹不匹配，无法覆盖");
                }
                
                FileUtils.copyFile(jarFile, targetJarFile);
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        
    }
    
    private void restoreJarFiles(File warRootDir) {
        List<JarEx> duplicateJars = manifestFile.getDuplicateJars();
        
        if (duplicateJars == null) {
            System.out.println("无重复JAR信息，跳过恢复");
            return;
        }
        
        try {
            for (JarEx jarInfo : duplicateJars) {
                // 验证指纹
                if (jarInfo.getFingerprint() == null || jarInfo.getFingerprint().trim().isEmpty()) {
                    System.err.println("警告: JAR[" + jarInfo.getFileName() + "]缺少指纹，跳过");
                    continue;
                }
                
                // 定位公共JAR
                File jarFile = new File(jarDir, jarInfo.getFingerprint() + ".jar");
                if (!jarFile.exists()) {
                    System.err.println("警告: 公共JAR不存在: " + jarFile.getAbsolutePath());
                    continue;
                }
                
                // 计算目标路径
                String relativeFilePath = jarInfo.getFilePath();
                
                File targetFile = new File(warRootDir, relativeFilePath);
                File parentFile = targetFile.getParentFile();
                
                if (!parentFile.exists()) {
                    parentFile.mkdirs();
                }
                
                FileUtils.copyFile(jarFile, targetFile);
                
                System.out.println("已添加缺失JAR: " + targetFile.getAbsolutePath());
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        
        
    }
    
    /**
     * 严格按原始结构打包
     */
    private static void zipToWarFile(File sourceDir, File warFile) {
        // 确保输出目录存在
        if (warFile.getParentFile() != null && !warFile.getParentFile().exists()) {
            warFile.getParentFile().mkdirs();
        }
        
        try (FileOutputStream fos = new FileOutputStream(warFile);
             ZipOutputStream zos = new ZipOutputStream(fos)) {
            
            // 递归压缩sourceDir目录下的所有文件和文件夹
            addDirectoryToZip(sourceDir, sourceDir, zos);
        } catch (FileNotFoundException e) {
            throw new RuntimeException(e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
    
    /**
     * 递归添加目录到ZIP文件
     */
    private static void addDirectoryToZip(File rootDir, File sourceDir, ZipOutputStream zos) throws IOException {
        File[] files = sourceDir.listFiles();
        if (files == null) {
            return;
        }
        
        for (File file : files) {
            if (file.isDirectory()) {
                // 添加目录条目
                String entryName = getRelativePath(rootDir, file) + "/";
                ZipEntry dirEntry = new ZipEntry(entryName);
                zos.putNextEntry(dirEntry);
                zos.closeEntry();
                
                // 递归处理子目录
                addDirectoryToZip(rootDir, file, zos);
            } else {
                // 添加文件
                String entryName = getRelativePath(rootDir, file);
                ZipEntry fileEntry = new ZipEntry(entryName);
                zos.putNextEntry(fileEntry);
                
                try (InputStream in = Files.newInputStream(file.toPath())) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = in.read(buffer)) != -1) {
                        zos.write(buffer, 0, bytesRead);
                    }
                }
                zos.closeEntry();
            }
        }
    }
    
    /**
     * 获取文件相对于根目录的路径
     */
    private static String getRelativePath(File rootDir, File file) {
        String rootPath = rootDir.getAbsolutePath();
        String filePath = file.getAbsolutePath();
        
        if (filePath.startsWith(rootPath)) {
            String relativePath = filePath.substring(rootPath.length());
            if (relativePath.startsWith(File.separator)) {
                relativePath = relativePath.substring(1);
            }
            return relativePath.replace(File.separator, "/");
        }
        
        return file.getName();
    }
    
}
