package com.icbc.sd.tmss.docker.diff.utils;

import java.io.File;

public class DirectoryUtil {
    
    public static String getRelativePath(File file, File dir) {
        String filePath = file.getAbsolutePath();
        String dirPath = dir.getAbsolutePath();
        if (!filePath.startsWith(dirPath)) {
            throw new IllegalArgumentException("File is not under the specified directory");
        }
        String relativePath = filePath.substring(dirPath.length());
        if (relativePath.startsWith(File.separator)) {
            relativePath = relativePath.substring(1);
        }
        return relativePath.replace(File.separator, "/");
    }
    
}
