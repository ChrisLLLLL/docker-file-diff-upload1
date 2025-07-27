package com.icbc.sd.tmss.docker.diff.model;

public class DockerManifest {

    private String config;

    private String[] repoTags;

    private String[] layers;

    public String getConfig() {
        return config;
    }

    public String[] getRepoTags() {
        return repoTags;
    }

    public String[] getLayers() {
        return layers;
    }

    public void setConfig(String config) {
        this.config = config;
    }

    public void setRepoTags(String[] repoTags) {
        this.repoTags = repoTags;
    }

    public void setLayers(String[] layers) {
        this.layers = layers;
    }

}
