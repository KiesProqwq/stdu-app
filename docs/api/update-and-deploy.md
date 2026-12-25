# 应用更新、APK 下载、法律文档与发布部署 API

本文档总结铁大通的应用内版本检测（主包与配套版）、应用内流式 APK 下载与完整性校验、在线法律文档地址，以及仓库运维发布脚本调用的 GitHub REST API、镜像站 Manifest 协议与 FTPS 部署接口。

---

## 一、主应用更新检测（`UpdateChecker`）

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/update/UpdateChecker.kt`、`Changelog.kt`。

### 1. 默认端点与双源合并策略

| 来源 | 地址 | 说明 |
| --- | --- | --- |
| 主源（GitHub Releases） | `GET https://api.github.com/repos/KiesProqwq/stdu-app/releases/latest` | `Accept: application/vnd.github+json`、`User-Agent: stdu-app/{currentVersion}` |
| 镜像站（自建加速源） | `GET https://奶龙铁道大学.icu/update/latest.json`（Punycode：`https://xn--psszg58co75h8ve4zs.icu/update/latest.json`） | `Accept: application/json`、`Cache-Control: no-cache`、`User-Agent: stdu-app/{currentVersion}` |

- **OkHttpClient**：标准请求 `connectTimeout = 10s`、`readTimeout = 15s`、`retryOnConnectionFailure = true`；镜像快速补充（`fast = true`）使用 `connectTimeout = 4s`、`readTimeout = 5s`。
- **执行流程（`check()`）**：
  1. 先请求 GitHub Releases；遇到 `403`/`429` 提示限流，`404` 提示尚未发版。
  2. **GitHub 成功时**：以快速超时（4s/5s）补充拉取镜像 `latest.json` 并合并（`mergeMirrorIntoGitHub`）：
     - 若镜像站版本更新于 GitHub，则直接采用镜像站版本（同时保留 GitHub `apkUrl` 兜底）；
     - 若版本相同，则将镜像站的 `mirrorUrl`、`mirrorApkUrl`、`sha256`、`sizeBytes` 合并进结果。
  3. **GitHub 失败时**：以完整超时（10s/15s）回退拉取镜像 `latest.json`。
- **APK 资源选择优先级（GitHub `assets[]`）**：文件名含 `tiedatong` 或 `stdu` 的 `.apk` → 不含 `tmcampus` 与 `lspatch` 的 `.apk` → 首个 `.apk`。
- **版本号比对**：当远端与本地 `versionCode` 均 `> 0` 时优先按 `versionCode` 比较；否则剥离前导 `v`/`V` 按点分整数 Semver 比较。

### 2. 镜像站 `latest.json` 协议格式

由 `scripts/release.ps1` 自动生成，供主应用与配套版检测共用：

```json
{
  "version": "1.1.4",
  "versionName": "1.1.4",
  "versionCode": 10,
  "title": "铁大通 1.1.4",
  "notes": "## 新增\n- ...",
  "apkUrl": "tiedatong-v1.1.4-arm64.apk",
  "githubUrl": "https://github.com/KiesProqwq/stdu-app/releases/tag/v1.1.4",
  "githubApkUrl": "https://github.com/KiesProqwq/stdu-app/releases/download/v1.1.4/tiedatong-v1.1.4-arm64.apk",
  "sha256": "<64位小写hex>",
  "size": 12345678,
  "publishedAt": "2026-12-24T14:47:56+08:00"
}
```

- `apkUrl` 若为相对路径，客户端按镜像站基址解析为完整 URL 并写入 `mirrorApkUrl`。
- `sha256` 仅在长度恰好为 `64` 位时采信。
- 应用内置历史更新日志位于 `app/src/main/assets/changelog.json`（JSON 数组，每条含 `version`、`versionCode`、`date`、`notes`），由发布脚本自动头部追加维护。

---

## 二、配套版天猫校园更新检测（`TmcampusUpdateChecker`）

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/update/TmcampusUpdateChecker.kt`。

检测本机已安装 `com.tmall.campus.and` 版本，按 3 级回退源顺序查找最新配套安装包（超时 `10s/15s`，`User-Agent: stdu-app-tmcampus-checker`）：

1. **官网静态配置（主源）**：`GET https://xn--psszg58co75h8ve4zs.icu/assets/js/config.js`（`Cache-Control: no-cache`）
   - 正则解析 `companions: [ ... ]` 中包含 `"tmcampus"` 的对象，提取 `file`、`version`（缺失时从文件名 `tmcampus[-_]?v?(\d+(?:\.\d+)+)` 提取）、`name`、`desc`、`size`、`githubUrl`。
2. **镜像站清单（次源）**：`GET https://xn--psszg58co75h8ve4zs.icu/update/latest.json`
   - 读取 `$.tmcampus` 或 `$.companion` 对象。
3. **GitHub Releases（兜底）**：`GET https://api.github.com/repos/KiesProqwq/stdu-app/releases/latest`
   - 筛选文件名含 `tmcampus` 且以 `.apk` 结尾的 Asset，并同时拼装镜像站下载地址 `{mirrorBase}/{fileName}`。

返回状态枚举：`NOT_INSTALLED`、`OUTDATED`、`UP_TO_DATE`。

---

## 三、应用内 APK 下载器（`AppApkDownloader`）

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/update/AppApkDownloader.kt`、`app/src/main/res/xml/file_paths.xml`。

- **OkHttpClient**：`connectTimeout = 15s`、`readTimeout = 60s`、`followRedirects = true`、`followSslRedirects = true`、`retryOnConnectionFailure = true`。
- **请求**：`GET <UpdateChecker.toAsciiUrl(url)>`，请求头 `User-Agent: stdu-app-downloader`。
- **缓存与原子落盘**：
  - 存放目录：`cacheDir/updates/`（经 `FileProvider` `<cache-path name="apk_updates" path="updates/" />` 授权，authority 为 `${applicationId}.fileprovider`）。
  - 下载前清理无关旧文件；先写入 `<safeName>.<generation>.part`，通过全部校验后原子重命名为 `<safeName>`（`AtomicLong` 代次隔离防止过期任务覆写状态）。
- **四重完整性校验**：
  1. **命中缓存直装**：若提供 64 位 `expectedSha256` 且本地目标 APK 已存在、具备 ZIP 魔数且 SHA-256 匹配，直接跳过下载。
  2. **Content-Type 校验**：拒绝包含 `text/html` 的错误落地页。
  3. **ZIP/APK 魔数校验**：首包与落盘后双次校验文件头 `0x50 0x4B`（`PK`）。
  4. **精确字节长度与流式 SHA-256**：若 `Content-Length > 0` 强制 `downloaded == total`；流式按 16 KiB 分块计算 SHA-256 并与预期值忽略大小写比对。
- **安装调起**：检查 `packageManager.canRequestPackageInstalls()`，未授权时引导至 `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` 并在返回后由 `resumePendingInstallIfPermitted` 续装；已授权则使用 `application/vnd.android.package-archive` 拉起系统安装器。

---

## 四、法律合规文档地址（`LegalDocuments`）

> 源码位置：`app/src/main/java/top/kiespro/stdu/ui/profile/LegalDocuments.kt`。

客户端内置离线 `.txt` 资源并同步提供在线静态页（基址 `https://xn--psszg58co75h8ve4zs.icu/legal`）：

| 文档 | 应用内 Asset | 在线地址 |
| --- | --- | --- |
| 隐私政策 | `PrivacyPolicy.txt` | `https://xn--psszg58co75h8ve4zs.icu/legal/privacy-android.html` |
| 个人信息与第三方清单 | `PrivacyLists.txt` | `https://xn--psszg58co75h8ve4zs.icu/legal/privacy-lists.html` |
| 用户协议 | `UserAgreement.txt` | `https://xn--psszg58co75h8ve4zs.icu/legal/terms-android.html` |
| 第三方非官方应用声明 | `UnofficialNotice.txt` | `https://xn--psszg58co75h8ve4zs.icu/legal/notice-android.html` |
| 技术支持与联系 | 无（仅在线） | `https://xn--psszg58co75h8ve4zs.icu/legal/support.html` |

---

## 五、发布与运维部署脚本接口

### 1. 正式发版脚本（`scripts/release.ps1`）

完成签名构建（`apksigner verify`）、更新 `build.gradle.kts` / `changelog.json` / 重置 `UPDATE.md`、生成本地镜像包（`.release-private/v<Version>/` 与 `latest/`，含 APK、`SHA256SUMS.txt`、`RELEASE_NOTES.md`、`latest.json`）并推送 GitHub Release。当未登录 `gh` CLI 时，脚本直接调用 GitHub REST API（令牌来自 `GITHUB_TOKEN` / `GH_TOKEN` / `git credential fill`）：

| 步骤 | 方法与 URL | 关键请求头 / 请求体 |
| --- | --- | --- |
| 创建 Release | `POST https://api.github.com/repos/{owner}/{repo}/releases` | `Authorization: Bearer <token>`、`Accept: application/vnd.github+json`、`X-GitHub-Api-Version: 2022-11-28`、`User-Agent: stdu-app-release-script`；JSON：`tag_name`、`name`、`body`、`draft=false`、`prerelease=false`、`generate_release_notes=false` |
| 上传安装包与校验和 | `POST {upload_url_base}?name={URIEscapedName}` | 超时 `600s`，同认证头；APK 使用 `application/vnd.android.package-archive`，`SHA256SUMS.txt` 使用 `text/plain; charset=utf-8` |

### 2. 社区后端 FTPS 部署与临时迁移接口（`scripts/deploy_api.py`）

从 `.env.deploy` 读取 FTP/FTPS 与数据库凭据，支持 `--keep-config`、`--ftps-sha256`、`--set-retention-auto {true|false}`、`--retention-preview`。

- **FTPS 原子上传与校验**：配置 `FTP_TLS_SHA256` 或 `FTP_TLS=true` 时启用显式 TLS（`FTP_TLS.auth()` + 证书 DER SHA-256 指纹比对 + `prot_p()`）；所有 PHP 文件先上传 `_tmp_<20hex>.php` → 回读逐字节比对 → 原子 `RENAME` 替换目标文件。
- **临时远端迁移端点**（上传为 `_tmp_migrate_<20hex>.php`，脚本 `finally` 块强制删除）：
  - 鉴权请求头：`X-Migrate-Token: <48位随机hex>`、`User-Agent: stdu-deploy/1.0`（超时 `60s`）。
  - `GET {site_base}/_tmp_migrate_<hex>.php?phase=schema`：执行 `schema.sql` 与 MySQL 5.7 增量 `ALTER TABLE`（含分平台字段升级前自动建备份表 `<table>_pre_platform_<Ymd_His>` 及 `.pause-platform-broadcasts` 哨兵保护）。
  - `GET {site_base}/_tmp_migrate_<hex>.php?phase=backfill`：按每批 500 条补齐 `app_users` 与 `daily_active` 历史平台字段。
- **临时留存预览端点**（`--retention-preview`，`_tmp_retprev_<20hex>.php`，`finally` 删除）：
  - `GET {site_base}/_tmp_retprev_<hex>.php`，请求头 `X-Preview-Token: <48位随机hex>`，返回到期候选数与历史状态 JSON。
- **部署后冒烟巡检（`smoke_checks`，超时 `15s`）**：
  - `GET {site_base}/` → 期望 `200` 且 `ok == true`
  - `GET {site_base}/?action=guestbook_list` → 期望 `200` 且 `ok == true`
  - `GET {site_base}/admin.php` → 期望 `200`
  - `GET {site_base}/config.php`、`common.php`、`retention.php` → 均期望 `403`

### 3. 法律静态页生成与部署脚本（`scripts/deploy_legal.py`）

合并 Android (`app/src/main/assets/*.txt`) 与 iOS 文案生成 14 个静态 HTML 页面（`index.html`、`support.html` 及 `privacy`/`privacy-lists`/`terms`/`notice` 各三套合并/iOS/Android 页），复用 `deploy_api.open_ftp` 的 FTPS 原子上传机制部署至远端 `/legal/`（可选 `--update-footer` 自动备份并注入 `/update/index.html` 页脚链接），随后分别使用 **macOS Safari UA** 与 **`Applebot/0.1`** 逐页巡检 HTTP `200` 及正文关键词。
