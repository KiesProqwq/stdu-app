# 校园网认证与流量监控 API（Panabit RAAS）

> 源码位置：
> - 协议与仓库层：`app/src/main/java/top/kiespro/stdu/data/campusnet/`（`PanabitCrypto.kt`、`CampusNetModels.kt`、`CampusNetNetworkBinder.kt`、`RaasCampusNetClient.kt`、`CampusNetStore.kt`、`CampusNetRepository.kt`）
> - 系统快捷入口：`app/src/main/java/top/kiespro/stdu/campusnet/`（`CampusNetTileService.kt`、`CampusNetWidgetProvider.kt`、`CampusNetShortcutHelper.kt`）

石家庄铁道大学校园网采用 **Panabit RAAS** 认证网关（默认基址 `http://192.168.252.210:8080`，亦支持由 Captive Portal `302` 重定向 `Location` 自动发现网关源地址）。该系统仅面向校园网接入认证、流量统计与在线会话管理，客户端对接 Portal 认证与 UCenter 自助服务接口，提供一键认证/下线、在线状态与 IP 查询、本次/本月/近 30 天流量统计、在线设备管理（踢下线）以及认证记录查询。

> 本文档中全部学号、IP、MAC、会话号、密码示例均为合成占位符（如 `20260001`、`10.2.0.10`、`00:11:22:33:44:55`）。

---

## 一、Captive Portal 探测与网络状态判定

### 1. 轻量系统态检测（零网络请求）

- `CampusNetRepository.hasActiveWifi()`：查询 `ConnectivityManager` 是否存在具备 `TRANSPORT_WIFI` 的活跃 `Network`。
- `CampusNetRepository.isWifiCaptivePortalQuick()`：直接检查当前 Wi-Fi `NetworkCapabilities` 是否带 `NET_CAPABILITY_CAPTIVE_PORTAL` 或未通过 `NET_CAPABILITY_VALIDATED`，不发起网络请求，供首页待认证横幅与通知栏磁贴快速展示。

### 2. 主动探测流程（`RaasCampusNetClient`）

1. **Captive Portal 204 探测**：通过绑定 Wi-Fi 的独立 `OkHttpClient`（`followRedirects = false`，超时 `3s`，`Proxy.NO_PROXY`）发起：
   ```http
   GET http://connect.rom.miui.com/generate_204
   ```
   - **HTTP `302`（`Location` 头）** 或 **HTTP `200`（HTML 中含 `location.href` 或 `<meta http-equiv="refresh">`）**：
     提取重定向 URL 的 Origin 作为 `gatewayBaseUrl`（如 `http://192.168.252.210:8080`），并解析参数构建 `PortalContext`：

     | 重定向查询参数 | 映射字段 | 说明与合成示例 |
     | --- | --- | --- |
     | `wlanuserip` / `clientip` | `ip` | 终端内网 IP，如 `10.2.0.10` |
     | `clientmac` / `mac` | `mac` | 终端 MAC 地址，如 `00:11:22:33:44:55` |
     | `vlan` | `vlan` | VLAN 标识，缺失默认 `"0.0"` |
     | `domain` | `domain` | 认证域，可为空串 |
     | `wlanacname` | `acName` | 接入控制器名称，如 `amnoon` |

     此时判定连接状态为 `CAPTIVE_PORTAL`。
   - **HTTP `204`**：说明当前网络可直达公网，继续探测网关配置接口（步骤 2）以确认是否位于校园网并拉取在线状态。
2. **网关状态确认**（超时 `3s`）：
   ```http
   GET {gatewayBase}/api/public/index/conf?ip=&mac=&vlan=0.0&screenw=1080&screenh=2400&hastouch=1&domain=
   ```
   - JSON 返回 `code == 0` 且 `data.stats.online == true` → 判定 `ONLINE`（同时获取 `username`、`ip`、`start_time`、`ucenter_token`）。
   - JSON 返回 `code == 0` 且 `data.stats.online == false` → 判定 `CAPTIVE_PORTAL`。
   - 网关不可达或超时 → 判定 `NOT_CAMPUS_WIFI`。
3. **无活跃 Wi-Fi**：直接判定 `NO_WIFI`，离线展示本地缓存快照。

---

## 二、加解密协议（`PanabitCrypto`）

Portal 登录与 UCenter 登录共用同一 16 字节 AES-128 对称密钥：

- **Key（UTF-8，16 字节）**：`Panabit@1024_key`
- **ZeroPadding 规则（对齐 CryptoJS `ZeroPadding`）**：
  - 将明文按 UTF-8 编码为字节数组，若 `bytes.size % 16 != 0`，末尾补 `0x00` 至 16 字节整数倍。
  - 若 `bytes.size % 16 == 0`（包括 `0`、`16`、`32` 字节），**不额外追加** 16 字节零块（空字符串加密结果为空串）。
  - 解密后去除末尾连续 `0x00` 字节并按 UTF-8 解码。

| 版本 | 算法与模式 | 输出格式 | 适用接口 |
| --- | --- | --- | --- |
| **V1**（`encryptV1` / `decryptV1`） | `AES/ECB/NoPadding` + ZeroPadding | 小写十六进制字符串（`<cipherHexLower>`） | Portal `/api/public/auth/login`、`radius_proxy`、`portal_proxy` 的 `username` / `password` 参数 |
| **V2**（`encryptV2`） | `AES/CBC/NoPadding` + ZeroPadding，随机 16 字节 IV | `v2:<ivHexLower>:<cipherHexLower>` | UCenter `/api/ucenter/public/local_login` 的 `username` / `password` 表单字段 |

示例调用形式（以合成占位符 `20260001`、`demo_pass` 说明）：

```text
V1: username = encryptV1("20260001")          -> 32 位小写 hex
V2: password = encryptV2("demo_pass", iv16)   -> v2:<32位ivHex>:<32位cipherHex>
```

---

## 三、Portal 认证接口（`/api/public/*`）

认证请求统一携带以下请求头：

```http
Accept: application/json, text/javascript, */*; q=0.01
X-Requested-With: XMLHttpRequest
Language: zh-CN
Cache-Control: no-cache
```

### 1. 接口清单

| 功能 | 方法与路径 | 参数 | 响应关键字段 |
| --- | --- | --- | --- |
| 获取页面配置与在线态 | `GET /api/public/index/conf` | Query：`ip`、`mac`、`vlan`（默认 `0.0`）、`screenw=1080`、`screenh=2400`、`hastouch=1`、`domain` | `code == 0`；`data.stats`：`online`、`username`、`ip`、`start_time`、`ucenter_token` |
| 发起首次认证 | `GET /api/public/auth/login` | Query：`vlan`、`screenw=1080`、`screenh=2400`、`username=encryptV1(user)`、`password=encryptV1(pass)`、`id=`、`code=`、`ip`、`mac`、`domain`、`_=<epochMs>` | 见下方返回码表 |
| 选择 RADIUS 代理续登 | `GET /api/public/auth/radius_proxy` | 同 `login`，`id` 填选中的代理项 `id` | 同上（由 `code == 2` 触发） |
| 选择 Portal 运营商续登 | `GET /api/public/auth/portal_proxy` | 同 `login`，`id` 填选中的运营商 `id` | 同上（由 `code == 7` 触发） |
| 当前终端下线 | `POST /api/public/auth/logout` | Form（`application/x-www-form-urlencoded`）：`ip`、`mac`、`vlan` | `code == 0` 表示下线成功 |

### 2. 认证返回码处理规范

| `code` | 网关含义 | 客户端处理与防锁号动作 |
| --- | --- | --- |
| `0` | 认证成功 | 调用 `/api/public/index/conf` 刷新 `stats`（获取最新 IP 与 `ucenter_token`），并调用 `ConnectivityManager.reportNetworkConnectivity(wifiNetwork, true)` 消除状态栏感叹号 |
| `2` | 需选择 RADIUS 代理账号 | 解析 `data[]`（`id`、`pxyacct`/`account`、`isp_name`、`enable`）；若仅 1 项或命中已保存的 `preferredProxyId` 则自动续调 `/api/public/auth/radius_proxy`，否则返回 `NeedSelection(RADIUS_PROXY)` 交由用户选择 |
| `7` | 需选择 Portal 运营商线路 | 解析 `data[]`（`id`、`name`/`text`）；单选项或命中 `preferredProxyId` 自动续调 `/api/public/auth/portal_proxy`，否则返回 `NeedSelection(PORTAL_ISP)` |
| `3` | 要求修改密码 | 置位 `needsCredentialConfirm = true`，立即中止不重试，返回 `LockedOut` |
| `4` | 账号已锁定 | 读取 `data.ttl`（秒），写入 `lockedUntilMillis = now + ttl * 1000` 并置位 `needsCredentialConfirm = true`，返回 `LockedOut`，严禁自动重试 |
| `5` | 凭据认证失败 | 读取 `data.remaining_attempts`、`data.lock_time_minutes`、`msg`，置位 `needsCredentialConfirm = true`，返回 `LockedOut`，严禁自动重试 |
| `8` | 无可用套餐/服务 | 返回 `Failure(msg)` |
| 其他非 `0` | 业务或网络异常 | 若 `msg` 命中 `密码` / `账号` / `锁定` / `不存在` / `超限` / `停用` / `冻结` / `过期`，置位 `needsCredentialConfirm = true` 并返回 `LockedOut`；其余瞬时异常返回 `Failure(msg)` |

---

## 四、UCenter 自助服务接口（`/api/ucenter/*`）

用于查询在线设备、流量消耗、运营商代理账号、近期认证日志及远程踢下线。

### 1. 鉴权头与 Token 获取策略

- 除 `/api/ucenter/public/*` 外，所有接口携带以下请求头：
  ```http
  Authorization: <token>
  Language: ch
  Accept: application/json, text/plain, */*
  ```
  > **注意**：`Authorization` 必须使用**原始裸 token**，不可拼接 `Bearer ` 前缀。
- **Token 来源与 `code == 403` 刷新**：
  1. 优先使用 `/api/public/index/conf` 下发的 `stats.ucenter_token` 或本地缓存令牌。
  2. 令牌缺失或业务接口返回 `code == 403` 时，按如下顺序尝试一次本地登录换取新令牌：
     - 请求 `GET /api/ucenter/public/load_login_env`；
     - 若 `data.login_lock_time > 0`（已锁定）或 `data.login_code == 1`（要求图形验证码），**立即中止** UCenter 登录，避免反复尝试触发锁号；
     - 否则读取 `data.login_nonce` 与 `data.org_id`，向 `POST /api/ucenter/public/local_login` 提交 `username=encryptV2(user)` 与 `password=encryptV2(pass)`；
     - 返回 `code == 0` 提取 `data.token`；若 `code == 4`（锁定）或 `code ∈ {1, 6}`（验证码）同样立即中止。

### 2. 接口清单

| 功能 | 方法与路径 | 请求参数 | 响应关键字段 |
| --- | --- | --- | --- |
| 拉取登录环境 | `GET /api/ucenter/public/load_login_env` | 无 | `data.login_nonce`、`data.org_id`、`data.login_lock_time`、`data.login_code` |
| UCenter 本地登录 | `POST /api/ucenter/public/local_login` | Form：`username=encryptV2(user)`、`password=encryptV2(pass)`、`login_code=`、`org_id`、`login_nonce` | `code == 0` → `data.token`；`code == 4` 锁定；`code == 1/6` 需验证码 |
| 基本在线概览 | `GET /api/ucenter/info/get` | 无 | `data.online` |
| 在线设备列表 | `GET /api/ucenter/online/list` | Query：`keyword=`、`page=1`、`limit=20` | `data.total`、`data.list[]`：`session_id`、`user_ip`、`mac`、`device`、`devtype_text`、`elapsed`、`start_time`、`total_traffic`、`total_traffic_text`、`tx`、`rx`、`tx_text`、`rx_text`、`is_current`、`pxy`、`isp_id` |
| 强制踢设备下线 | `GET /api/ucenter/online/kick` | Query：`session_id=<会话ID>` | `code == 0` 表示踢下线成功 |
| 代理账号列表 | `GET /api/ucenter/pxyacct/list` | Query：`keyword=`、`page=1`、`limit=10` | `data.list[]`：`id`、`isp_id`、`isp_name`、`pxyacct`、`enable`、`success_count`、`failed_count`、`total_count` |
| 近期认证日志 | `GET /api/ucenter/auth_log/list` | Query：`keyword=`、`days=30`、`page=1`、`limit=50`、`sort_by=start_time`、`sort_order=desc` | `data.list[]`：`id`、`sid`、`ip`、`device`、`isp_name`、`start_time_formatted`、`end_time_formatted`、`session_time`、`session_time_formatted`、`total_traffic`、`total_traffic_formatted`、`term_display` |

### 3. 流量统计口径

- **本次会话流量（`currentSessionTrafficBytes`）**：优先取 `online/list` 中 `is_current == true` 设备的 `total_traffic`；若列表未标注 `is_current`，则汇总当前在线设备流量。
- **近 30 天流量（`last30DaysTrafficBytes`）**：以 `auth_log/list`（`days=30`）与 `online/list` 合并计算，按 `session_id` / `sid` 去重（若同一活跃会话已出现在日志中则不重复叠加），避免双计。
- **本月已用流量（`monthTrafficBytes`）**：按 `start_time` 筛选当前自然月（`YYYY-MM`），采用与近 30 天相同的按会话去重口径汇总。

---

## 五、Android 端专项工程与安全约束

### 1. Wi-Fi 强制路由绑定（`CampusNetNetworkBinder`）

当设备同时开启蜂窝数据与未认证校园 Wi-Fi 时，系统默认路由会优先走蜂窝网络导致无法访问校内网关 `192.168.252.210`。客户端采取以下隔离方案：

- 遍历 `ConnectivityManager.allNetworks` 选取 `TRANSPORT_WIFI` 网络（优先带 `NET_CAPABILITY_CAPTIVE_PORTAL` 或缺少 `NET_CAPABILITY_VALIDATED` 的待认证 Wi-Fi，其次任意活跃 Wi-Fi）。
- 为该 `Network` 构造**独立 `OkHttpClient`**（绝不修改 `SharedHttpClient` 单例）：
  - `socketFactory(network.socketFactory)`：强制底层 Socket 走指定 Wi-Fi 网卡；
  - `dns { network.getAllByName(it).toList() }`：强制 DNS 经 Wi-Fi 解析；
  - `proxy(Proxy.NO_PROXY)`：绕过可能干扰内网网关的系统 HTTP/VPN 代理。
- 认证成功后调用 `connectivityManager.reportNetworkConnectivity(network, true)`，促使 Android 系统立即复检并消除状态栏 Wi-Fi 感叹号。
- **零定位权限**：全程不读取 Wi-Fi SSID，不在 `AndroidManifest.xml` 中申请 `ACCESS_FINE_LOCATION` 或 `ACCESS_COARSE_LOCATION`。

### 2. 明文 HTTP 精准白名单

`app/src/main/res/xml/network_security_config.xml` 保持全局默认禁止明文（`cleartextTrafficPermitted="false"`），仅对既有 `stdu.edu.cn` 与校园网必需主机精准放行：

- `192.168.252.210`（默认 Panabit RAAS 网关）
- `192.168.252.211`（备用网关）
- `connect.rom.miui.com`（HTTP 204 Captive Portal 探测端点）

### 3. 凭据安全与防锁号熔断

- 使用独立校园网账号与密码（首次进入页面引导填写，账号默认预填当前学号并可修改，支持随时修改密码），密码通过 `Crypto`（Android Keystore AES-256-GCM）本地加密保存，不读取或依赖教务/门户登录密码。
- 一旦触发防锁号熔断（`needsCredentialConfirm == true` 或当前时间早于 `lockedUntilMillis`），所有快捷入口（通知栏磁贴 `CampusNetTileService`、1×1 桌面小组件 `CampusNetWidgetProvider`、首页顶部横幅）均固定传入 `userConfirmedUnlock = false`，直接阻断自动重试并引导用户回到应用内确认凭据，彻底避免错误密码反复提交导致校园网账号被锁。
- 1×1 桌面小组件点击仅发送显式广播（`PendingIntent.getBroadcast`），全程不拉起任何 `Activity`，无打开应用闪动，并实时展示「已在线 / 待认证」等状态。
- 全模块不设后台定时轮询循环，仅在用户主动操作或应用回到前台进行轻量网络能力检测时触发。
