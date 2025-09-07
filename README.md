# Docker镜像管理工具套件

这是一个综合性的Docker镜像管理工具套件，提供两大核心功能：**镜像重构**和**分层导出**。该工具解决了Docker镜像传输、重建和优化过程中的关键问题。

## 核心功能

### 🔧 镜像重构 (DockerImageMerger)
- **AES解密**: 支持AES/CBC/PKCS5Padding算法解密加密的TAR文件
- **WAR重构**: 完全保留原始WAR包结构，仅补充缺失的JAR文件
- **JAR优化**: 基于SHA-256指纹的智能JAR去重和恢复机制
- **镜像构建**: 使用Google Jib重新构建完整的Docker镜像
- **批量处理**: 支持多版本镜像的自动化批量重构

### 📦 分层导出 (DockerImageDiffer)
- **分层解析**: 解析本地Docker镜像tar文件，提取各个层
- **指纹追踪**: 为每一层生成唯一指纹，用于跟踪层是否已存在于服务器
- **增量导出**: 根据服务器上的现有层记录，仅导出新的或修改过的层
- **自动合并**: 提供合并脚本，在服务器端重建完整的Docker镜像

## 系统要求

- **本地环境**:
  - Java 11 或更高版本
  - Maven 3.5 或更高版本
  
- **服务器环境** (分层导出功能):
  - Bash
  - jq (用于处理JSON格式的层记录文件)
  - tar

## 技术栈

- **开发语言**: Java 11
- **构建工具**: Maven
- **核心依赖**:
  - Apache Commons IO: 文件操作
  - Apache Commons Compress: TAR文件处理
  - Jackson: JSON处理
  - Java Util Logging: 详细日志记录
  - Google Jib: Docker镜像构建
  - 加密算法: AES/CBC/PKCS5Padding

## 工作原理

### 镜像重构流程
1. **解密阶段**: 使用AES算法解密加密的TAR文件
2. **解压阶段**: 解压TAR.GZ文件，提取多个版本目录
3. **重构阶段**: 
   - 解压WAR文件，保持原始结构
   - 基于指纹去重JAR文件到公共库
   - 从清单文件恢复缺失的JAR文件
4. **构建阶段**: 使用Google Jib重新构建Docker镜像

### 分层导出流程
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

项目构建后会生成三个主要的JAR文件：
- `docker-image-differ.jar` - 分层导出工具
- `docker-image-merger.jar` - 镜像重构工具  
- `docker-file-diff-upload-1.0-SNAPSHOT.jar` - 完整功能包

### 使用方式一：镜像重构

适用于离线环境中的镜像重建和JAR文件恢复。

```bash
# 使用镜像重构工具
java -jar target/docker-image-merger.jar /path/to/encrypted-images.tar.encrypted

# 或者使用完整功能包
java -cp target/docker-file-diff-upload-1.0-SNAPSHOT.jar com.icbc.sd.tmss.docker.diff.DockerImageMerger /path/to/encrypted-images.tar.encrypted
```

**功能特点**：
- 自动解密AES加密的TAR文件
- 批量处理多个版本的镜像
- 智能JAR去重和恢复
- 生成完整的Docker镜像TAR文件

### 使用方式二：分层导出

适用于网络环境受限的增量镜像传输。

```bash
# 使用分层导出工具
java -jar target/docker-image-differ.jar

# 或者使用完整功能包
java -jar target/docker-file-diff-upload-1.0-SNAPSHOT.jar
```

程序会交互式地询问以下信息：
- Docker镜像tar文件路径 (使用`docker save -o image.tar imagename:tag`导出)
- 导出目录路径 (生成的层将保存在此目录)
- 服务器记录文件路径 (可选，用于确定哪些层已存在于服务器)

## 配置管理

工具使用 `application.json` 配置文件管理各种参数：

```json
{
  "common": {
    "webAppPath": "/usr/local/tomcat/webapps/ROOT"
  },
  "diff": {
    "encryptKey": "your-encryption-key"
  },
  "merge": {
    "workDir": "/opt/work",
    "fromImage": "/path/to/base-image.tar"
  }
}
```

### 服务器端处理 (分层导出模式)

#### 1. 上传文件
使用您选择的方式 (如VPN，SCP，rsync等) 将导出的文件夹上传到服务器。

#### 2. 合并镜像
在服务器上执行：

```bash
cd /path/to/uploaded/image-directory
./merge-image.sh /path/to/server_layers.json
```

#### 3. 加载镜像
合并完成后，使用以下命令加载镜像：

```bash
docker load -i image-name-tag.tar
```

## 目录结构

### 镜像重构输出结构
```
work_dir/
├── temp/                      # WAR文件解压临时目录
├── temp1/                     # TAR文件解压临时目录
├── jar/                       # 公共JAR存储目录
│   ├── abc123...jar          # 按指纹命名的JAR文件
│   └── def456...jar
├── target/                    # 最终镜像输出目录
│   ├── app_latest.tar.gz     # 重构后的镜像文件
│   └── app_v2.tar.gz
└── version/                   # 版本信息目录
    └── current_version
```

### 分层导出输出结构
```
export_dir/
├── image-name-tag_timestamp/  # 导出目录
│   ├── layer-id/             # 各层目录
│   │   ├── layer.tar         # 层文件
│   │   └── info.json         # 层信息
│   ├── manifest.json         # 镜像清单
│   ├── layer_mapping.txt     # 层映射文件
│   ├── jar_mapping.txt       # JAR映射文件
│   └── merge-image.sh        # 合并脚本
└── local_layers.json         # 本地层记录
```

## 记录文件管理

### 分层导出记录文件

1. **本地记录文件** (`local_layers.json`): 
   - 保存在本地工作目录
   - 记录所有处理过的层及其指纹

2. **服务器记录文件** (`server_layers.json`):
   - 保存在服务器上
   - 记录所有已上传到服务器的层
   - 合并脚本会自动更新此文件

### 版本管理

工具提供两套版本管理机制：
- **镜像重构版本管理**: 轻量级版本跟踪，基于清单文件
- **分层导出版本管理**: 完整的层版本管理，支持回滚和清理

## 高级用法

### 批量镜像重构

```bash
# 处理包含多个版本的加密TAR文件
java -jar docker-image-merger.jar /path/to/multi-version-images.tar.encrypted
```

### 手动设置服务器记录路径

首次使用分层导出时，创建空的服务器记录文件:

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

## 日志和监控

工具提供详细的日志记录，便于问题诊断和性能监控：

### 镜像重构日志示例
```
INFO  - ===== 司库系统镜像重构工具启动 =====
INFO  - 配置读取完成 - 工作目录: /opt/work, 基础镜像: base.tar
INFO  - 开始解密TAR文件...
INFO  - WAR文件恢复完成，耗时: 5000ms
INFO  - Docker镜像构建成功，输出文件: /opt/work/target/myapp_latest.tar.gz
INFO  - 镜像重构全部完成！共处理 3 个版本，耗时: 31000ms
```

### 分层导出日志示例
```
INFO  - 开始解析Docker镜像: nginx:latest
INFO  - 找到 8 个层
INFO  - 需要导出 3 个层 (共 8 个层)
INFO  - 导出完成，保存在: /export/nginx-latest_20240101_120000
```

## 注意事项

### 通用注意事项
- 确保有足够的磁盘空间存储临时文件和输出文件
- 建议在处理大型镜像时预留足够的内存
- 配置文件中的路径请使用绝对路径

### 镜像重构特有注意事项
- 确保AES解密密钥配置正确
- 清单文件格式必须符合预期规范
- 基础镜像TAR文件必须可访问

### 分层导出特有注意事项
- 确保服务器上安装了jq工具 (`apt-get install jq` 或 `yum install jq`)
- 第一次使用时会上传所有层，之后的上传会更高效
- 如果镜像包含大量层，处理可能需要较长时间

## 文档

项目包含完整的文档说明：

- **业务逻辑文档**: 详细的系统架构和业务流程说明
- **JAR优化功能说明**: JAR文件管理和优化机制
- **版本管理使用说明**: 双重版本管理功能指南
- **代码架构与日志机制文档**: 技术实现和日志系统详解

## 适用场景

- **CI/CD流水线**: 优化镜像构建和部署效率
- **离线环境**: 在网络受限环境中重建完整镜像
- **大型应用**: 处理包含大量JAR依赖的企业级应用
- **多环境同步**: 开发、测试、生产环境间的镜像同步

## 许可证

MIT 