# 超星学习通 API

本文档总结铁大通接入超星学习通的全部 HTTP 接口、AES 登录加密、分域 Cookie 管理、WebView 双向桥接、课程作业 HTML 解析、通知聚合与后台轮询机制。

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/xuexitong/`（`XuexitongApi.kt`、`XuexitongCrypto.kt`、`XuexitongCookieJar.kt`、`XuexitongHomework.kt`、`XuexitongNotice.kt`、`NoticeExtract.kt`、`NoticeFormat.kt`、`NoticeMerge.kt`、`XuexitongRepository.kt`、`XuexitongStore.kt`、`XuexitongNoticeWorker.kt`）及 `ui/xuexitong/`（`XuexitongWebLoginDialog.kt`、`XuexitongWebCookies.kt`、`XuexitongWebViewDialog.kt`、`XuexitongLauncher.kt`）。

---

## 域名、客户端与请求头配置

| 用途 | 域名 / Base URL |
| --- | --- |
| 账号认证 | `https://passport2.chaoxing.com`（`passportBase`） |
| 通知中心 | `https://notice.chaoxing.com`（`noticeBase`） |
| 课程与作业 | `https://mooc1.chaoxing.com`（`moocBase`） |
| 额外采集的 Cookie 域 | `i.chaoxing.com`、`mooc2-ans.chaoxing.com` |

### 双 OkHttpClient 实例

1. **主客户端 `http`**：基于 `SharedHttpClient.newBuilder()`，绑定 `XuexitongCookieJar`，`connectTimeout = 15s`、`readTimeout = 20s`、`writeTimeout = 15s`、`retryOnConnectionFailure = true`，默认跟随重定向。
2. **手动重定向客户端 `noRedirectHttp`**：基于 `http.newBuilder()`，关闭 `followRedirects` 与 `followSslRedirects`；通过 `executeFollowing` / `getFollowing` 手动跟踪 `301`/`302`/`303`/`307`/`308`（默认最多 5 跳，登录落地页最多 3 跳），每跳转为 `GET` 并使用桌面端 UA，确保跨子域重定向时精准写入并匹配分域 Cookie。

### 双 User-Agent

- **移动端 UA（`USER_AGENT`）**（用于登录与通知列表）：
  `Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/118.0.0.0 Mobile Safari/537.36`
- **桌面端 UA（`DESKTOP_USER_AGENT`）**（用于课程列表、作业列表、原始 HTML 代拉及手动重定向跳）：
  `Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36`

---

## 认证、加密与 Cookie 桥接机制

### 1. 登录凭据加密（`XuexitongCrypto`）

- **算法**：`AES/CBC/PKCS5Padding`（AES-128-CBC）
- **Key 与 IV**：均为 `"u2oh6Vu^HWe4_AES"`（16 字节 UTF-8）
- **输出格式**：标准 Base64；用于 `/fanyalogin` 的 `uname` 与 `password` 字段。

### 2. 双通道登录与会话验证

1. **账号密码直登（`XuexitongRepository.login`）**：调用 `POST /fanyalogin`；若返回 `status == true` 且包含落地 `url`，手动跟踪最多 3 跳完成 `i.chaoxing.com` / `mooc1.chaoxing.com` 种 Cookie；使用 `Crypto`（Android Keystore AES-256-GCM）加密存储 `password_enc` 与 `cookies_enc`。切换账号前先清空旧 Cookie，失败时回滚。
2. **WebView 登录（扫码 / 短信 / 机构号，`XuexitongWebLoginDialog`）**：
   - 加载入口：`https://passport2.chaoxing.com/login?fid=&refer=https%3A%2F%2Fi.chaoxing.com`。
   - 用户确认后，`XuexitongWebCookies.harvestFromWebView` 从 `CookieManager` 采集 `passport2`、`i`、`mooc1`、`mooc2-ans`、`notice`（均在 `.chaoxing.com` 下）及当前页 Host 的 Cookie。
   - **会话实测验证**：先在临时 `XuexitongCookieJar` 中尝试 `fetchCourses()`，若课程为空再回退尝试 `fetchNotices(maxPages = 1)`，验证通过后才持久化（`web_login = true`，不保存密码）。

### 3. 分域 Cookie 隔离与回填（`XuexitongCookieJar` / `XuexitongWebCookies`）

- **Host-only 隔离策略（`importWebCookies`）**：从 WebView 导入 Cookie（默认有效期 30 天，`path = "/"`）时，满足以下任一条件存为 `hostOnly`：
  1. 小写名称属于 `HOST_ONLY_COOKIE_NAMES`：`jsessionid`、`jsessionid_mooc`、`route`、`serverid`、`session`、`acw_tc`；
  2. 同一 Cookie 名称在不同子域下取值不一致；
  3. 域名不属于 `chaoxing.com` 或 `*.chaoxing.com`。
  - 其余认证 Cookie（如 `_uid`、`uf`、`vc3`、`_d`）写入父域 `chaoxing.com` 全站共享。
- **WebView 免登详情回退（`XuexitongWebViewDialog`）**：打开作业/通知网页前先注入 Cookie 并在首请求附带 `Cookie` 头（按 `hostOnly` 及最长域名优先去重）；若页面渲染出“禁用cookie”伪 200 提示，自动用 OkHttp 已认证会话调用 `fetchRawHtml` 拉取页面并用 `loadDataWithBaseURL` 渲染。
- **自动续期边界**：`XuexitongRepository` 通过协程 `Mutex` 串行化同步操作；捕获 `XuexitongSessionExpired` 时仅在本地保存了密码的情况下静默重登并重试一次；WebView 登录态过期时直接置 `session_expired = true` 返回 `NeedLogin`。

---

## HTTP 接口明细

### 1. 账号密码登录

- **请求**：`POST https://passport2.chaoxing.com/fanyalogin`
- **请求头**：`User-Agent: <USER_AGENT>`
- **表单参数（`application/x-www-form-urlencoded`）**：

| 参数 | 值 |
| --- | --- |
| `fid` | `"-1"` |
| `uname` | `XuexitongCrypto.encrypt(account)` |
| `password` | `XuexitongCrypto.encrypt(password)` |
| `refer` | `"https%3A%2F%2Fi.chaoxing.com"`（按字面值传入 `FormBody.Builder.add`） |
| `t` | `"true"` |
| `forbidotherlogin` | `"0"` |
| `validate` | `""` |
| `doubleFactorLogin` | `"0"` |
| `independentId` | `"0"` |

- **响应处理**：返回 `<` 开头的 HTML 时判定触发安全校验；JSON 中 `status == true` 表示成功，若 `url` 非空（含 `%3A`/`%2F` 先 URL 解码）且以 `http` 开头，再以 `getFollowing(url, maxHops = 3)` 落地 Cookie。

---

### 2. 拉取通知列表（游标分页）

- **请求**：`POST https://notice.chaoxing.com/pc/notice/getNoticeList`
- **请求头**：`User-Agent: <USER_AGENT>`、`Referer: https://notice.chaoxing.com/pc/notice/myNotice`
- **表单参数**：
  - `type = "0"`、`notice_type = "0"`、`sort = "0"`
  - `lastValue`：第 1 页为 `""`，后续页为上一页响应中的 `notices.lastGetId`
  - 其余置空：`folderUUID`、`kw`、`startTime`、`endTime`、`gKw`、`gName`、`year`、`tag`、`fidsCode`、`filterSenderPuids`、`filterTags`
- **分页终止条件**：达到 `maxPages`（首次建基线为 `2`，常规轮询为 `1`）、`notices.lastPage == true`、`lastGetId` 为空或与上页相同、或 `list` 为空；最终按 `id` 去重。
- **失效判定**：最终 Host 含 `passport`、响应以 `<` 开头、或 `status != true` 且 `msg` 含 `登录`/`失效`/`未授权` → 抛出 `XuexitongSessionExpired`。
- **响应解析（`notices.list[]` → `XuexitongNotice`）**：
  - `id`：依次取 `idCode`/`uuid`/`id`/`noticeId`/`noticeid`/`notice_id`/`noticeID`，均为空时取 `SHA-256("$title|$timeText|$sender")` 前 32 位 hex。
  - `title`、`content`、`sender`（`createrName`）均去 HTML 标签；`completeTime` 按北京时间解析为 `timeMillis`。
  - `serverUnread`：根据 `isread` 判定（缺失/`null`/`false`/`0`/`"0"`/`"false"` 为未读）。
  - `attachment`（JSON 字符串，兼容数组首项或对象）：解析 `att_web`（`title`/`atypeName`、`url`、`examOrWork` 默认 `"work"`）与 `att_clouddisk`（`name`、`downPath`、`fileSize`，`kind = "file"`）。

---

### 3. 拉取在读课程列表（主接口）

- **请求**：`POST https://mooc1.chaoxing.com/mooc-ans/visit/courselistdata`（`executeFollowing`，最多 5 跳）
- **请求头**：`User-Agent: <DESKTOP_USER_AGENT>`、`Referer: https://mooc1.chaoxing.com/mooc-ans/visit/interaction`
- **表单参数**：`courseType = "1"`、`courseFolderId = "0"`、`baseEducation = "0"`、`superstarClass = ""`、`courseFolderSize = "0"`。
- **响应解析**：HTML 解码遵循“严格 UTF-8 → GB18030/声明编码 → 宽松 UTF-8”回退链；匹配含 `stucoursemiddle` 的 `<a>` 标签提取 `courseid`、`clazzid`、`cpi` 与课程名，按 `courseId/clazzId` 去重。若命中登录页（Host 含 `passport2` 或页面含 `fanyalogin`/`<title>用户登录</title>`）抛出 `XuexitongSessionExpired`；非 200 抛出 `XuexitongDeniedException`。

---

### 4. 拉取历史/结课课程列表（回退接口）

- **请求**：`GET https://mooc1.chaoxing.com/mooc-ans/visit/stuendcourselist`
- **触发条件**：仅当主接口 #3 返回空课程列表时调用。
- **请求头与解析**：与接口 #3 完全一致。

---

### 5. 进入课程页提取作业签名参数（`CourseContext`）

- **请求**（按顺序尝试直至成功提取 `courseId` 与 `clazzId`）：
  1. `GET <course.pageUrl 移除查询参数 ismooc2>`（强制进入含隐藏域的经典课程页）
  2. `GET https://mooc1.chaoxing.com/mooc-ans/visit/stucoursemiddle?courseid={courseId}&clazzid={clazzId}&vc=1[&cpi={cpi}]`
- **请求头**：`User-Agent: <DESKTOP_USER_AGENT>`、`Referer: https://mooc1.chaoxing.com/mooc-ans/visit/interaction`
- **HTML 解析**：提取 `<input>`（`id`/`name`）与内联脚本变量：`courseid`、`clazzid`、`cpi`、`t`、`enc`、`workenc`、`openc`。

---

### 6. 拉取单门课程作业列表

- **请求**：`GET https://mooc1.chaoxing.com/mooc2/work/list`
- **查询参数**：

| 参数 | 来源 | 说明 |
| --- | --- | --- |
| `courseId` | `ctx.courseId` | 必填 |
| `classId` | `ctx.clazzId` | 必填 |
| `cpi` | `ctx.cpi` | 必填 |
| `ut` | `"s"` | 固定学生视角 |
| `enc` | `ctx.workEnc` | 来自课程页 `#workEnc`，非空时传入 |
| `t` | `ctx.t` | 非空时传入 |
| `stuenc` | `ctx.enc` | 来自课程页 `#enc`（非 `#oldenc`），`useStuenc=true` 且非空时传入 |

- **请求头**：`User-Agent: <DESKTOP_USER_AGENT>`、`Referer: <接口 #5 最终落地 URL>`
- **并发批量调度（`fetchAllHomework`）**：使用 `Semaphore(3)`（范围 `1..5`）并发拉取全部有效课程，单门课程超时 `12s`；部分失败记录到 `HomeworkFetchResult.failures`，仅当全部课程均失败时抛出异常。
- **HTML 解析与状态归一化**：
  - 页面含 `无权限的操作` / `无效的用户` 抛 `XuexitongDeniedException`；命中 `null-data` 空态直接返回空表。
  - 按 `task-list` 区域拆分 `<li>` 或 `<tr>`，提取作业链接、标题、截止时间（`Asia/Shanghai`，纯日期默认 `23:59`）和提交状态（`NOT_SUBMITTED` / `GRADING` / `SUBMITTED` / `GRADED` / `EXPIRED` / `UNKNOWN`）。
  - 稳定 ID：`{courseId}:{taskrefId|workId|workid|courseWorkId}`（缺失时回退 `{courseId}:{clazzId}:{title}`）。

---

### 7. 原始 HTML 代拉（WebView 兜底）

- **请求**：`GET <targetUrl>`（`XuexitongApi.fetchRawHtml`，最多 5 跳手动重定向）
- **请求头**：`User-Agent: <DESKTOP_USER_AGENT>`、`Referer: <scheme>://<host>/`

---

## 聚合、缓存、轮询与外部跳转

1. **任务合并（`NoticeExtract`）**：
   - 将通知附件（`work` / `exam`）按 `taskrefId` 或 `course|name` 聚合为 `TaskItem`，同时从通知正文正则提取调停课（`MOVE` / `SWAP` / `CANCEL` / `SYNC_HINT`）。
   - `mergeCourseHomeworks` 将课程作业表的权威状态（已交/待批阅/已批阅/精确截止时间）合并进通知任务，未命中则补充为独立任务。
2. **本地缓存上限（`XuexitongStore`）**：通知最多 `200` 条、课程最多 `100` 门、作业最多 `300` 条。
3. **前台节流与后台轮询**：
   - 前台进入自动刷新：通知 TTL `10` 分钟（最小防抖 `60` 秒）；作业 TTL `15` 分钟。
   - 后台 WorkManager（`XuexitongNoticeWorker`，任务名 `xuexitong_notice_poll`）：每 `30` 分钟低频轮询一次，随机初始延迟 `0..10` 分钟，仅在联网状态下运行；连续失败重试最多 3 次（指数退避 30 分钟）；遇到 `NeedLogin` 时自动取消定期任务，避免高频失败触发风控。
4. **外部跳转（`XuexitongLauncher`）**：不使用自定义 Scheme；优先通过 `PackageManager.getLaunchIntentForPackage("com.chaoxing.mobile")` 拉起学习通 App，未安装时用浏览器打开 `https://notice.chaoxing.com/pc/notice/myNotice`。
