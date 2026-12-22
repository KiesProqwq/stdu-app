# 构建指南

Android 客户端使用 Kotlin + Gradle 构建。以下命令均在仓库根目录运行。

## 环境要求

- **JDK**：17 及以上
- **Android SDK**：
  - `compileSdk = 36`
  - `buildToolsVersion = "36.0.0"`
  - `minSdk = 26`
  - `targetSdk = 36`

## 常用构建与测试命令

```powershell
# 运行全部单元测试
.\gradlew.bat :app:testDebugUnitTest

# 构建调试包（包名 top.kiespro.stdu）
.\gradlew.bat :app:assembleDebug

# 构建离线演示包（包名 top.kiespro.stdu.demo，使用虚构演示数据）
.\gradlew.bat :app:assembleDemo

# 构建发布包（若无本地 keystore.properties 则生成未签名包）
.\gradlew.bat :app:assembleRelease
```

输出 APK 位于 `app/build/outputs/apk/` 对应变体目录下。

构建时 Gradle 会把 [LICENSE](../LICENSE) 和[第三方声明](THIRD_PARTY_NOTICES.md) 自动打包为应用内的许可文件。更新许可时只需修改这两份原文。

## 本地可选配置

首次配置时，把需要的示例复制到仓库根目录并去掉 `.example` 后缀。已有配置可继续使用。

- [keystore.properties.example](../config/keystore.properties.example) 用于正式签名。`storeFile` 可填写绝对路径或相对仓库根目录的路径。
- [water.properties.example](../config/water.properties.example) 用于配置慧生活798 服务网关与 CID。未配置时默认为空。

服务端配置示例位于 [server/api/config.php.example](../server/api/config.php.example)。部署脚本 [deploy_api.py](../scripts/deploy_api.py) 从仓库根目录读取 `.env.deploy`。真实配置和签名文件均由 Git 忽略。

### 社区后台部署与回退

1. 先备份线上 PHP 文件。使用 `python scripts/deploy_api.py --keep-config` 保留已有的 `config.php` 和 `.htaccess`。可在 `.env.deploy` 填写 `FTP_TLS_SHA256`，或传入 `--ftps-sha256` 和已核对的证书指纹，使用 FTPS 并在登录前校验证书。
2. 首次给已有数据表添加平台字段时，脚本会在同一数据库中备份有记录的表，表名带 `_pre_platform_时间戳`。脚本先添加字段和索引，再更新接口，按每批 500 条补齐历史平台，最后更新管理页。备份包含用户资料和消息，请按数据库备份保留期限处理。
3. 在 API 目录创建空文件 `.pause-platform-broadcasts` 可以暂停平台公告的发送、展示和已读操作。全平台公告和单人消息继续可用。删除该文件即可恢复。若部署中途失败，重新部署并核实接口后再解除暂停。

**回退到旧接口前**，先创建暂停文件并停止后台发信。旧接口会把目标用户为 NULL 的消息全部当成全员公告，且无法识别暂停文件。若已发过平台公告，先在数据库执行以下语句，暂时将这些公告的收件人设为无效的空 ID。核对受影响条数后再恢复旧版 PHP，保留新增字段和索引。

```sql
UPDATE direct_messages SET target_user_id = ''
WHERE target_user_id IS NULL AND target_platform IN ('ios', 'android');
```

重新部署支持平台筛选的接口后，将上述记录恢复为广播，再解除暂停。

```sql
UPDATE direct_messages SET target_user_id = NULL
WHERE target_user_id = '' AND target_platform IN ('ios', 'android');
```

在本机准备独立的 MySQL 测试实例。将 PHP（启用 `pdo_mysql`、`mbstring`）和 MySQL 命令行工具放入 PATH，设置环境变量 `STDU_TEST_PORT`、`STDU_TEST_USER` 和 `MYSQL_PWD` 后运行 `python scripts/test_community.py`。测试仅连接 127.0.0.1，创建并清理自己的临时库。

## 本地文件与发布

| 路径 | 用途 |
| --- | --- |
| `.local/references/` | 本地参考项目和资料 |
| `.local/screenshots/` | 调试截图与截图压缩包 |
| `.local/apks/` | 发布时可选的附带安装包 |
| `.release-private/` | 发布脚本生成的历史版本和最新镜像 |
| `scripts/promo-video/` | 宣传视频源码，生成的 MP4 和本地工作目录由 Git 忽略 |

运行 [release.bat](../release.bat) 正式发布。脚本优先使用 `-ExtraApk` 指定的文件，否则依次在 `.local/apks/` 和根目录查找 `tmcampus*lspatched*.apk`，使用首个有匹配文件的目录中最近修改的一份。未找到时仅发布主包。

宣传视频脚本默认从脚本旁的 `work/assets/` 和 `work/audio/` 读取素材。若素材已放在其他位置，可将包含这两个子目录的路径写入同级的 `workdir.txt`。相对路径以脚本目录为准。
