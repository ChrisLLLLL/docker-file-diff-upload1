package com.icbc.sd.tmss.docker.diff.model;

import java.util.Map;

public class DockerConfig {

    private String created;

    private String architecture;

    private String os;

    private Map<String, String> config;

    private Map<String, String> history;

    private Map<String, String> rootfs;

    public String getCreated() {
        return created;
    }

    public void setCreated(String created) {
        this.created = created;
    }

    public String getArchitecture() {
        return architecture;
    }

    public void setArchitecture(String architecture) {
        this.architecture = architecture;
    }

    public String getOs() {
        return os;
    }

    public void setOs(String os) {
        this.os = os;
    }

    public Map<String, String> getConfig() {
        return config;
    }

    public void setConfig(Map<String, String> config) {
        this.config = config;
    }

    public Map<String, String> getHistory() {
        return history;
    }

    public void setHistory(Map<String, String> history) {
        this.history = history;
    }

    public Map<String, String> getRootfs() {
        return rootfs;
    }

    public void setRootfs(Map<String, String> rootfs) {
        this.rootfs = rootfs;
    }

    
    
}
