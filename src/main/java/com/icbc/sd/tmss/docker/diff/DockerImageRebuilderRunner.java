package com.icbc.sd.tmss.docker.diff;

import com.icbc.sd.tmss.docker.diff.rebuild.DockerImageRebuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Docker镜像重建工具运行器
 * 用于在IDEA中直接运行，路径已硬编码，方便测试
 */
public class DockerImageRebuilderRunner {
    private static final Logger logger = LoggerFactory.getLogger(DockerImageRebuilderRunner.class);

    // 硬编码路径 - 可根据实际环境修改
    // 外发文件存放目录（包含exported_content.war等文件）
    private static final String IMPORT_DIR_PATH = "C:/Users/69037/Desktop/镜像/docker-file11/73.134.32.176_wenlv_cms.fdrb.war_2025.5.27_20250810_192518";

    // 公共JAR目录（与内网同步的public_jars目录）
    private static final String PUBLIC_JAR_DIR_PATH = "C:/Users/69037/Desktop/镜像/docker-file11/jars";

    public static void main(String[] args) {
        logger.info("===== 开始执行Docker镜像重建 =====");
        logger.info("外发文件目录: {}", IMPORT_DIR_PATH);
        logger.info("公共JAR目录: {}", PUBLIC_JAR_DIR_PATH);

        // 创建重建工具实例
        DockerImageRebuilder rebuilder = new DockerImageRebuilder(IMPORT_DIR_PATH, PUBLIC_JAR_DIR_PATH);

        try {
            // 执行重建过程
            rebuilder.rebuild();
            logger.info("===== Docker镜像重建成功 =====");
        } catch (Exception e) {
            logger.error("===== Docker镜像重建失败 =====", e);
            // 异常退出
            System.exit(1);
        } finally {
            // 清理临时文件
            rebuilder.cleanUp();
        }

        // 正常退出
        System.exit(0);
    }
}
