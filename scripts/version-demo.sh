#!/bin/bash

# Docker镜像层版本管理演示脚本

echo "===== Docker镜像层版本管理演示 ====="
echo

# 设置基础变量
BASE_DIR="/Users/shiqimeng/Downloads/docker-file-diff-record"
CURRENT_VERSION_FILE="$BASE_DIR/current_version"
VERSIONS_DIR="$BASE_DIR/versions"
LAYERS_DIR="$BASE_DIR/layers"

# 检查目录结构
echo "1. 检查目录结构:"
echo "   基础目录: $BASE_DIR"
echo "   当前版本: $(cat $CURRENT_VERSION_FILE 2>/dev/null || echo '未找到')"
echo "   版本记录目录: $VERSIONS_DIR"
echo "   公共层目录: $LAYERS_DIR"
echo

# 显示版本历史
echo "2. 版本历史:"
if [ -d "$VERSIONS_DIR" ]; then
    for version_file in "$VERSIONS_DIR"/version_*.json; do
        if [ -f "$version_file" ]; then
            version=$(basename "$version_file" .json | sed 's/version_//')
            echo "   版本 $version: $(stat -f "%Sm" -t "%Y-%m-%d %H:%M:%S" "$version_file")"
        fi
    done
else
    echo "   没有找到版本记录"
fi
echo

# 显示层统计信息
echo "3. 层统计信息:"
if [ -f "$VERSIONS_DIR/version_1.json" ]; then
    layer_count=$(grep -c '"id"' "$VERSIONS_DIR/version_1.json")
    echo "   版本1包含 $layer_count 个层"
    
    # 显示层大小统计
    echo "   层大小分布:"
    grep -E '"size"' "$VERSIONS_DIR/version_1.json" | \
    sed 's/.*"size" : \([0-9]*\).*/\1/' | \
    awk '{
        if ($1 == 0) zero++;
        else if ($1 < 1024) small++;
        else if ($1 < 1048576) medium++;
        else large++;
        total += $1;
    }
    END {
        print "     空层: " zero " 个"
        print "     小层(<1KB): " small " 个"
        print "     中层(1KB-1MB): " medium " 个"
        print "     大层(>1MB): " large " 个"
        print "     总大小: " total " 字节"
    }'
else
    echo "   没有找到版本记录"
fi
echo

# 显示导出目录
echo "4. 导出目录:"
export_dirs=$(ls -d "$BASE_DIR"/73.134.32.176_* 2>/dev/null || echo "")
if [ -n "$export_dirs" ]; then
    echo "$export_dirs" | while read dir; do
        if [ -d "$dir" ]; then
            timestamp=$(basename "$dir" | sed 's/.*_\([0-9]*_[0-9]*\)$/\1/')
            echo "   $(basename "$dir") (时间: $timestamp)"
        fi
    done
else
    echo "   没有找到导出目录"
fi
echo

# 显示使用建议
echo "5. 使用建议:"
echo "   📁 公共层目录: $LAYERS_DIR"
echo "      用于存储去重后的层文件，按指纹命名"
echo
echo "   📋 版本记录: $VERSIONS_DIR/version_*.json"
echo "      记录每个版本的详细信息，包括层指纹、大小等"
echo
echo "   🔢 当前版本: $(cat $CURRENT_VERSION_FILE 2>/dev/null || echo '未设置')"
echo "      当前活跃的版本号"
echo
echo "   🚀 下一步操作:"
echo "      - 运行更多Docker镜像分析，观察版本递增"
echo "      - 使用回滚功能切换到历史版本"
echo "      - 运行清理功能删除未使用的层文件"
echo

echo "===== 演示完成 =====" 