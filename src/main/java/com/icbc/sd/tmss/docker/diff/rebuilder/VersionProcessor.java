package com.icbc.sd.tmss.docker.diff.rebuilder;

import com.icbc.sd.tmss.docker.diff.model.ManifestFile;
import org.apache.commons.io.FileUtils;

import java.io.File;
import java.io.IOException;

public class VersionProcessor {
    
    private File workDir;
    private File versionDir;
    
    public VersionProcessor(File workDir) {
        this.workDir = workDir;
        this.versionDir = new File(workDir, "version");
        if (!versionDir.exists()) {
            versionDir.mkdirs();
        }
    }
    
    public void process(ManifestFile manifestFile) {
        try {
            int version = manifestFile.getVersion();
            File versionFile = new File(versionDir, "current_version");
            FileUtils.writeStringToFile(versionFile, String.valueOf(version), "UTF-8");
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
    
}
