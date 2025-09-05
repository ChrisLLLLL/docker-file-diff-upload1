package com.icbc.sd.tmss.docker.diff.model;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 表示完整的Docker镜像
 */
public class DockerImage {
    private String name;                  // 镜像名称
    private String tag;                   // 镜像标签
    private String id;                    // 镜像ID

    private String tarFileName;           // 镜像tar文件名字

    private File integrationDir;           // 镜像tar文件名字

    private List<DockerLayer> layers;     // 镜像的所有层
    private List<String> repositories;    // 仓库信息
    private Map<String, Object> config;   // 镜像配置

    private File manifestFile;            // manifest文件
    private File configFile;              // 配置文件

    private DockerManifest manifest;      // manifest对象
    private DockerConfig dockerConfig;    // config对象

    public DockerImage() {
        this.layers = new ArrayList<>();
        this.config = new HashMap<>();
        this.repositories = new ArrayList<>();
    }

    // Getters and setters
    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getTag() {
        return tag;
    }

    public void setTag(String tag) {
        this.tag = tag;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public List<DockerLayer> getLayers() {
        return layers;
    }

    public String getTarFileName() {
        return tarFileName;
    }

    public void setTarFileName(String tarFileName) {
        this.tarFileName = tarFileName;
    }

    public File getIntegrationDir() {
        return integrationDir;
    }

    public void setIntegrationDir(File integrationDir) {
        this.integrationDir = integrationDir;
    }

    public void setLayers(List<DockerLayer> layers) {
        this.layers = layers;
    }

    public void addLayer(DockerLayer layer) {
        if (this.layers == null) {
            this.layers = new ArrayList<>();
        }
        this.layers.add(layer);
    }

    public Map<String, Object> getConfig() {
        return config;
    }

    public void setConfig(Map<String, Object> config) {
        this.config = config;
    }

    public List<String> getRepositories() {
        return repositories;
    }

    public void setRepositories(List<String> repositories) {
        this.repositories = repositories;
    }

    public File getManifestFile() {
        return manifestFile;
    }

    public void setManifestFile(File manifestFile) {
        this.manifestFile = manifestFile;
    }

    public File getConfigFile() {
        return configFile;
    }

    public void setConfigFile(File configFile) {
        this.configFile = configFile;
    }

    public DockerManifest getManifest() {
        return manifest;
    }

    public void setManifest(DockerManifest manifest) {
        this.manifest = manifest;
    }

    public DockerConfig getDockerConfig() {
        return dockerConfig;
    }

    public void setDockerConfig(DockerConfig dockerConfig) {
        this.dockerConfig = dockerConfig;
    }

    @Override
    public String toString() {
        return "DockerImage{" + "name='" + name + '\'' + ", tag='" + tag + '\'' + ", id='" + id + '\'' + ", layersCount=" + (layers != null ? layers.size() : 0) + '}';
    }
} 