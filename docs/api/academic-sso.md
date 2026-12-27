# 统一身份认证（CAS / WebProxy / 人机校验）与教务系统 API

本文档总结铁大通连接石家庄铁道大学统一身份认证（CAS）、校外反代网关（WebProxy / WebVPN）、微信扫码登录、人机校验接管以及正方教务系统的全部接口协议与实现细节。

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/academic/StduAcademicClient.kt`、`AcademicModels.kt`、`ExamSchedule.kt`、`ScheduleRepository.kt`、`TermCalculator.kt`、`app/src/main/java/top/kiespro/stdu/ui/login/StduAuthDialogs.kt`。

---

## 域名与基础配置

| 用途 | URL / 常量 | 说明 |
| --- | --- | --- |
| 教务系统（默认） | `https://jw.stdu.edu.cn`（`DEFAULT_STDU_BASE`） | 支持用户在设置中覆盖，经 `normalizeBase` 规范化后仅保留 `scheme://host(:port)` |
| 统一认证（CAS） | `https://cas.stdu.edu.cn/cas/login`（`CAS_LOGIN_URL`） | 校内外统一登录入口 |
| 校外反代入口 | `https://webproxy.stdu.edu.cn/wengine-auth/login?cas_login=true`（`SSO_WEBPROXY_URL`） | 外网访问校内系统透明反代鉴权 |
| WebVPN 入口 | `https://webvpn.stdu.edu.cn/login?cas_login=true`（`SSO_WEBVPN_URL`） | 仅用于内置 WebView 快捷切换，客户端不做 wengine-vpn URL 加密重写 |
| 教务 SSO 入口 | `https://jw.stdu.edu.cn/sso/zfiotlogin`（`SSO_JW_URL`） | CAS 票据换取教务会话 |
| 门户 SSO 入口 | `https://portal.stdu.edu.cn/application-center`（`SSO_PORTAL_URL`） | 一卡通、图书馆统计等门户接口的会话预热 |
| 学工 SSO 入口 | `https://xgxt.stdu.edu.cn/zftal-xgxt-web/teacher/xtgl/index/check.zf`（`SSO_XGXT_URL`） | 外出登记 / 请假系统的会话预热 |
| 体育馆 SSO 入口 | `https://order-tyb.stdu.edu.cn/wxh5`（`SSO_GYM_URL`） | 仅作预热 |
| 微信开放平台 | `https://open.weixin.qq.com` / `https://long.open.weixin.qq.com` | 微信扫码绑定统一认证登录 |

### 网络安全与共享会话架构

1. **明文白名单**：`res/xml/network_security_config.xml` 仅对 `stdu.edu.cn`（含子域名）开启 `cleartextTrafficPermitted="true"`，兼容校内 `webproxy` 到 `http://cas.stdu.edu.cn` 的跳转及 `http://opac.lib.stdu.edu.cn`。
2. **HTTP 客户端配置**：
   - 标准会话客户端：基于 `SharedHttpClient.newBuilder()`，绑定独立 `InMemoryCookieJar`，`followRedirects = true`、`followSslRedirects = true`，`connectTimeout = 15s`、`readTimeout = 20s`、`writeTimeout = 15s`、`callTimeout = 30s`。
   - 微信长轮询客户端：`connectTimeout = 12s`、`readTimeout = 35s`、`callTimeout = 40s`（无 CookieJar）。
   - SSO 辅助预热客户端（`quickHttp`）：继承主会话的 `InMemoryCookieJar`，`connectTimeout = 5s`、`readTimeout = 6s`、`callTimeout = 8s`。
3. **跨模块 Cookie 共享**：`TimetableApp` 将 `StduAcademicClient.sessionClientFor` 注入 `StduCardClient`、`StduLibraryClient` 和 `StduOutingClient`，使教务、校园卡、图书馆、外出登记共享同一套按学号索引的 `OkHttpClient` 与 `InMemoryCookieJar`。
4. **Cookie 持久化**：`InMemoryCookieJar.exportJson()` 将未过期 Cookie 序列化为 JSON 数组（字段：`name`、`value`、`domain`、`path`、`expiresAt`、`secure`、`httpOnly`、`hostOnly`），经 Android Keystore `AES/GCM/NoPadding`（`Crypto.kt`）加密存入 DataStore 的 `stduCookiesEnc`。
5. **通用请求头与状态码策略**：
   - `User-Agent`：`Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36`
   - AJAX POST 请求附加：`Accept: application/json, text/javascript, */*; q=0.01` 与 `X-Requested-With: XMLHttpRequest`。
   - HTTP `401` 抛出 `SessionExpiredException`；HTTP `403`/`483` 且响应包含 `wengine-auth-failed` 或 `访问策略禁止` 时提示关闭代理或切换校园网。

---

## 认证与会话建立流程

```mermaid
sequenceDiagram
    participant App as Android 客户端
    participant CAS as cas.stdu.edu.cn
    participant Proxy as webproxy.stdu.edu.cn
    participant JW as jw.stdu.edu.cn
    participant Sub as portal / xgxt / order-tyb

    App->>CAS: GET /cas/login?service=webproxy...
    CAS-->>App: HTML (含 execution)
    App->>CAS: GET /cas/v2/getKaptchaStatus
    App->>CAS: GET /cas/v2/getPubKey (modulus, exponent)
    App->>CAS: POST /cas/login (Shapiro RSA 加密反序密码)
    CAS-->>Proxy: 302 携带 ST 票据完成反代会话
    App->>JW: GET /sso/zfiotlogin (必需，换取教务会话)
    App-->>Sub: 并行/依次快速 GET 预热门户、学工、体育馆会话
```

### 1. CAS 账号密码登录（`submitCasLogin`）

适用于默认铁大域名（`*.stdu.edu.cn`）优先路径及教务跳转至 CAS 的场景：

1. **获取登录表单与 `execution`**：
   - `GET https://cas.stdu.edu.cn/cas/login?service=https%3A%2F%2Fwebproxy.stdu.edu.cn%2Fwengine-auth%2Flogin%3Fcas_login%3Dtrue`
   - 若直接入口失败（非 `AuthenticationException`），回退访问 `GET <base>/xtgl/login_slogin.html`。
   - 判定 CAS 页面条件：`host` 含 `cas.`，或 HTML 含 `name="execution"` / `id="fm1"`。
   - 正则提取隐藏字段 `execution`：`name=["']execution["'][^>]*value=["']([^"']+)["']`。
2. **检查验证码状态**：
   - `GET https://cas.stdu.edu.cn/cas/v2/getKaptchaStatus`（相对 `casUrl` 解析 `v2/getKaptchaStatus`）
   - 返回纯文本 `true`（忽略大小写）时抛出 `AuthenticationException`，提示用户改用网页/扫码登录。
3. **拉取 RSA 公钥**：
   - `GET https://cas.stdu.edu.cn/cas/v2/getPubKey`
   - 响应 JSON：`{ "modulus": "<hex>", "exponent": "<hex>" }`
4. **密码加密算法（`rsaEncryptShapiro`，与 CAS `security.js` 对齐）**：
   - 先将明文密码**字符串反转**（`password.reversed()`）。
   - 解析十六进制模数 `m` 与指数 `e`，计算 16 位字长 `nDigits = (m.bitLength() + 15) / 16`，分块字节数 `chunkSize = max(2, 2 * (nDigits - 1))`。
   - 取反转后字符串的 UTF-16 码元并按 `chunkSize` 零填充；每块按小端序每 2 个码元合并为 16 位数字拼成大整数 `block`，执行 `block.modPow(e, m)`，再将密文按 16 位大端字格式化为小写 4 位十六进制（`%04x`），多块之间以单个空格 `" "` 连接。
5. **提交认证表单**：
   - 目标地址从 `<form id="fm1" action="...">` 解析，缺省为 `login`。
   - `POST <postUrl>`（`application/x-www-form-urlencoded`）：

| 字段 | 说明 |
| --- | --- |
| `username` | 学号 |
| `password` | 上述 Shapiro RSA 密文 |
| `execution` | 登录页提取的流程令牌 |
| `_eventId` | 固定 `"submit"` |
| `geolocation` | 固定 `""` |

   - 若响应仍停留在 `cas.*/cas/login`，提取 `id="errormsg"` 或 `id="msg"` 文本并抛出 `AuthenticationException`（不触发自动重试，防止锁定账号）。

### 2. 正方教务直连登录回退（`loginViaZfsoftDirect`）

当校园内网直连 `<base>/xtgl/login_slogin.html` 返回正方原生表单（含 `csrftoken`）时使用：

1. 提取页面隐藏字段 `csrftoken`。
2. **拉取公钥**：`GET <base>/xtgl/login_getPublicKey.html?time=<nowMs>&_=<nowMs>`
   - 响应 JSON：`{ "modulus": "<Base64>", "exponent": "<Base64>" }`
3. **加密密码（`rsaEncryptZfsoft`）**：Base64 解码模数与指数构造 `RSAPublicKeySpec`，使用 `RSA/ECB/PKCS1Padding` 加密 UTF-8 密码并 Base64 编码。
4. **提交登录**：`POST <base>/xtgl/login_slogin.html?time=<nowMs>`（`application/x-www-form-urlencoded`）：
   - `csrftoken`、`language = "zh_CN"`、`yhm = <account>`、`mm = <Base64密文>`
   - 失败时提取 `id="tips"` 抛出 `AuthenticationException`；成功要求响应包含学号、`index_initMenu` 或 `退出`。

### 3. 微信扫码登录（`fetchWeChatQr` / `pollWeChatQr` / `completeWeChatLogin`）

| 步骤 | 方法与 URL | 关键参数 / 请求头 | 解析规则 |
| --- | --- | --- | --- |
| 1. 获取 UUID | `GET https://open.weixin.qq.com/connect/qrconnect` | `appid=wxf876ee107c773775`, `redirect_uri=https://cas.stdu.edu.cn/cas/login?client_name=WeiXinClient`, `response_type=code`, `scope=snsapi_login` | 正则 `qrcode/([A-Za-z0-9_-]{8,})` 提取 `uuid` |
| 2. 拉取二维码图 | `GET https://open.weixin.qq.com/connect/qrcode/{uuid}` | `Referer: https://open.weixin.qq.com/` | 返回 PNG 字节流 |
| 3. 长轮询状态 | `GET https://long.open.weixin.qq.com/connect/l/qrconnect` | `uuid`, 可选 `last`（扫码后传 `404`）, `_=<nowMs>`; `Referer: https://open.weixin.qq.com/` | 解析 JS 变量 `wx_errcode` 与 `wx_code`：`408` 等待、`404` 已扫码、`405` 已确认并获 `wx_code`、`402` 过期、`403` 取消 |
| 4. 换取 CAS 会话 | `GET https://cas.stdu.edu.cn/cas/login?client_name=WeiXinClient&code={wxCode}` | 同会话 CookieJar | 若页面含 `未绑定` 则报错；否则执行 `seedSsoSessions` 并自动识别学号 |

### 4. SSO 链路预热与学号发现（`seedSsoSessions`）

登录成功后按顺序激活各子系统 Cookie：

1. **WebProxy**（仅铁大默认域，尽力而为）：`GET https://webproxy.stdu.edu.cn/wengine-auth/login?cas_login=true`。
2. **正方教务（必需）**：`GET <base>/sso/zfiotlogin`；验证路径含 `index_initMenu` 或正文含学号/`退出`/`sessionUserKey`，未成功且有密码且含 `csrftoken` 时回退直连登录，否则报错。
3. **学号自动发现（扫码/网页登录未输入学号时）**：依次尝试从 SSO 页面正则提取（`sessionUserKey`/`col_xh`/`xh`/`su`）→ 拉取个人信息页 `xsgrxxwh_cxXsgrxx.html` → 拉取当前学期课表读取 `xsxx.XH`。
4. **子系统预热（尽力而为，`quickHttp` 超时 5s/6s/8s）**：依次 `GET` `SSO_PORTAL_URL`（门户）、`SSO_XGXT_URL`（学工）、`SSO_GYM_URL`（体育馆）；遇到 CAS 登录页或人机校验页时静默跳过。

### 5. 人机校验与 WebView 接管（`PortalHumanVerifyException` / `StduAuthDialogs`）

- **识别规则**：响应 URL 路径含 `human-verify` 或正文含 `wengine-auth/human-verify` 时，门户/图书馆/学工客户端抛出 `PortalHumanVerifyException`。
- **WebView 快捷入口（`STDU_WEB_ENTRIES`）**：
  - 统一认证：`https://webproxy.stdu.edu.cn/wengine-auth/login?id=311&path=/&from=https://jw.stdu.edu.cn/sso/zfiotlogin`
  - WebVPN：`https://webvpn.stdu.edu.cn/login?cas_login=true`
  - 门户校验：`https://portal.stdu.edu.cn/application-center`
  - 教务直连：`https://jw.stdu.edu.cn/xtgl/login_slogin.html`
- **子系统定向校验跳转**：
  - 校园卡校验：直接打开 `https://portal.stdu.edu.cn/application-center`。
  - 外出登记校验：打开 `${SSO_XGXT_URL}?service=${encode("https://xgxt.stdu.edu.cn/information/1/wcdj")}`。
  - 22:00 后请假申请：打开 `${SSO_XGXT_URL}?service=${encode(leaveApplyUrl)}`（默认 `https://xgxt.stdu.edu.cn/apply/qjsq`）。
- **自动回流 Cookie**：页面加载完成检测 `document.body.innerText` 含 `已通过反代认证` 或 URL 含 `index_initMenu` 时自动触发采集；`harvestStduWebCookies` 从 `CookieManager` 抓取 `cas`、`webproxy`、`webvpn`、`jw`、`portal`、`xgxt`、`order-tyb` 7 个 `.stdu.edu.cn` 域名及当前页 Cookie，导入 `InMemoryCookieJar` 后再执行 `seedSsoSessions`。

---

## 教务系统接口清单（`StduAcademicClient`）

所有教务接口均通过 `withSession` 包装：若发生 `SessionExpiredException`（HTTP `401` 或期望 JSON 却返回非 `{` 开头内容），当本地存有密码时自动清除旧会话、重新登录并重试一次；无保存密码（扫码/网页登录）时提示用户重新验证。

### 通用编码约定

- **学期代码映射（`term` ↔ `xqm`）**：`1`（秋）↔ `"3"`，`2`（春）↔ `"12"`，`3`（夏）↔ `"16"`。
- **校区代码**：`"2"` = 龙山校区（`CAMPUS_LONGSHAN`），`"1"` = 校本部（`CAMPUS_BENBU`）。
- **通用分页查询表单（`termQueryForm`）**：`xnm`（学年，可空查全部）、`xqm`（学期码，可空）、`_search=false`、`nd=<当前毫秒时间戳>`、`queryModel.showCount=500`、`queryModel.currentPage=1`、`queryModel.sortName=""`、`queryModel.sortOrder=asc`、`time=1`。

---

### 1. 查询学生课表

- **请求**：`POST <base>/kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151`（AJAX Header）
- **表单参数**：

| 参数 | 类型 | 说明 |
| --- | --- | --- |
| `xnm` | string | 学年，如 `"2025"` |
| `xqm` | string | 学期代码：`"3"` / `"12"` / `"16"` |
| `kzlx` | string | 固定 `"ck"` |

- **响应解析（JSON → `StudentInfo` + `List<CourseBlock>`）**：
  - `xsxx`：`XM`（姓名）、`BJMC`（班级）、`JGMC`（学院）、`ZYMC`（专业）、`NJDM_ID`（年级）、`XH`（学号）。
  - `kbList`（兼容嵌套数组）：`kcmc`（课名）、`xqj`（星期 `1..7`）、`zcd`（周次文本，支持区间与 `单`/`双` 周解析）、`jcs`/`jc`（节次，支持 `1-2`、`1-2,5-6`、`1-2-3`）、`cdmc`（地点）、`xm`（教师）、`xqmc`（校区）、`jxbmc`（教学班）。
  - 重修标记：`cxbj == "1"` 或 `cxbj`/`kcxzmc`/`kcxz`/`jxbmc` 含 `"重修"` 时在 `className` 追加 `" 重修"`。
  - 按 `name|dayOfWeek|startPeriod|endPeriod|place|teacher|className` 合并周次并去重排序。
  - `ScheduleRepository` 拒绝空课表覆盖旧缓存，并与上一版课表对比生成 `ADDED` / `CHANGED` / `REMOVED` 调停课变更记录。

---

### 2. 获取校历与学期开学日

- **请求**（按序尝试直至匹配成功）：
  1. `GET <base>/xtgl/index_cxAreaFive.html`
  2. `GET <base>/xtgl/index_cxAreaFive.html?localeKey=zh_CN`
- **响应解析（HTML）**：正则 `(\d{4})-(\d{4})学年\s*(?:(\d+)|([秋春夏]))\s*学期\s*[（(]\s*(\d{4}-\d{1,2}-\d{1,2})\s*至` 匹配目标学年与学期，返回起始日期（`YYYY-M-D`）；失败时静默返回空串。

---

### 3. 获取学生出生日期（个人信息页）

- **请求**：`GET <base>/xsxxxggl/xsgrxxwh_cxXsgrxx.html?gnmkdm=N100801&layout=default`
- **响应解析（HTML）**：依次尝试 `id="csrq"` / `id="col_csrq"` 元素、`<input name="csrq">`、表格单元格“出生日期”、纯文本“出生日期：”及 JSON 字段 `"csrq"`，最终归一化为 `YYYY-MM-DD`。

---

### 4. 查询课程成绩

- **请求**：`POST <base>/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005`（AJAX Header）
- **表单参数**：`termQueryForm(year, term)`（`year = null, term = null` 时一次拉取全部学期，上限 500 条）。
- **响应解析（`items` 数组 → `List<GradeItem>`）**：

| 服务端字段 | 客户端模型字段 | 说明 |
| --- | --- | --- |
| `kcmc` / `kch` | `courseName` / `courseCode` | 课程名称与代码 |
| `kcxzmc` | `courseNature` | 课程性质 |
| `xf` | `credit` | 学分（Double） |
| `cj` / `bfzcj` | `scoreText` / `numericScore` | 显示成绩与百分制数值 |
| `jd` | `gpa` | 绩点（可空） |
| `jsxm` / `kkbmmc` | `teacher` / `department` | 任课教师与开课学院 |
| `khfsmc` / `ksxz` | `examMethod` / `examNature` | 考核方式与考试性质 |
| `xnm` / `xnmmc` / `xqm` / `xqmmc` | `xnm` / `term` | 学年与学期 |
| `tjsj` | `submittedAt` | 成绩提交时间 |

---

### 5. 查询考试安排

- **请求**：`POST <base>/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105`（AJAX Header）
- **表单参数**：`termQueryForm(year, term)`（`showCount = 500`）。
- **防误清空严格校验**：当 `items` 缺失、`success == false`、`error == true`、`totalResult > items.length()` 或有效解析数不等于 `items.length()` 时直接抛出 `IOException`，避免错误或截断响应清空本地缓存。
- **字段映射（`ExamItem`）**：`kcmc`/`kskm` → `courseName`；`kssj`/`kssjd`（无日期时拼接 `ksrq`）→ `time`；`cdmc`/`ksdd`/`kscdmc` → `location`；`cdxqmc`/`xqmc` → `campus`；`zwh`/`kszwh` → `seat`；`ksmc` → `examName`；`ksfsmc`/`ksfs`/`khfsmc` → `method`；`bz`/`ksbz` → `note`。

---

### 6. 查询校区教学楼与节次元数据

- **请求**：`POST <base>/cdjy/cdjy_cxXqjc.html?gnmkdm=N2155`（AJAX Header）
- **表单参数**：`xqh_id`（校区代码 `"2"`/`"1"`）、`xnm`（学年）、`xqm`（学期代码）。
- **响应解析（`CampusClassroomMeta`）**：
  - `lhList`：提取 `JXLDM`（楼栋 ID）与 `JXLMC`（楼栋名），过滤虚拟楼宇（`id == "0102"`、`id == "wlh"` 或名称含 `"虚拟"`），头部追加 `"全部教学楼"`；为空时回退内置默认列表。
  - `jcList`：数组长度若在 `8..16` 之间作为 `maxPeriod`，否则回退默认值（龙山 `11` 节，本部 `13` 节）。

---

### 7. 查询空闲教室

- **请求**：`POST <base>/cdjy/cdjy_cxKxcdlb.html?doType=query&gnmkdm=N2155`（AJAX Header）
- **核心表单参数**：

| 参数 | 说明 |
| --- | --- |
| `fwzt` | 固定 `"cx"` |
| `xqh_id` | 校区 ID（`"2"` 龙山 / `"1"` 本部） |
| `xnm` / `xqm` | 学年与学期代码 |
| `cdlb_id` | 场地类型：`""` 全部、`"01"` 普通教室、`"06"` 多媒体、`"04"` 机房、`"03"` 语音室、`"05"` 专用 |
| `lh` | 教学楼代码，为空表示全部教学楼 |
| `jyfs` | 固定 `"0"` |
| `zcd` | 周次位掩码：`1L shl (week - 1)`（`week ∈ 1..30`） |
| `xqj` | 星期几（`1..7`） |
| `jcd` | 节次位掩码：`sum(1L shl (p - 1))`（`p ∈ 1..20`） |
| `queryModel.showCount` | `"500"`（按 `totalResult` 自动翻页，最多 5 页），`sortName = "cdbh"`，`sortOrder = "asc"` |
| 其余留空字段 | `cdejlb_id`、`qszws`、`jszws`、`cdmc`、`cdjylx`、`sfbhkc` |

- **响应解析（`items` 数组 → `List<EmptyClassroom>`）**：过滤空白或含 `"虚拟"` 的教室，映射 `cd_id`、`cdmc`（教室名）、`jxlmc`（教学楼）、`lch`（楼层）、`xqmc`（校区）、`cdlbmc`（类型）、`zws`（座位数）、`kszws1`（考场座位数）、`jgmc`（归属学院），按 `(building, name)` 排序。
