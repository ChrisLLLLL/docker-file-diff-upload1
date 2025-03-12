# Docker镜像分层导出工具 - 改进版

这个工具可以将Docker镜像按层分别导出，并能够检测哪些层已经存在于服务器上，仅导出必要的层，解决因网络问题导致整个镜像上传缓慢的问题。

## 功能特性

1. 解析本地Docker镜像tar文件，提取各个层
2. 为每一层生成唯一指纹，用于跟踪层是否已经存在于服务器
3. 根据服务器上的现有层记录，仅导出新的或修改过的层
4. 提供合并脚本，在服务器端重建完整的Docker镜像

## 系统要求

- 本地环境:
  - Java 11 或更高版本
  - Maven 3.5 或更高版本
  
- 服务器环境:
  - Bash
  - jq (用于处理JSON格式的层记录文件)
  - tar

## 工作原理

1. **本地处理**:
   - 解析Docker镜像tar文件，提取所有层
   - 为每一层计算SHA-256指纹
   - 将层信息记录在本地记录文件中
   - 根据服务器记录文件(如提供)，确定哪些层需要导出
   - 生成层映射文件和合并脚本

2. **服务器处理**:
   - 手动将导出的文件上传到服务器
   - 运行合并脚本，使用本地层和服务器上已有的层重建完整镜像
   - 更新服务器记录，以便今后复用层

## 快速开始

### 构建项目

```bash
mvn clean package
```

### 导出Docker镜像层

```bash
java -jar target/docker-file-diff-upload-1.0-SNAPSHOT-jar-with-dependencies.jar
```

程序会交互式地询问以下信息：
- Docker镜像tar文件路径 (使用`docker save -o image.tar imagename:tag`导出)
- 导出目录路径 (生成的层将保存在此目录)
- 服务器记录文件路径 (可选，用于确定哪些层已存在于服务器)

### 上传到服务器

使用您选择的方式 (如VPN，SCP，rsync等) 将导出的文件夹上传到服务器。

### 服务器端合并镜像

在服务器上:

```bash
cd /path/to/uploaded/image-directory
./merge-image.sh /path/to/server_layers.json
```

合并完成后，可以使用以下命令加载镜像：

```bash
docker load -i image-name-tag.tar
```

## 层记录文件

系统维护两个记录文件:

1. **本地记录文件** (`local_layers.json`): 
   - 保存在本地工作目录
   - 记录所有处理过的层及其指纹

2. **服务器记录文件** (`server_layers.json`):
   - 保存在服务器上
   - 记录所有已上传到服务器的层
   - 合并脚本会自动更新此文件

## 高级用法

### 手动设置服务器记录路径

首次使用时，您需要从服务器获取记录文件 (如果存在)，或创建一个空的记录文件:

```json
{
  "records": [],
  "lastUpdated": 0
}
```

### 使用独立合并脚本

如果自动生成的合并脚本出现问题，可以使用独立的合并脚本:

```bash
./scripts/docker-merge.sh /path/to/image/directory /path/to/server_layers.json
```

## 注意事项

- 确保服务器上安装了jq工具 (`apt-get install jq` 或 `yum install jq`)
- 确保有足够的磁盘空间存储解压后的Docker镜像层
- 第一次使用时会上传所有层，之后的上传会更高效
- 如果镜像包含大量层，处理可能需要较长时间

## 许可证

MIT 