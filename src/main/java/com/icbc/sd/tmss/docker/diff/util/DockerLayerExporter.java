package com.icbc.sd.tmss.docker.diff.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.icbc.sd.tmss.docker.diff.model.DockerImage;
import com.icbc.sd.tmss.docker.diff.model.DockerLayer;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 导出Docker镜像层到本地目录
 */
public class DockerLayerExporter {
    private static final Logger logger = LoggerFactory.getLogger(DockerLayerExporter.class);
    private static final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    
    private File exportDir;  // 导出目录
    private LayerRecordManager localRecordManager;  // 本地层记录管理器
    private JarRecordManager jarRecordManager;      // JAR文件记录管理器
    
    /**
     * 创建一个新的Docker层导出器
     *
     * @param exportDir 导出目录
     */
    public DockerLayerExporter(File exportDir) {
        this.exportDir = exportDir;
        this.localRecordManager = new LayerRecordManager(exportDir);
        this.jarRecordManager = new JarRecordManager(exportDir);
    }
    
    /**
     * 导出Docker镜像层
     *
     * @param dockerImage 要导出的Docker镜像
     * @return 包含导出信息的目录
     * @throws IOException 如果导出过程中发生IO错误
     */
    public File exportLayers(DockerImage dockerImage) throws IOException {
        logger.info("开始导出Docker镜像: {}", dockerImage.getName() + ":" + dockerImage.getTag());
        
        // 为本次导出创建目录，将镜像名称中的"/"替换为"_"以避免创建多层目录
        String safeName = dockerImage.getName().replace('/', '_');
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        String exportDirName = safeName + "-" + dockerImage.getTag() + "_" + timestamp;
        File currentExportDir = new File(exportDir, exportDirName);
        if (!currentExportDir.exists()) {
            currentExportDir.mkdirs();
        }
        
        // 计算所有层的指纹
        for (DockerLayer layer : dockerImage.getLayers()) {
            if (layer.getFingerprint() == null) {
                layer.calculateFingerprint();
            }
        }
        
        // 确定需要导出的层
        List<DockerLayer> layersToExport = new ArrayList<>();
        
        // 检查每一层是否已经存在于本地记录中
        for (DockerLayer layer : dockerImage.getLayers()) {
            if (!localRecordManager.hasLayer(layer.getId())) {
                // 如果层不在本地记录中，需要导出
                layersToExport.add(layer);
                // 添加到本地记录
                localRecordManager.addLayerRecord(layer);
            }
        }
        
        // 保存更新的本地记录
        localRecordManager.saveRecords();
        
        logger.info("需要导出 {} 个层 (共 {} 个层)", layersToExport.size(), dockerImage.getLayers().size());
        
        // 创建层映射信息，用于服务器端重建
        StringBuilder layerMappingInfo = new StringBuilder();
        layerMappingInfo.append("# 层ID到指纹的映射关系\n");
        layerMappingInfo.append("# 格式: 层ID,指纹\n");
        
        for (DockerLayer layer : dockerImage.getLayers()) {
            layerMappingInfo.append(layer.getId()).append(",").append(layer.getFingerprint()).append("\n");
        }
        
        // 写入层映射文件到导出目录
        File layerMappingFile = new File(exportDir, "layer_mapping.txt");
        FileUtils.writeStringToFile(layerMappingFile, layerMappingInfo.toString(), StandardCharsets.UTF_8);
        
        // 同时写入一份到镜像目录，确保单镜像模式下也能找到
        File layerMappingFileCopy = new File(currentExportDir, "layer_mapping.txt");
        FileUtils.writeStringToFile(layerMappingFileCopy, layerMappingInfo.toString(), StandardCharsets.UTF_8);
        
        // 复制清单和配置文件
        File manifestDest = new File(currentExportDir, "manifest.json");
        FileUtils.copyFile(dockerImage.getManifestFile(), manifestDest);
        
        File configDest = new File(currentExportDir, new File(dockerImage.getConfigFile().getName()).getName());
        FileUtils.copyFile(dockerImage.getConfigFile(), configDest);
        
        // 优化的JAR文件处理：统一管理JAR文件到公共目录
        Map<String, Map<String, String>> allJarFingerprints = new HashMap<>();
        
        // 处理所有层的JAR文件（包括需要导出和已存在的层）
        for (DockerLayer layer : dockerImage.getLayers()) {
            // 分析层中的JAR文件并处理到公共目录
            try {
                Map<String, String> jarFingerprints = jarRecordManager.processLayerJars(layer.getLayerTarFile(), layer.getId());
                if (!jarFingerprints.isEmpty()) {
                    allJarFingerprints.put(layer.getId(), jarFingerprints);
                    logger.info("在层 {} 中处理了 {} 个JAR文件", layer.getId(), jarFingerprints.size());
                }
            } catch (Exception e) {
                logger.warn("处理层 {} 中的JAR文件时出错: {}", layer.getId(), e.getMessage());
            }
        }
        
        // 复制需要导出的层文件
        for (DockerLayer layer : layersToExport) {
            logger.info("导出层: {}", layer.getId());
            
            // 复制层文件到导出目录
            FileUtils.copyDirectory(layer.getLayerFile(), currentExportDir);
        }
        
        // 保存JAR记录
        jarRecordManager.saveRecords();
        
        // 如果找到了JAR文件，创建JAR映射文件
        if (!allJarFingerprints.isEmpty()) {
            StringBuilder jarMappingInfo = new StringBuilder();
            jarMappingInfo.append("# JAR文件到指纹的映射关系\n");
            jarMappingInfo.append("# 格式: 层ID,JAR文件路径,指纹\n");
            jarMappingInfo.append("# 注意: JAR文件已统一存储在公共jar目录中，按指纹去重\n");
            
            for (Map.Entry<String, Map<String, String>> entry : allJarFingerprints.entrySet()) {
                String layerId = entry.getKey();
                Map<String, String> jarFingerprints = entry.getValue();
                
                for (Map.Entry<String, String> jarEntry : jarFingerprints.entrySet()) {
                    String jarPath = jarEntry.getKey();
                    String fingerprint = jarEntry.getValue();
                    
                    jarMappingInfo.append(layerId).append(",")
                            .append(jarPath).append(",")
                            .append(fingerprint).append("\n");
                }
            }
            
            // 写入JAR映射文件到导出目录
            File jarMappingFile = new File(currentExportDir, "jar_mapping.txt");
            FileUtils.writeStringToFile(jarMappingFile, jarMappingInfo.toString(), StandardCharsets.UTF_8);
            
            // 写入JAR映射文件到主目录，用于全局引用
            File globalJarMappingFile = new File(exportDir, "jar_mapping.txt");
            FileUtils.writeStringToFile(globalJarMappingFile, jarMappingInfo.toString(), StandardCharsets.UTF_8);
            
            logger.info("创建了JAR映射文件，包含 {} 个层中的JAR文件，已统一存储到公共jar目录", allJarFingerprints.size());
        }
        
        // 创建导出信息文件
        String exportInfo = String.format(
                "{\n  \"imageName\": \"%s\",\n  \"imageTag\": \"%s\",\n  \"imageId\": \"%s\",\n" +
                        "  \"exportTime\": \"%s\",\n  \"totalLayers\": %d,\n  \"exportedLayers\": %d\n}",
                dockerImage.getName(),
                dockerImage.getTag(),
                dockerImage.getId(),
                new Date().toString(),
                dockerImage.getLayers().size(),
                layersToExport.size()
        );
        
        File exportInfoFile = new File(currentExportDir, "export_info.json");
        FileUtils.writeStringToFile(exportInfoFile, exportInfo, StandardCharsets.UTF_8);
        
        // 生成合并脚本
        generateMergeScript(currentExportDir, dockerImage);
        
        // 创建本地记录文件的副本，用于服务器端
        File localRecordCopy = new File(currentExportDir, "local_layers.json");
        FileUtils.copyFile(localRecordManager.getRecordFile(), localRecordCopy);
        
        // 创建JAR版本记录
        try {
            int jarVersion = jarRecordManager.createNewVersion(dockerImage, allJarFingerprints);
            logger.info("创建了JAR版本 {} 用于镜像 {}", jarVersion, dockerImage.getName() + ":" + dockerImage.getTag());
        } catch (Exception e) {
            logger.warn("创建JAR版本时出错: {}", e.getMessage());
        }
        
        logger.info("Docker镜像层导出完成，保存在: {}", currentExportDir.getAbsolutePath());
        return currentExportDir;
    }
    
    /**
     * 导出多个Docker镜像层
     *
     * @param dockerImages 要导出的Docker镜像列表
     * @return 包含导出信息的目录
     * @throws IOException 如果导出过程中发生IO错误
     */
    public File exportMultipleImages(List<DockerImage> dockerImages) throws IOException {
        if (dockerImages == null || dockerImages.isEmpty()) {
            throw new IllegalArgumentException("镜像列表不能为空");
        }
        
        // 为本次导出创建目录
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        String exportDirName = "multi-images_" + timestamp;
        File currentExportDir = new File(exportDir, exportDirName);
        if (!currentExportDir.exists()) {
            currentExportDir.mkdirs();
        }
        
        // 记录所有需要导出的层
        List<DockerLayer> allLayersToExport = new ArrayList<>();
        
        // 处理每个镜像
        for (DockerImage dockerImage : dockerImages) {
            logger.info("处理镜像: {}", dockerImage.getName() + ":" + dockerImage.getTag());
            
            // 计算所有层的指纹
            for (DockerLayer layer : dockerImage.getLayers()) {
                if (layer.getFingerprint() == null) {
                    layer.calculateFingerprint();
                }
            }
            
            // 检查每一层是否已经存在于本地记录中
            for (DockerLayer layer : dockerImage.getLayers()) {
                if (!localRecordManager.hasLayer(layer.getFingerprint())) {
                    // 如果层不在本地记录中，需要导出
                    allLayersToExport.add(layer);
                    // 添加到本地记录
                    localRecordManager.addLayerRecord(layer);
                }
            }
        }
        
        // 保存更新的本地记录
        localRecordManager.saveRecords();
        
        logger.info("需要导出 {} 个层", allLayersToExport.size());
        
        // 创建层映射信息，用于服务器端重建
        StringBuilder layerMappingInfo = new StringBuilder();
        layerMappingInfo.append("# 层ID到指纹的映射关系\n");
        layerMappingInfo.append("# 格式: 层ID,指纹\n");
        
        for (DockerImage dockerImage : dockerImages) {
            for (DockerLayer layer : dockerImage.getLayers()) {
                layerMappingInfo.append(layer.getId()).append(",").append(layer.getFingerprint()).append("\n");
            }
        }
        
        // 写入层映射文件到主目录
        File layerMappingFile = new File(currentExportDir, "layer_mapping.txt");
        FileUtils.writeStringToFile(layerMappingFile, layerMappingInfo.toString(), StandardCharsets.UTF_8);
        
        // 处理所有镜像的JAR文件
        Map<String, Map<String, Map<String, String>>> allImageJarFingerprints = new HashMap<>();
        for (DockerImage dockerImage : dockerImages) {
            Map<String, Map<String, String>> imageJarFingerprints = new HashMap<>();
            
            // 处理每个镜像的每一层
            for (DockerLayer layer : dockerImage.getLayers()) {
                try {
                    Map<String, String> jarFingerprints = jarRecordManager.processLayerJars(layer.getLayerTarFile(), layer.getId());
                    if (!jarFingerprints.isEmpty()) {
                        imageJarFingerprints.put(layer.getId(), jarFingerprints);
                        logger.info("在镜像 {} 的层 {} 中处理了 {} 个JAR文件", 
                                dockerImage.getName() + ":" + dockerImage.getTag(), layer.getId(), jarFingerprints.size());
                    }
                } catch (Exception e) {
                    logger.warn("处理镜像 {} 的层 {} 中的JAR文件时出错: {}", 
                            dockerImage.getName() + ":" + dockerImage.getTag(), layer.getId(), e.getMessage());
                }
            }
            
            if (!imageJarFingerprints.isEmpty()) {
                allImageJarFingerprints.put(dockerImage.getName() + ":" + dockerImage.getTag(), imageJarFingerprints);
            }
        }
        
        // 保存JAR记录
        jarRecordManager.saveRecords();
        
        // 创建全局JAR映射文件
        if (!allImageJarFingerprints.isEmpty()) {
            StringBuilder globalJarMappingInfo = new StringBuilder();
            globalJarMappingInfo.append("# 多镜像JAR文件到指纹的映射关系\n");
            globalJarMappingInfo.append("# 格式: 镜像名:标签,层ID,JAR文件路径,指纹\n");
            globalJarMappingInfo.append("# 注意: JAR文件已统一存储在公共jar目录中，按指纹去重\n");
            
            for (Map.Entry<String, Map<String, Map<String, String>>> imageEntry : allImageJarFingerprints.entrySet()) {
                String imageName = imageEntry.getKey();
                Map<String, Map<String, String>> imageJarFingerprints = imageEntry.getValue();
                
                for (Map.Entry<String, Map<String, String>> layerEntry : imageJarFingerprints.entrySet()) {
                    String layerId = layerEntry.getKey();
                    Map<String, String> jarFingerprints = layerEntry.getValue();
                    
                    for (Map.Entry<String, String> jarEntry : jarFingerprints.entrySet()) {
                        String jarPath = jarEntry.getKey();
                        String fingerprint = jarEntry.getValue();
                        
                        globalJarMappingInfo.append(imageName).append(",")
                                .append(layerId).append(",")
                                .append(jarPath).append(",")
                                .append(fingerprint).append("\n");
                    }
                }
            }
            
            // 写入全局JAR映射文件
            File globalJarMappingFile = new File(currentExportDir, "jar_mapping.txt");
            FileUtils.writeStringToFile(globalJarMappingFile, globalJarMappingInfo.toString(), StandardCharsets.UTF_8);
            
            logger.info("创建了全局JAR映射文件，包含 {} 个镜像的JAR文件", allImageJarFingerprints.size());
        }
        
        // 复制所有镜像的清单和配置文件
        for (int i = 0; i < dockerImages.size(); i++) {
            DockerImage dockerImage = dockerImages.get(i);
            String safeName = dockerImage.getName().replace('/', '_');
            
            // 创建镜像目录
            File imageDir = new File(currentExportDir, safeName + "-" + dockerImage.getTag());
            if (!imageDir.exists()) {
                imageDir.mkdirs();
            }
            
            // 复制清单和配置文件
            File manifestDest = new File(imageDir, "manifest.json");
            FileUtils.copyFile(dockerImage.getManifestFile(), manifestDest);
            
            File configDest = new File(imageDir, new File(dockerImage.getConfigFile().getName()).getName());
            FileUtils.copyFile(dockerImage.getConfigFile(), configDest);
            
            // 为每个镜像目录创建一个layer_mapping.txt的副本
            File layerMappingCopy = new File(imageDir, "layer_mapping.txt");
            FileUtils.copyFile(layerMappingFile, layerMappingCopy);
            
            // 为每个镜像创建专用的JAR映射文件
            String imageKey = dockerImage.getName() + ":" + dockerImage.getTag();
            if (allImageJarFingerprints.containsKey(imageKey)) {
                Map<String, Map<String, String>> imageJarFingerprints = allImageJarFingerprints.get(imageKey);
                
                StringBuilder imageJarMappingInfo = new StringBuilder();
                imageJarMappingInfo.append("# JAR文件到指纹的映射关系 - ").append(imageKey).append("\n");
                imageJarMappingInfo.append("# 格式: 层ID,JAR文件路径,指纹\n");
                imageJarMappingInfo.append("# 注意: JAR文件已统一存储在公共jar目录中，按指纹去重\n");
                
                for (Map.Entry<String, Map<String, String>> layerEntry : imageJarFingerprints.entrySet()) {
                    String layerId = layerEntry.getKey();
                    Map<String, String> jarFingerprints = layerEntry.getValue();
                    
                    for (Map.Entry<String, String> jarEntry : jarFingerprints.entrySet()) {
                        String jarPath = jarEntry.getKey();
                        String fingerprint = jarEntry.getValue();
                        
                        imageJarMappingInfo.append(layerId).append(",")
                                .append(jarPath).append(",")
                                .append(fingerprint).append("\n");
                    }
                }
                
                // 写入镜像专用的JAR映射文件
                File imageJarMappingFile = new File(imageDir, "jar_mapping.txt");
                FileUtils.writeStringToFile(imageJarMappingFile, imageJarMappingInfo.toString(), StandardCharsets.UTF_8);
                
                logger.info("为镜像 {} 创建了专用JAR映射文件", imageKey);
            }
            
            // 创建导出信息文件
            String exportInfo = String.format(
                    "{\n  \"imageName\": \"%s\",\n  \"imageTag\": \"%s\",\n  \"imageId\": \"%s\",\n" +
                            "  \"exportTime\": \"%s\",\n  \"totalLayers\": %d\n}",
                    dockerImage.getName(),
                    dockerImage.getTag(),
                    dockerImage.getId(),
                    new Date().toString(),
                    dockerImage.getLayers().size()
            );
            
            File exportInfoFile = new File(imageDir, "export_info.json");
            FileUtils.writeStringToFile(exportInfoFile, exportInfo, StandardCharsets.UTF_8);
            
            // 为每个镜像生成合并脚本
            generateMergeScript(imageDir, dockerImage);
        }
        
        // 创建layers目录
        File layersDir = new File(currentExportDir, "layers");
        if (!layersDir.exists()) {
            layersDir.mkdirs();
        }
        
        // 复制需要导出的层
        for (DockerLayer layer : allLayersToExport) {
            logger.info("导出层: {}", layer.getId());
            
            // 创建层目录
            File layerDir = new File(layersDir, layer.getId());
            if (!layerDir.exists()) {
                layerDir.mkdirs();
            }
            
            // 复制层文件
            File layerDest = new File(layerDir, "layer.tar");
            FileUtils.copyFile(layer.getLayerTarFile(), layerDest);
            
            // 创建层信息文件
            String layerInfo = String.format(
                    "{\n  \"id\": \"%s\",\n  \"parent\": \"%s\",\n  \"size\": %d,\n  \"fingerprint\": \"%s\"\n}",
                    layer.getId(),
                    layer.getParentId() != null ? layer.getParentId() : "",
                    layer.getSize(),
                    layer.getFingerprint()
            );
            
            File layerInfoFile = new File(layerDir, "info.json");
            FileUtils.writeStringToFile(layerInfoFile, layerInfo, StandardCharsets.UTF_8);
        }
        
        // 创建本地记录文件的副本，用于服务器端
        File localRecordCopy = new File(currentExportDir, "local_layers.json");
        FileUtils.copyFile(localRecordManager.getRecordFile(), localRecordCopy);
        
        // 生成多镜像合并脚本
        generateMultiMergeScript(currentExportDir, dockerImages);
        
        // 为每个镜像创建JAR版本记录
        for (DockerImage dockerImage : dockerImages) {
            try {
                String imageKey = dockerImage.getName() + ":" + dockerImage.getTag();
                if (allImageJarFingerprints.containsKey(imageKey)) {
                    Map<String, Map<String, String>> imageJarMap = allImageJarFingerprints.get(imageKey);
                    int jarVersion = jarRecordManager.createNewVersion(dockerImage, imageJarMap);
                    logger.info("创建了JAR版本 {} 用于镜像 {}", jarVersion, imageKey);
                }
            } catch (Exception e) {
                logger.warn("为镜像 {} 创建JAR版本时出错: {}", dockerImage.getName() + ":" + dockerImage.getTag(), e.getMessage());
            }
        }
        
        logger.info("多个Docker镜像层导出完成，保存在: {}", currentExportDir.getAbsolutePath());
        return currentExportDir;
    }
    
    /**
     * 生成服务器端使用的合并脚本
     */
    private void generateMergeScript(File exportDir, DockerImage dockerImage) throws IOException {
        StringBuilder scriptContent = new StringBuilder();
        scriptContent.append("#!/bin/bash\n\n");
        scriptContent.append("# 自动生成的Docker镜像合并脚本\n");
        scriptContent.append("# 镜像名称: ").append(dockerImage.getName()).append(":").append(dockerImage.getTag()).append("\n\n");
        
        scriptContent.append("IMAGE_DIR=\"$(cd \"$(dirname \"$0\")\" && pwd)\"\n");  // 使用绝对路径
        scriptContent.append("MANIFEST_FILE=\"$IMAGE_DIR/manifest.json\"\n");
        scriptContent.append("CONFIG_FILE=\"$IMAGE_DIR/").append(new File(dockerImage.getConfigFile().getName()).getName()).append("\"\n");
        
        // 检查当前目录是否有layer_mapping.txt文件，如果有就使用当前目录的
        scriptContent.append("if [ -f \"$IMAGE_DIR/layer_mapping.txt\" ]; then\n");
        scriptContent.append("    LAYER_MAPPING=\"$IMAGE_DIR/layer_mapping.txt\"\n");
        scriptContent.append("else\n");
        scriptContent.append("    # 尝试在父目录查找\n");
        scriptContent.append("    LAYER_MAPPING=\"$(dirname \"$IMAGE_DIR\")/layer_mapping.txt\"\n");
        scriptContent.append("fi\n\n");
        
        // 检查当前目录是否有jar_mapping.txt文件，如果有就使用当前目录的
        scriptContent.append("if [ -f \"$IMAGE_DIR/jar_mapping.txt\" ]; then\n");
        scriptContent.append("    JAR_MAPPING=\"$IMAGE_DIR/jar_mapping.txt\"\n");
        scriptContent.append("else\n");
        scriptContent.append("    # 尝试在父目录查找\n");
        scriptContent.append("    JAR_MAPPING=\"$(dirname \"$IMAGE_DIR\")/jar_mapping.txt\"\n");
        scriptContent.append("fi\n\n");
        
        // 检查当前目录是否有local_layers.json文件，如果有就使用当前目录的
        scriptContent.append("if [ -f \"$IMAGE_DIR/local_layers.json\" ]; then\n");
        scriptContent.append("    LOCAL_RECORD_FILE=\"$IMAGE_DIR/local_layers.json\"\n");
        scriptContent.append("else\n");
        scriptContent.append("    # 尝试在父目录查找\n");
        scriptContent.append("    LOCAL_RECORD_FILE=\"$(dirname \"$IMAGE_DIR\")/local_layers.json\"\n");
        scriptContent.append("fi\n\n");
        
        scriptContent.append("LAYERS_DIR=\"$1\"\n\n");
        
        // 检查layer_mapping.txt文件是否存在
        scriptContent.append("if [ ! -f \"$LAYER_MAPPING\" ]; then\n");
        scriptContent.append("    echo \"错误: 找不到层映射文件: $LAYER_MAPPING\"\n");
        scriptContent.append("    echo \"请确保layer_mapping.txt文件存在于当前目录或父目录\"\n");
        scriptContent.append("    exit 1\n");
        scriptContent.append("fi\n\n");
        
        scriptContent.append("if [ -z \"$LAYERS_DIR\" ]; then\n");
        scriptContent.append("    # 如果未提供层目录，首先尝试使用当前目录下的layers目录\n");
        scriptContent.append("    if [ -d \"$IMAGE_DIR/layers\" ]; then\n");
        scriptContent.append("        LAYERS_DIR=\"$IMAGE_DIR/layers\"\n");
        scriptContent.append("    # 然后尝试使用父目录下的layers目录\n");
        scriptContent.append("    elif [ -d \"$(dirname \"$IMAGE_DIR\")/layers\" ]; then\n");
        scriptContent.append("        LAYERS_DIR=\"$(dirname \"$IMAGE_DIR\")/layers\"\n");
        scriptContent.append("    # 然后尝试使用历史层目录\n");
        scriptContent.append("    elif [ -d \"$IMAGE_DIR/history_layers\" ]; then\n");
        scriptContent.append("        LAYERS_DIR=\"$IMAGE_DIR/history_layers\"\n");
        scriptContent.append("    elif [ -d \"$(dirname \"$IMAGE_DIR\")/history_layers\" ]; then\n");
        scriptContent.append("        LAYERS_DIR=\"$(dirname \"$IMAGE_DIR\")/history_layers\"\n");
        scriptContent.append("    # 最后尝试使用当前目录\n");
        scriptContent.append("    else\n");
        scriptContent.append("        LAYERS_DIR=\"$IMAGE_DIR\"\n");
        scriptContent.append("    fi\n");
        scriptContent.append("    echo \"未提供层目录，使用默认目录: $LAYERS_DIR\"\n");
        scriptContent.append("fi\n\n");
        
        // 添加JAR文件优化函数
        scriptContent.append("# 查找并优化JAR文件\n");
        scriptContent.append("optimize_jars() {\n");
        scriptContent.append("    if [ ! -f \"$JAR_MAPPING\" ]; then\n");
        scriptContent.append("        echo \"没有找到JAR映射文件，跳过JAR优化\"\n");
        scriptContent.append("        return\n");
        scriptContent.append("    fi\n");
        scriptContent.append("    \n");
        scriptContent.append("    echo \"开始优化JAR文件...\"\n");
        scriptContent.append("    \n");
        scriptContent.append("    # 创建JAR缓存目录\n");
        scriptContent.append("    JAR_CACHE_DIR=\"$(dirname \"$IMAGE_DIR\")/jar_cache\"\n");
        scriptContent.append("    mkdir -p \"$JAR_CACHE_DIR\"\n");
        scriptContent.append("    \n");
        scriptContent.append("    # 读取JAR映射文件\n");
        scriptContent.append("    while IFS=, read -r layer_id jar_path fingerprint || [ -n \"$layer_id\" ]; do\n");
        scriptContent.append("        # 跳过注释行\n");
        scriptContent.append("        [[ $layer_id =~ ^#.*$ ]] && continue\n");
        scriptContent.append("        \n");
        scriptContent.append("        # 检查是否是当前镜像的层\n");
        scriptContent.append("        if ! grep -q \"$layer_id\" \"$MANIFEST_FILE\"; then\n");
        scriptContent.append("            continue\n");
        scriptContent.append("        fi\n");
        scriptContent.append("        \n");
        scriptContent.append("        # 提取JAR文件名\n");
        scriptContent.append("        jar_name=$(basename \"$jar_path\" | cut -d' ' -f1)\n");
        scriptContent.append("        \n");
        scriptContent.append("        # 检查JAR缓存中是否已有此JAR文件\n");
        scriptContent.append("        cache_file=\"$JAR_CACHE_DIR/${fingerprint}_${jar_name}\"\n");
        scriptContent.append("        if [ -f \"$cache_file\" ]; then\n");
        scriptContent.append("            echo \"  使用缓存的JAR文件: $jar_name\"\n");
        scriptContent.append("            \n");
        scriptContent.append("            # 检查层目录是否存在于临时目录中\n");
        scriptContent.append("            layer_dir=\"$TEMP_DIR/$layer_id\"\n");
        scriptContent.append("            if [ -d \"$layer_dir\" ]; then\n");
        scriptContent.append("                # 提取JAR文件的目录路径\n");
        scriptContent.append("                jar_dir=$(dirname \"$jar_path\" | cut -d' ' -f1)\n");
        scriptContent.append("                \n");
        scriptContent.append("                # 创建目录结构\n");
        scriptContent.append("                mkdir -p \"$layer_dir/$jar_dir\"\n");
        scriptContent.append("                \n");
        scriptContent.append("                # 复制缓存的JAR文件\n");
        scriptContent.append("                cp \"$cache_file\" \"$layer_dir/$jar_dir/$jar_name\"\n");
        scriptContent.append("            fi\n");
        scriptContent.append("        fi\n");
        scriptContent.append("    done < \"$JAR_MAPPING\"\n");
        scriptContent.append("    \n");
        scriptContent.append("    echo \"JAR文件优化完成\"\n");
        scriptContent.append("}\n\n");
        
        scriptContent.append("echo \"开始合并Docker镜像层...\"\n\n");
        
        // 创建临时目录
        scriptContent.append("TEMP_DIR=$(mktemp -d)\n");
        scriptContent.append("trap \"rm -rf $TEMP_DIR\" EXIT\n\n");
        
        // 复制manifest和config文件
        scriptContent.append("cp \"$MANIFEST_FILE\" \"$TEMP_DIR/manifest.json\"\n");
        scriptContent.append("cp \"$CONFIG_FILE\" \"$TEMP_DIR/$(basename \"$CONFIG_FILE\")\"\n\n");
        
        // 读取层映射并处理每一层
        scriptContent.append("# 处理每一层\n");
        scriptContent.append("while IFS=, read -r layer_id fingerprint || [ -n \"$layer_id\" ]; do\n");
        scriptContent.append("    # 跳过注释行\n");
        scriptContent.append("    [[ $layer_id =~ ^#.*$ ]] && continue\n\n");
        
        scriptContent.append("    # 检查是否是当前镜像的层\n");
        scriptContent.append("    if ! grep -q \"$layer_id\" \"$MANIFEST_FILE\"; then\n");
        scriptContent.append("        continue\n");
        scriptContent.append("    fi\n\n");
        
        scriptContent.append("    echo \"处理层: $layer_id\"\n");
        
        // 首先检查当前目录中是否有此层
        scriptContent.append("    # 首先检查当前目录中是否有此层\n");
        scriptContent.append("    if [ -d \"$IMAGE_DIR/$layer_id\" ] && [ -f \"$IMAGE_DIR/$layer_id/layer.tar\" ]; then\n");
        scriptContent.append("        # 使用当前目录中的层文件\n");
        scriptContent.append("        mkdir -p \"$TEMP_DIR/$layer_id\"\n");
        scriptContent.append("        cp \"$IMAGE_DIR/$layer_id/layer.tar\" \"$TEMP_DIR/$layer_id/layer.tar\"\n");
        scriptContent.append("        echo \"  使用当前目录中的层文件\"\n");
        scriptContent.append("    # 然后检查layers目录中是否有此层\n");
        scriptContent.append("    elif [ -d \"$LAYERS_DIR/$layer_id\" ] && [ -f \"$LAYERS_DIR/$layer_id/layer.tar\" ]; then\n");
        scriptContent.append("        # 使用layers目录中的层文件\n");
        scriptContent.append("        mkdir -p \"$TEMP_DIR/$layer_id\"\n");
        scriptContent.append("        cp \"$LAYERS_DIR/$layer_id/layer.tar\" \"$TEMP_DIR/$layer_id/layer.tar\"\n");
        scriptContent.append("        echo \"  使用layers目录中的层文件\"\n");
        scriptContent.append("    else\n");
        scriptContent.append("        # 在其他目录中搜索指纹对应的层\n");
        scriptContent.append("        FOUND=0\n");
        scriptContent.append("        # 检查是否有本地记录文件\n");
        scriptContent.append("        if [ -f \"$LOCAL_RECORD_FILE\" ]; then\n");
        scriptContent.append("            # 从本地记录中查找指纹对应的层ID\n");
        scriptContent.append("            echo \"  在本地记录中查找指纹: $fingerprint\"\n");
        scriptContent.append("            # 搜索服务器上可能存在的层目录\n");
        scriptContent.append("            # 首先检查当前目录的父目录\n");
        scriptContent.append("            PARENT_DIR=\"$(dirname \"$IMAGE_DIR\")\"\n");
        scriptContent.append("            # 检查父目录中是否有layers目录\n");
        scriptContent.append("            if [ -d \"$PARENT_DIR/layers\" ]; then\n");
        scriptContent.append("                echo \"  检查父目录的layers目录\"\n");
        scriptContent.append("                # 遍历layers目录中的所有层\n");
        scriptContent.append("                for layer_dir in \"$PARENT_DIR/layers\"/*; do\n");
        scriptContent.append("                    if [ -d \"$layer_dir\" ] && [ -f \"$layer_dir/info.json\" ]; then\n");
        scriptContent.append("                        # 检查info.json中是否包含当前指纹\n");
        scriptContent.append("                        if grep -q \"$fingerprint\" \"$layer_dir/info.json\"; then\n");
        scriptContent.append("                            echo \"  找到匹配的层: $(basename \"$layer_dir\")\"\n");
        scriptContent.append("                            mkdir -p \"$TEMP_DIR/$layer_id\"\n");
        scriptContent.append("                            cp \"$layer_dir/layer.tar\" \"$TEMP_DIR/$layer_id/layer.tar\"\n");
        scriptContent.append("                            FOUND=1\n");
        scriptContent.append("                            break\n");
        scriptContent.append("                        fi\n");
        scriptContent.append("                    fi\n");
        scriptContent.append("                done\n");
        scriptContent.append("            fi\n");
        scriptContent.append("            \n");
        scriptContent.append("            # 如果在父目录中没有找到，检查其他可能的位置\n");
        scriptContent.append("            if [ $FOUND -eq 0 ]; then\n");
        scriptContent.append("                # 检查上一级目录中的其他镜像目录\n");
        scriptContent.append("                echo \"  检查其他镜像目录\"\n");
        scriptContent.append("                for img_dir in \"$PARENT_DIR\"/*; do\n");
        scriptContent.append("                    if [ -d \"$img_dir\" ] && [ \"$img_dir\" != \"$IMAGE_DIR\" ]; then\n");
        scriptContent.append("                        # 检查镜像目录中的层\n");
        scriptContent.append("                        for layer_dir in \"$img_dir\"/*; do\n");
        scriptContent.append("                            if [ -d \"$layer_dir\" ] && [ -f \"$layer_dir/info.json\" ]; then\n");
        scriptContent.append("                                if grep -q \"$fingerprint\" \"$layer_dir/info.json\"; then\n");
        scriptContent.append("                                    echo \"  在目录 $img_dir 中找到匹配的层: $(basename \"$layer_dir\")\"\n");
        scriptContent.append("                                    mkdir -p \"$TEMP_DIR/$layer_id\"\n");
        scriptContent.append("                                    cp \"$layer_dir/layer.tar\" \"$TEMP_DIR/$layer_id/layer.tar\"\n");
        scriptContent.append("                                    FOUND=1\n");
        scriptContent.append("                                    break 2\n");
        scriptContent.append("                                fi\n");
        scriptContent.append("                            fi\n");
        scriptContent.append("                        done\n");
        scriptContent.append("                        \n");
        scriptContent.append("                        # 检查镜像目录中的layers子目录\n");
        scriptContent.append("                        if [ $FOUND -eq 0 ] && [ -d \"$img_dir/layers\" ]; then\n");
        scriptContent.append("                            for layer_dir in \"$img_dir/layers\"/*; do\n");
        scriptContent.append("                                if [ -d \"$layer_dir\" ] && [ -f \"$layer_dir/info.json\" ]; then\n");
        scriptContent.append("                                    if grep -q \"$fingerprint\" \"$layer_dir/info.json\"; then\n");
        scriptContent.append("                                        echo \"  在目录 $img_dir/layers 中找到匹配的层: $(basename \"$layer_dir\")\"\n");
        scriptContent.append("                                        mkdir -p \"$TEMP_DIR/$layer_id\"\n");
        scriptContent.append("                                        cp \"$layer_dir/layer.tar\" \"$TEMP_DIR/$layer_id/layer.tar\"\n");
        scriptContent.append("                                        FOUND=1\n");
        scriptContent.append("                                        break 2\n");
        scriptContent.append("                                    fi\n");
        scriptContent.append("                                fi\n");
        scriptContent.append("                            done\n");
        scriptContent.append("                        fi\n");
        scriptContent.append("                    fi\n");
        scriptContent.append("                done\n");
        scriptContent.append("            fi\n");
        scriptContent.append("            \n");
        scriptContent.append("            # 如果仍然没有找到，尝试在更广泛的范围内搜索\n");
        scriptContent.append("            if [ $FOUND -eq 0 ]; then\n");
        scriptContent.append("                echo \"  在更广泛的范围内搜索层文件\"\n");
        scriptContent.append("                # 检查上上级目录\n");
        scriptContent.append("                GRANDPARENT_DIR=\"$(dirname \"$PARENT_DIR\")\"\n");
        scriptContent.append("                # 在上上级目录中搜索\n");
        scriptContent.append("                for dir in \"$GRANDPARENT_DIR\"/*; do\n");
        scriptContent.append("                    if [ -d \"$dir\" ] && [ \"$dir\" != \"$PARENT_DIR\" ]; then\n");
        scriptContent.append("                        # 检查是否有layers目录\n");
        scriptContent.append("                        if [ -d \"$dir/layers\" ]; then\n");
        scriptContent.append("                            for layer_dir in \"$dir/layers\"/*; do\n");
        scriptContent.append("                                if [ -d \"$layer_dir\" ] && [ -f \"$layer_dir/info.json\" ]; then\n");
        scriptContent.append("                                    if grep -q \"$fingerprint\" \"$layer_dir/info.json\"; then\n");
        scriptContent.append("                                        echo \"  在目录 $dir/layers 中找到匹配的层: $(basename \"$layer_dir\")\"\n");
        scriptContent.append("                                        mkdir -p \"$TEMP_DIR/$layer_id\"\n");
        scriptContent.append("                                        cp \"$layer_dir/layer.tar\" \"$TEMP_DIR/$layer_id/layer.tar\"\n");
        scriptContent.append("                                        FOUND=1\n");
        scriptContent.append("                                        break 2\n");
        scriptContent.append("                                    fi\n");
        scriptContent.append("                                fi\n");
        scriptContent.append("                            done\n");
        scriptContent.append("                        fi\n");
        scriptContent.append("                        \n");
        scriptContent.append("                        # 检查子目录中的镜像目录\n");
        scriptContent.append("                        for img_dir in \"$dir\"/*; do\n");
        scriptContent.append("                            if [ -d \"$img_dir\" ] && [ -d \"$img_dir/layers\" ]; then\n");
        scriptContent.append("                                for layer_dir in \"$img_dir/layers\"/*; do\n");
        scriptContent.append("                                    if [ -d \"$layer_dir\" ] && [ -f \"$layer_dir/info.json\" ]; then\n");
        scriptContent.append("                                        if grep -q \"$fingerprint\" \"$layer_dir/info.json\"; then\n");
        scriptContent.append("                                            echo \"  在目录 $img_dir/layers 中找到匹配的层: $(basename \"$layer_dir\")\"\n");
        scriptContent.append("                                            mkdir -p \"$TEMP_DIR/$layer_id\"\n");
        scriptContent.append("                                            cp \"$layer_dir/layer.tar\" \"$TEMP_DIR/$layer_id/layer.tar\"\n");
        scriptContent.append("                                            FOUND=1\n");
        scriptContent.append("                                            break 3\n");
        scriptContent.append("                                        fi\n");
        scriptContent.append("                                    fi\n");
        scriptContent.append("                                done\n");
        scriptContent.append("                            fi\n");
        scriptContent.append("                        done\n");
        scriptContent.append("                    fi\n");
        scriptContent.append("                done\n");
        scriptContent.append("            fi\n");
        scriptContent.append("            \n");
        scriptContent.append("            # 如果仍然没有找到，尝试根据层ID直接查找\n");
        scriptContent.append("            if [ $FOUND -eq 0 ]; then\n");
        scriptContent.append("                echo \"  尝试根据层ID直接查找\"\n");
        scriptContent.append("                # 在当前目录的父目录中查找\n");
        scriptContent.append("                PARENT_DIR=\"$(dirname \"$IMAGE_DIR\")\"\n");
        scriptContent.append("                # 递归查找所有可能的层目录\n");
        scriptContent.append("                find \"$PARENT_DIR\" -type d -name \"$layer_id\" 2>/dev/null | while read dir; do\n");
        scriptContent.append("                    if [ -f \"$dir/layer.tar\" ]; then\n");
        scriptContent.append("                        echo \"  找到层文件: $dir/layer.tar\"\n");
        scriptContent.append("                        mkdir -p \"$TEMP_DIR/$layer_id\"\n");
        scriptContent.append("                        cp \"$dir/layer.tar\" \"$TEMP_DIR/$layer_id/layer.tar\"\n");
        scriptContent.append("                        FOUND=1\n");
        scriptContent.append("                        break\n");
        scriptContent.append("                    fi\n");
        scriptContent.append("                done\n");
        scriptContent.append("            fi\n");
        scriptContent.append("        fi\n");
        scriptContent.append("        \n");
        scriptContent.append("        if [ $FOUND -eq 0 ]; then\n");
        scriptContent.append("            echo \"错误: 找不到层 $layer_id 的文件，指纹: $fingerprint\"\n");
        scriptContent.append("            echo \"请确保之前上传的层文件仍然存在于服务器上\"\n");
        scriptContent.append("            exit 1\n");
        scriptContent.append("        fi\n");
        scriptContent.append("    fi\n");
        scriptContent.append("done < \"$LAYER_MAPPING\"\n\n");
        
        // 优化JAR文件
        scriptContent.append("# 优化JAR文件\n");
        scriptContent.append("optimize_jars\n\n");
        
        // 创建镜像名称安全版本（替换/为_）
        scriptContent.append("# 创建镜像名称安全版本\n");
        scriptContent.append("IMAGE_NAME=\"").append(dockerImage.getName().replace('/', '_')).append("\"\n");
        scriptContent.append("IMAGE_TAG=\"").append(dockerImage.getTag()).append("\"\n");
        scriptContent.append("OUTPUT_FILE=\"$IMAGE_DIR/${IMAGE_NAME}-${IMAGE_TAG}.tar\"\n\n");
        
        // 创建tar文件
        scriptContent.append("echo \"创建最终的tar文件: $OUTPUT_FILE\"\n");
        scriptContent.append("cd \"$TEMP_DIR\" && tar -cf \"$OUTPUT_FILE\" .\n\n");
        
        scriptContent.append("if [ $? -eq 0 ]; then\n");
        scriptContent.append("    echo \"Docker镜像合并成功: $OUTPUT_FILE\"\n");
        scriptContent.append("    echo \"可以使用以下命令加载镜像:\"\n");
        scriptContent.append("    echo \"docker load -i \\\"$OUTPUT_FILE\\\"\"\n");
        scriptContent.append("else\n");
        scriptContent.append("    echo \"错误: 创建tar文件失败\"\n");
        scriptContent.append("    exit 1\n");
        scriptContent.append("fi\n");
        
        // 写入脚本文件
        File scriptFile = new File(exportDir, "merge-image.sh");
        FileUtils.writeStringToFile(scriptFile, scriptContent.toString(), StandardCharsets.UTF_8);
        
        // 设置脚本可执行权限
        scriptFile.setExecutable(true);
        
        // 为单镜像模式复制layer_mapping.txt和local_layers.json到当前目录
        if (exportDir.getName().contains(dockerImage.getName().replace('/', '_'))) {
            // 这是单镜像模式，需要复制文件到当前目录
            File layerMappingFile = new File(exportDir.getParentFile(), "layer_mapping.txt");
            if (layerMappingFile.exists()) {
                FileUtils.copyFile(layerMappingFile, new File(exportDir, "layer_mapping.txt"));
            }
            
            File localRecordFile = new File(exportDir.getParentFile(), "local_layers.json");
            if (localRecordFile.exists()) {
                FileUtils.copyFile(localRecordFile, new File(exportDir, "local_layers.json"));
            }
        }
    }
    
    /**
     * 生成多镜像合并脚本
     */
    private void generateMultiMergeScript(File exportDir, List<DockerImage> dockerImages) throws IOException {
        StringBuilder scriptContent = new StringBuilder();
        scriptContent.append("#!/bin/bash\n\n");
        scriptContent.append("# 自动生成的多Docker镜像合并脚本\n\n");
        
        scriptContent.append("BASE_DIR=\"$(cd \"$(dirname \"$0\")\" && pwd)\"\n");
        scriptContent.append("LAYERS_DIR=\"$BASE_DIR/layers\"\n\n");
        
        // 添加查找历史层文件的函数
        scriptContent.append("# 查找历史层文件的函数\n");
        scriptContent.append("find_layer_files() {\n");
        scriptContent.append("    echo \"正在查找历史层文件...\"\n");
        scriptContent.append("    # 获取当前目录的上级目录\n");
        scriptContent.append("    PARENT_DIR=\"$(dirname \"$BASE_DIR\")\"\n");
        scriptContent.append("    # 查找所有可能包含层文件的目录\n");
        scriptContent.append("    POSSIBLE_DIRS=()\n");
        scriptContent.append("    \n");
        scriptContent.append("    # 添加当前目录\n");
        scriptContent.append("    POSSIBLE_DIRS+=(\"$BASE_DIR\")\n");
        scriptContent.append("    \n");
        scriptContent.append("    # 添加父目录\n");
        scriptContent.append("    POSSIBLE_DIRS+=(\"$PARENT_DIR\")\n");
        scriptContent.append("    \n");
        scriptContent.append("    # 添加父目录下的所有子目录\n");
        scriptContent.append("    for dir in \"$PARENT_DIR\"/*; do\n");
        scriptContent.append("        if [ -d \"$dir\" ]; then\n");
        scriptContent.append("            POSSIBLE_DIRS+=(\"$dir\")\n");
        scriptContent.append("        fi\n");
        scriptContent.append("    done\n");
        scriptContent.append("    \n");
        scriptContent.append("    # 添加上上级目录\n");
        scriptContent.append("    GRANDPARENT_DIR=\"$(dirname \"$PARENT_DIR\")\"\n");
        scriptContent.append("    POSSIBLE_DIRS+=(\"$GRANDPARENT_DIR\")\n");
        scriptContent.append("    \n");
        scriptContent.append("    # 添加上上级目录下的所有子目录\n");
        scriptContent.append("    for dir in \"$GRANDPARENT_DIR\"/*; do\n");
        scriptContent.append("        if [ -d \"$dir\" ]; then\n");
        scriptContent.append("            POSSIBLE_DIRS+=(\"$dir\")\n");
        scriptContent.append("        fi\n");
        scriptContent.append("    done\n");
        scriptContent.append("    \n");
        scriptContent.append("    # 创建历史层文件的链接\n");
        scriptContent.append("    echo \"创建历史层文件的链接...\"\n");
        scriptContent.append("    mkdir -p \"$BASE_DIR/history_layers\"\n");
        scriptContent.append("    \n");
        scriptContent.append("    # 在所有可能的目录中查找层文件\n");
        scriptContent.append("    for dir in \"${POSSIBLE_DIRS[@]}\"; do\n");
        scriptContent.append("        echo \"检查目录: $dir\"\n");
        scriptContent.append("        # 查找所有层目录\n");
        scriptContent.append("        find \"$dir\" -type d -path \"*/layers/*\" 2>/dev/null | while read layer_dir; do\n");
        scriptContent.append("            if [ -f \"$layer_dir/layer.tar\" ] && [ -f \"$layer_dir/info.json\" ]; then\n");
        scriptContent.append("                layer_id=$(basename \"$layer_dir\")\n");
        scriptContent.append("                echo \"  找到层: $layer_id\"\n");
        scriptContent.append("                # 创建层目录\n");
        scriptContent.append("                mkdir -p \"$BASE_DIR/history_layers/$layer_id\"\n");
        scriptContent.append("                # 创建层文件的链接\n");
        scriptContent.append("                ln -sf \"$layer_dir/layer.tar\" \"$BASE_DIR/history_layers/$layer_id/layer.tar\"\n");
        scriptContent.append("                # 复制层信息文件\n");
        scriptContent.append("                cp \"$layer_dir/info.json\" \"$BASE_DIR/history_layers/$layer_id/info.json\"\n");
        scriptContent.append("            fi\n");
        scriptContent.append("        done\n");
        scriptContent.append("        \n");
        scriptContent.append("        # 查找所有单独的层目录\n");
        scriptContent.append("        for img_dir in \"$dir\"/*; do\n");
        scriptContent.append("            if [ -d \"$img_dir\" ] && [ -f \"$img_dir/manifest.json\" ]; then\n");
        scriptContent.append("                for layer_dir in \"$img_dir\"/*; do\n");
        scriptContent.append("                    if [ -d \"$layer_dir\" ] && [ -f \"$layer_dir/layer.tar\" ] && [ -f \"$layer_dir/info.json\" ]; then\n");
        scriptContent.append("                        layer_id=$(basename \"$layer_dir\")\n");
        scriptContent.append("                        echo \"  在镜像目录中找到层: $layer_id\"\n");
        scriptContent.append("                        # 创建层目录\n");
        scriptContent.append("                        mkdir -p \"$BASE_DIR/history_layers/$layer_id\"\n");
        scriptContent.append("                        # 创建层文件的链接\n");
        scriptContent.append("                        ln -sf \"$layer_dir/layer.tar\" \"$BASE_DIR/history_layers/$layer_id/layer.tar\"\n");
        scriptContent.append("                        # 复制层信息文件\n");
        scriptContent.append("                        cp \"$layer_dir/info.json\" \"$BASE_DIR/history_layers/$layer_id/info.json\"\n");
        scriptContent.append("                    fi\n");
        scriptContent.append("                done\n");
        scriptContent.append("            fi\n");
        scriptContent.append("        done\n");
        scriptContent.append("    done\n");
        scriptContent.append("    \n");
        scriptContent.append("    echo \"历史层文件链接创建完成\"\n");
        scriptContent.append("}\n\n");
        
        scriptContent.append("# 检查layers目录是否存在\n");
        scriptContent.append("if [ ! -d \"$LAYERS_DIR\" ]; then\n");
        scriptContent.append("    echo \"警告: 找不到layers目录: $LAYERS_DIR\"\n");
        scriptContent.append("    echo \"将尝试在其他位置查找层文件\"\n");
        scriptContent.append("fi\n\n");
        
        scriptContent.append("# 检查layer_mapping.txt文件是否存在\n");
        scriptContent.append("if [ ! -f \"$BASE_DIR/layer_mapping.txt\" ]; then\n");
        scriptContent.append("    echo \"错误: 找不到层映射文件: $BASE_DIR/layer_mapping.txt\"\n");
        scriptContent.append("    exit 1\n");
        scriptContent.append("fi\n\n");
        
        scriptContent.append("# 检查local_layers.json文件是否存在\n");
        scriptContent.append("if [ ! -f \"$BASE_DIR/local_layers.json\" ]; then\n");
        scriptContent.append("    echo \"警告: 找不到本地层记录文件: $BASE_DIR/local_layers.json\"\n");
        scriptContent.append("    echo \"这可能会导致无法找到之前上传的层\"\n");
        scriptContent.append("fi\n\n");
        
        scriptContent.append("# 查找历史层文件\n");
        scriptContent.append("find_layer_files\n\n");
        
        scriptContent.append("# 创建历史层目录的链接\n");
        scriptContent.append("if [ -d \"$BASE_DIR/history_layers\" ]; then\n");
        scriptContent.append("    echo \"创建历史层目录的链接\"\n");
        scriptContent.append("    ln -sf \"$BASE_DIR/history_layers\" \"$LAYERS_DIR/history\"\n");
        scriptContent.append("fi\n\n");
        
        scriptContent.append("echo \"开始合并所有Docker镜像...\"\n\n");
        
        // 为每个镜像生成合并命令
        for (DockerImage dockerImage : dockerImages) {
            String safeName = dockerImage.getName().replace('/', '_');
            String imageDir = "$BASE_DIR/" + safeName + "-" + dockerImage.getTag();
            
            scriptContent.append("echo \"处理镜像: ").append(dockerImage.getName()).append(":").append(dockerImage.getTag()).append("\"\n");
            scriptContent.append("if [ ! -d \"").append(imageDir).append("\" ]; then\n");
            scriptContent.append("    echo \"错误: 找不到镜像目录: ").append(imageDir).append("\"\n");
            scriptContent.append("    continue\n");
            scriptContent.append("fi\n\n");
            
            // 确保每个镜像目录都有layer_mapping.txt文件
            scriptContent.append("# 确保镜像目录有layer_mapping.txt文件\n");
            scriptContent.append("if [ ! -f \"").append(imageDir).append("/layer_mapping.txt\" ]; then\n");
            scriptContent.append("    echo \"复制layer_mapping.txt到镜像目录\"\n");
            scriptContent.append("    cp \"$BASE_DIR/layer_mapping.txt\" \"").append(imageDir).append("/layer_mapping.txt\"\n");
            scriptContent.append("fi\n\n");
            
            // 确保每个镜像目录都有local_layers.json文件
            scriptContent.append("# 确保镜像目录有local_layers.json文件\n");
            scriptContent.append("if [ ! -f \"").append(imageDir).append("/local_layers.json\" ] && [ -f \"$BASE_DIR/local_layers.json\" ]; then\n");
            scriptContent.append("    echo \"复制local_layers.json到镜像目录\"\n");
            scriptContent.append("    cp \"$BASE_DIR/local_layers.json\" \"").append(imageDir).append("/local_layers.json\"\n");
            scriptContent.append("fi\n\n");
            
            // 创建历史层目录的链接
            scriptContent.append("# 创建历史层目录的链接\n");
            scriptContent.append("if [ -d \"$BASE_DIR/history_layers\" ]; then\n");
            scriptContent.append("    echo \"为镜像创建历史层目录的链接\"\n");
            scriptContent.append("    ln -sf \"$BASE_DIR/history_layers\" \"").append(imageDir).append("/history_layers\"\n");
            scriptContent.append("fi\n\n");
            
            scriptContent.append("cd \"").append(imageDir).append("\" && ./merge-image.sh \"$LAYERS_DIR\"\n");
            scriptContent.append("MERGE_RESULT=$?\n");
            scriptContent.append("if [ $MERGE_RESULT -ne 0 ]; then\n");
            scriptContent.append("    echo \"错误: 合并镜像 ").append(dockerImage.getName()).append(":").append(dockerImage.getTag()).append(" 失败\"\n");
            scriptContent.append("    echo \"尝试使用历史层目录再次合并\"\n");
            scriptContent.append("    cd \"").append(imageDir).append("\" && ./merge-image.sh \"$BASE_DIR/history_layers\"\n");
            scriptContent.append("    MERGE_RESULT=$?\n");
            scriptContent.append("    if [ $MERGE_RESULT -ne 0 ]; then\n");
            scriptContent.append("        echo \"错误: 使用历史层目录合并镜像 ").append(dockerImage.getName()).append(":").append(dockerImage.getTag()).append(" 仍然失败\"\n");
            scriptContent.append("    else\n");
            scriptContent.append("        echo \"使用历史层目录成功合并镜像 ").append(dockerImage.getName()).append(":").append(dockerImage.getTag()).append("\"\n");
            scriptContent.append("    fi\n");
            scriptContent.append("else\n");
            scriptContent.append("    echo \"镜像 ").append(dockerImage.getName()).append(":").append(dockerImage.getTag()).append(" 合并成功\"\n");
            scriptContent.append("fi\n\n");
        }
        
        scriptContent.append("echo \"所有镜像合并完成！\"\n");
        scriptContent.append("echo \"可以使用以下命令加载各个镜像:\"\n");
        
        for (DockerImage dockerImage : dockerImages) {
            String safeName = dockerImage.getName().replace('/', '_');
            String imageDir = safeName + "-" + dockerImage.getTag();
            String outputFile = "$BASE_DIR/" + imageDir + "/" + safeName + "-" + dockerImage.getTag() + ".tar";
            
            scriptContent.append("if [ -f \"").append(outputFile).append("\" ]; then\n");
            scriptContent.append("    echo \"docker load -i \\\"").append(outputFile).append("\\\"\"\n");
            scriptContent.append("fi\n");
        }
        
        // 写入脚本文件
        File scriptFile = new File(exportDir, "merge-all.sh");
        FileUtils.writeStringToFile(scriptFile, scriptContent.toString(), StandardCharsets.UTF_8);
        
        // 设置脚本可执行权限
        scriptFile.setExecutable(true);
    }
    
    /**
     * 导出Docker镜像层（兼容旧版本API）
     *
     * @param dockerImage      要导出的Docker镜像
     * @param serverRecordFile 服务器记录文件，此参数将被忽略
     * @return 包含导出信息的目录
     * @throws IOException 如果导出过程中发生IO错误
     */
    public File exportLayers(DockerImage dockerImage, File serverRecordFile) throws IOException {
        return exportLayers(dockerImage);
    }
    
    /**
     * 分析层文件中的JAR文件，并创建一个JAR文件映射
     *
     * @param layerTarFile 层tar文件
     * @return JAR文件映射（JAR文件名 -> SHA-256指纹）
     * @throws IOException 如果分析过程中发生IO错误
     */
    private Map<String, String> analyzeJarFiles(File layerTarFile) throws IOException {
        Map<String, String> jarFingerprints = new HashMap<>();
        
        // 创建临时目录用于解压层文件
        File tempDir = new File(System.getProperty("java.io.tmpdir"), "docker-layer-" + System.currentTimeMillis());
        tempDir.mkdirs();
        
        try {
            // 解压层文件到临时目录
            ProcessBuilder pb = new ProcessBuilder("tar", "-xf", layerTarFile.getAbsolutePath(), "-C", tempDir.getAbsolutePath());
            Process process = pb.start();
            int exitCode = process.waitFor();
            
            if (exitCode != 0) {
                logger.warn("解压层文件失败，退出码: {}", exitCode);
                return jarFingerprints;
            }
            
            // 查找所有JAR文件
            findJarFiles(tempDir, jarFingerprints);
            
            logger.info("在层文件中找到 {} 个JAR文件", jarFingerprints.size());
            return jarFingerprints;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("解压层文件被中断", e);
            return jarFingerprints;
        } finally {
            // 清理临时目录
            FileUtils.deleteDirectory(tempDir);
        }
    }
    
    /**
     * 递归查找目录中的所有JAR文件，并计算它们的指纹
     *
     * @param directory       要搜索的目录
     * @param jarFingerprints JAR文件映射（JAR文件名 -> SHA-256指纹）
     * @throws IOException 如果计算指纹过程中发生IO错误
     */
    private void findJarFiles(File directory, Map<String, String> jarFingerprints) throws IOException {
        if (!directory.isDirectory()) {
            return;
        }
        
        File[] files = directory.listFiles();
        if (files == null) {
            return;
        }
        
        for (File file : files) {
            if (file.isDirectory()) {
                findJarFiles(file, jarFingerprints);
            } else if (file.getName().toLowerCase().endsWith(".jar")) {
                // 计算JAR文件的SHA-256指纹
                String fingerprint = calculateFileFingerprint(file);
                
                // 分析JAR文件的内容，提取主要信息
                String jarInfo = analyzeJarContent(file);
                
                // 使用相对路径作为键
                String relativePath = file.getAbsolutePath().substring(directory.getParentFile().getAbsolutePath().length() + 1);
                jarFingerprints.put(relativePath + " [" + jarInfo + "]", fingerprint);
            }
        }
    }
    
    /**
     * 计算文件的SHA-256指纹
     *
     * @param file 要计算指纹的文件
     * @return SHA-256指纹
     * @throws IOException 如果计算过程中发生IO错误
     */
    private String calculateFileFingerprint(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (FileInputStream fis = new FileInputStream(file)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = fis.read(buffer)) != -1) {
                    digest.update(buffer, 0, bytesRead);
                }
            }
            byte[] hash = digest.digest();
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256算法不可用", e);
        }
    }
    
    /**
     * 分析JAR文件的内容，提取主要信息
     *
     * @param jarFile JAR文件
     * @return JAR文件的主要信息
     */
    private String analyzeJarContent(File jarFile) {
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(jarFile))) {
            ZipEntry entry;
            String version = "unknown";
            String groupId = "unknown";
            String artifactId = "unknown";
            
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                
                // 检查是否是Maven POM属性文件
                if (name.startsWith("META-INF/maven/") && name.endsWith("/pom.properties")) {
                    java.util.Properties props = new java.util.Properties();
                    props.load(zis);
                    
                    version = props.getProperty("version", version);
                    groupId = props.getProperty("groupId", groupId);
                    artifactId = props.getProperty("artifactId", artifactId);
                    
                    // 找到POM属性后退出循环
                    break;
                }
            }
            
            return artifactId + "-" + version;
        } catch (IOException e) {
            return "unknown";
        }
    }
} 