#!/bin/bash

# Docker镜像合并脚本
# 用法: ./docker-merge.sh <image-directory> <server-record-file>

set -e

# 检查参数
if [ $# -lt 2 ]; then
    echo "用法: $0 <镜像目录> <服务器记录文件>"
    echo "示例: $0 /path/to/nginx-latest /path/to/server_layers.json"
    exit 1
fi

IMAGE_DIR="$1"
SERVER_RECORD_FILE="$2"

# 检查目录是否存在
if [ ! -d "$IMAGE_DIR" ]; then
    echo "错误: 目录不存在: $IMAGE_DIR"
    exit 1
fi

# 检查必要文件
MANIFEST_FILE="$IMAGE_DIR/manifest.json"
if [ ! -f "$MANIFEST_FILE" ]; then
    echo "错误: 找不到manifest.json文件"
    exit 1
fi

LAYER_MAPPING="$IMAGE_DIR/layer_mapping.txt"
if [ ! -f "$LAYER_MAPPING" ]; then
    echo "错误: 找不到层映射文件: $LAYER_MAPPING"
    exit 1
fi

# 读取manifest获取配置文件名
CONFIG_FILE=$(grep -o '"Config":"[^"]*"' "$MANIFEST_FILE" | head -1 | cut -d'"' -f4)
if [ -z "$CONFIG_FILE" ]; then
    echo "错误: 无法从manifest中提取配置文件名"
    exit 1
fi

CONFIG_PATH="$IMAGE_DIR/$CONFIG_FILE"
if [ ! -f "$CONFIG_PATH" ]; then
    echo "错误: 找不到配置文件: $CONFIG_PATH"
    exit 1
fi

# 提取镜像名称和标签
REPO_TAG=$(grep -o '"RepoTags":\["[^"]*"' "$MANIFEST_FILE" | head -1 | sed 's/"RepoTags":\["\(.*\)"/\1/')
if [ -z "$REPO_TAG" ]; then
    # 如果未找到标签，使用目录名
    REPO_TAG=$(basename "$IMAGE_DIR")
fi

echo "开始处理Docker镜像: $REPO_TAG"

# 创建临时目录
TEMP_DIR=$(mktemp -d)
trap "rm -rf $TEMP_DIR" EXIT

echo "创建临时工作目录: $TEMP_DIR"

# 复制manifest和配置文件
cp "$MANIFEST_FILE" "$TEMP_DIR/manifest.json"
cp "$CONFIG_PATH" "$TEMP_DIR/$CONFIG_FILE"

# 如果服务器记录文件不存在，创建空记录
if [ ! -f "$SERVER_RECORD_FILE" ]; then
    echo "服务器记录文件不存在，创建空记录: $SERVER_RECORD_FILE"
    echo '{
  "records": [],
  "lastUpdated": 0
}' > "$SERVER_RECORD_FILE"
fi

# 读取层映射并处理每一层
echo "开始处理各层..."
while IFS=, read -r layer_id fingerprint || [ -n "$layer_id" ]; do
    # 跳过注释行
    [[ $layer_id =~ ^#.*$ ]] && continue

    echo "处理层: $layer_id"
    # 检查是否有此层的本地副本
    if [ -d "$IMAGE_DIR/$layer_id" ] && [ -f "$IMAGE_DIR/$layer_id/layer.tar" ]; then
        # 使用本地副本
        mkdir -p "$TEMP_DIR/$layer_id"
        cp "$IMAGE_DIR/$layer_id/layer.tar" "$TEMP_DIR/$layer_id/layer.tar"
        echo "  使用本地层文件"
        
        # 将层信息添加到服务器记录
        info_file="$IMAGE_DIR/$layer_id/info.json"
        if [ -f "$info_file" ]; then
            size=$(grep -o '"size": [0-9]*' "$info_file" | cut -d ' ' -f 2)
            # 检查记录是否已存在
            if ! grep -q "\"fingerprint\": \"$fingerprint\"" "$SERVER_RECORD_FILE"; then
                # 创建临时文件
                TMP_RECORD=$(mktemp)
                # 提取记录数组
                records=$(jq '.records' "$SERVER_RECORD_FILE")
                # 添加新记录
                new_record="{\"id\":\"$layer_id\",\"fingerprint\":\"$fingerprint\",\"size\":$size,\"lastUpdated\":$(date +%s000)}"
                updated_records=$(echo "$records" | jq ". + [$new_record]")
                # 更新服务器记录文件
                jq ".records = $updated_records | .lastUpdated = $(date +%s000)" "$SERVER_RECORD_FILE" > "$TMP_RECORD"
                mv "$TMP_RECORD" "$SERVER_RECORD_FILE"
                
                echo "  已添加层记录到服务器"
            fi
        fi
    else
        # 在服务器上搜索指纹对应的层
        echo "  在服务器记录中搜索指纹: $fingerprint"
        # 从服务器记录中查找指纹对应的层
        layer_match=$(jq -r ".records[] | select(.fingerprint == \"$fingerprint\") | .id" "$SERVER_RECORD_FILE" | head -1)
        
        if [ -n "$layer_match" ]; then
            echo "  找到匹配层: $layer_match"
            # 搜索服务器上的层文件
            for search_dir in $(find $(dirname "$SERVER_RECORD_FILE") -type d -name "$layer_match" -o -path "*/*/$(basename "$layer_match")"); do
                if [ -f "$search_dir/layer.tar" ]; then
                    mkdir -p "$TEMP_DIR/$layer_id"
                    cp "$search_dir/layer.tar" "$TEMP_DIR/$layer_id/layer.tar"
                    echo "  复制层文件: $search_dir/layer.tar"
                    break
                fi
            done
        else
            echo "错误: 找不到层 $layer_id 对应的指纹记录: $fingerprint"
            echo "请确保所有必要的层都已上传到服务器"
            exit 1
        fi
    fi
done < "$LAYER_MAPPING"

# 创建最终的tar文件
IMAGE_NAME=$(echo "$REPO_TAG" | cut -d':' -f1)
IMAGE_TAG=$(echo "$REPO_TAG" | cut -d':' -f2)
OUTPUT_FILE="$IMAGE_DIR/${IMAGE_NAME}-${IMAGE_TAG}.tar"
echo "创建最终镜像文件: $OUTPUT_FILE"

cd "$TEMP_DIR" && tar -cf "$OUTPUT_FILE" *

echo "Docker镜像合并完成！"
echo "可以使用以下命令加载镜像:"
echo "  docker load -i $OUTPUT_FILE" 