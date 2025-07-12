#!/bin/bash

# JAR管理功能演示脚本

echo "============================================"
echo "  Docker JAR优化功能演示"
echo "============================================"

# 设置基础目录
BASE_DIR="/tmp/docker-jar-demo"
EXPORT_DIR="$BASE_DIR/export"

echo "1. 创建演示目录结构..."
mkdir -p "$BASE_DIR"
cd "$BASE_DIR"

echo "2. 目录结构说明："
echo "   $EXPORT_DIR/layers/     - 公共层存储目录"
echo "   $EXPORT_DIR/jars/       - 统一JAR存储目录"
echo "   $EXPORT_DIR/versions/   - 层版本记录"
echo "   $EXPORT_DIR/jar_versions/ - JAR版本记录"

echo ""
echo "3. JAR管理功能特点："
echo "   ✅ 统一JAR目录存储 (/jars)"
echo "   ✅ 基于SHA-256指纹去重"
echo "   ✅ 版本化管理 (1, 2, 3...)"
echo "   ✅ 智能处理逻辑 (层检查 -> JAR检查)"
echo "   ✅ 完整的元数据记录"

echo ""
echo "4. 处理逻辑优化："
echo "   第一步：检查Docker层是否已存在"
echo "   第二步：如果层不存在，检查JAR是否已存在"
echo "   第三步：只复制不存在的JAR文件"
echo "   第四步：更新版本记录"

echo ""
echo "5. 生成的文件："
echo "   - jar_mapping.txt: JAR文件映射关系"
echo "   - jar_version_N.json: JAR版本记录"
echo "   - 合并脚本中集成JAR优化逻辑"

echo ""
echo "6. 使用Java API示例："
cat << 'EOF'

// 创建导出器（自动初始化JAR管理器）
DockerLayerExporter exporter = new DockerLayerExporter(exportDir);

// 导出单镜像（自动处理JAR优化）
File exportedDir = exporter.exportLayers(dockerImage);

// 导出多镜像（跨镜像JAR去重）
List<DockerImage> images = Arrays.asList(image1, image2);
File multiExportDir = exporter.exportMultipleImages(images);

EOF

echo ""
echo "7. 预期效果："
echo "   📁 /jars/ 目录包含按指纹命名的去重JAR文件"
echo "   📄 jar_mapping.txt 记录完整的JAR映射关系"
echo "   🗃️ jar_versions/ 包含每个版本的完整记录"
echo "   🚀 显著减少存储空间和传输时间"

echo ""
echo "8. 兼容性："
echo "   - 与现有层管理系统完全兼容"
echo "   - 不影响现有功能，纯增强性改进"
echo "   - 支持回滚到任意历史版本"

echo ""
echo "============================================"
echo "  JAR优化功能演示完成"
echo "============================================"

# 清理演示目录（可选）
read -p "是否要清理演示目录? (y/N): " cleanup
if [[ $cleanup =~ ^[Yy]$ ]]; then
    rm -rf "$BASE_DIR"
    echo "演示目录已清理"
fi

echo "感谢使用 Docker JAR优化功能！" 