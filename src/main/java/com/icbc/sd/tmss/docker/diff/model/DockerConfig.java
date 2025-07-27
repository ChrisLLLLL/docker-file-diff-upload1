package com.icbc.sd.tmss.docker.diff.model;

import java.util.List;
import java.util.Map;

public class DockerConfig {

    private String created;

    private String architecture;

    private String os;

    private Map<String, Object> config;

    private List<Map<String, Object>> history;

    private Map<String, Object> rootfs;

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

    public Map<String, Object> getConfig() {
        return config;
    }

    public void setConfig(Map<String, Object> config) {
        this.config = config;
    }

    public List<Map<String, Object>> getHistory() {
        return history;
    }

    public void setHistory(List<Map<String, Object>> history) {
        this.history = history;
    }

    public Map<String, Object> getRootfs() {
        return rootfs;
    }

    public void setRootfs(Map<String, Object> rootfs) {
        this.rootfs = rootfs;
    }
}
