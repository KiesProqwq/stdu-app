# 第二课堂（EKTA）API

本文档总结铁大通对接石家庄铁道大学第二课堂（EKTA）平台的完整接口协议、加密与鉴权规范、二维码解析规则、本地存储与无感刷新机制。

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/ekta/EktaApi.kt`、`EktaModels.kt`、`EktaStore.kt`、`app/src/main/java/top/kiespro/stdu/ui/ekta/EktaViewModel.kt`。

---

## 服务配置与传输层

| 项目 | 配置值 |
| --- | --- |
| Base URL | `https://ekta-tuanwei.stdu.edu.cn/api/app/client/v1` |
| 学校代码（`STDU_SCHOOL_CODE`） | `10107` |
| 默认分页大小 | `15` |
| 全部活动状态串 | `"1,2,3,4,5,6,7,8,9,10,11,12"` |
| OkHttp 超时 | `connectTimeout = 12s`、`readTimeout = 25s`、`writeTimeout = 25s`（无 CookieJar，纯无状态 Token 头鉴权） |

### 通用请求头

所有 29 个接口均携带：

| 请求头 | 值 |
| --- | --- |
| `Authorization` | `EktaCrypto.buildAuthorization(token, timestampMs)`（登录接口传 `token = ""`） |
| `User-Agent` | `Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36` |
| `Content-Type` | 除文件上传（`multipart/form-data`）外，GET/POST 均发送 `application/x-www-form-urlencoded` |

---

## 加密协议、鉴权头与二维码解析

### 1. AES-128-ECB 报文加解密（`EktaCrypto`）

- **算法**：`AES/ECB/PKCS5Padding`（无 IV），明文 UTF-8，密文采用标准 Base64 编码。
- **主通信密钥**（接口 `Authorization`、请求 `params`、响应体、签到/签退二维码）：`stdux#Client2212`（16 字节 UTF-8）。
- **活动分享密钥**（分享二维码解密）：`BjwlX#Client2022`（16 字节 UTF-8）。
- **解密前清理**：去除首尾空白及包裹的双引号 `"`。

### 2. `Authorization` 请求头构造

使用**主密钥**对以下 JSON 字符串加密得到标准 Base64（不做 `%2B` 替换）：

```json
{
  "token": "<access_token，登录时为空字符串>",
  "platform": 3,
  "version": "2.0.5",
  "device": "FAAE6E21-013F-42D1-B722-599DE3DC340F",
  "timestamp": 1700000000000
}
```

### 3. `params` 参数编码规则（`encodeParamsValue`）

- 普通接口：`EktaCrypto.encrypt(jsonText).replaceFirst("+", "%2B")`（仅替换**第一个** `+` 为 `%2B`，再交由 OkHttp `addQueryParameter("params", ...)` 或 `FormBody.Builder().add("params", ...)` 做标准 URL/表单编码，与 Web 拦截器 `encodeURI(Encrypt(JSON.stringify(obj))).replace("+", "%2B")` 对齐）。
- 例外：`POST /import/upload/image` 在 `multipart/form-data` 中直接传递原始 `EktaCrypto.encrypt("{\"type\":4}")`，不做 `replaceFirst`。

### 4. 二维码解析规则（`EktaQrParser`）

1. **活动分享码**：内容同时包含 `sourceName=` 与 `activityid=` 时，提取 `activityid`（空格还原为 `+`），用**分享密钥**解密得到正整数活动 ID（`ActivityShare`）。
2. **签到 / 签退码**：剥离 `?yiban=yiban_scan_result` 后依次尝试主密钥直接解密 → 空格替 `+` 后主密钥解密 → 明文直解；校验包含 `activityId`，解析查询参数 `activityId`、`userId`、`sp`。类型判定区分大小写：
   - 解密文本含小写 `"sign"` → `type = 2`（签退）
   - 含 `"waitSign"`（大写 `S` 不匹配小写 `"sign"`）或其他 → `type = 1`（签到）

---

## 响应解包、错误码与无感续期

1. HTTP 非 2xx 抛出 `IOException`；空响应体抛出 `IOException`。
2. 响应体以 `{` 开头时直接解析 JSON，否则用主密钥解密后解析。
3. 业务外层结构：`{ "code": Int, "msg": String, "data": Any }`：
   - `code == 0`：成功。
   - `code == 10001`：抛出 `EktaTokenExpiredException`（Token 过期或无效）。
   - 其他非零值：抛出 `EktaApiException(code, msg)`。
4. **无感重登（`EktaViewModel.withValidToken`）**：由协程 `Mutex` 串行保护；捕获 `EktaTokenExpiredException` 时若本地加密存储了账密（`EktaStore` 使用 Android Keystore AES-256-GCM 加密 `password_enc` 与 `token_enc`），静默调用 `/token` 刷新令牌并自动重试原请求一次；失败则清空本地令牌退回登录态。

---

## 接口全量清单（共 29 个端点）

所有路径均相对于 `https://ekta-tuanwei.stdu.edu.cn/api/app/client/v1`。`GET` 参数经 `?params=<encoded>` 传递，`POST` 参数经表单字段 `params=<encoded>` 传递（文件上传除外）。

### 认证与个人成绩单

| # | 方法 | 路径 | 客户端方法 | 请求参数（加密前 JSON） | 响应 `data` 与核心模型字段 |
| --- | --- | --- | --- | --- | --- |
| 1 | `GET` | `/token` | `login` | `schoolCode`(默认 `10107`), `code`(学号), `password`；`Authorization` 中 `token=""` | `data.access_token` |
| 2 | `GET` | `/student/user/my/info/mine` | `fetchMineInfo` | 无 | `EktaProfile`：`id`, `code`, `name`, `collegeName`, `majorName`, `className`, `grade`, `schoolName`, `hours`, `score`, `credit`(默认 `100.0`), `noFaithNum`, `faithUpdateTime`, `waysConvert`(默认 `1`), `hourUnit`(默认 `"学时"`) |
| 3 | `GET` | `/student/achievement/by-classify-list` | `fetchClassifyAchievement` | 无 | `List<EktaClassifyHours>`：`classifyId`, `classifyName`, `classifyHours`, `classifyScore`, `minHours`(32.0), `minScore`(2.0), `termMinHours`(4.0), `termMinScore`(0.25), `hoursRecordList[]`(`relationId`, `name`, `hours`, `amount`, `sourceType`[1=活动,2=奖励申报,7=专项活动], `classifyId`, `time`) |

### 活动广场、详情、报名与扫码签到

| # | 方法 | 路径 | 客户端方法 | 请求参数（加密前 JSON） | 响应 `data` 与说明 |
| --- | --- | --- | --- | --- | --- |
| 4 | `GET` | `/dict/activity/choice-sort` | `fetchActivityChoiceSort` | `moduleId: "1"` | `sortArray[]`、`filterArray[]`（`id`, `name`） |
| 5 | `GET` | `/page/activity/list` | `fetchActivities` | `search`, `pageNum`(1), `pageSize`(15), `sortType`(1), `classifyId`(0), `status`("5"), `level`(0), `organizationName`, 可选 `activityTime`(毫秒，仅 `>0` 时传入) | `EktaPage<EktaActivityItem>`：`id`, `name`, `classifyName`, `hours`, `activityStatus`, `enrollStartTime`, `enrollEndTime`, `startTime`, `endTime`, `enrollCount`, `peopleLimit`, `isAbleEnroll`, `address`, `organizationName`, `organizationStatus`, `activityLimitType.name`, `gradeLimit`, `honestLimit` |
| 6 | `GET` | `/activity/member/identity` | `fetchMemberIdentity` | `activityId: Long` | `data.identity: Int`（`>=1` 已参与/成员，`0` 非成员） |
| 7 | `GET` | `/activity/my-list` | `fetchMyActivities` | `pageNum`(1), `pageSize`(30), `applyStatus`(`""`/`"1"`待审/`"2"`通过), `status`(全部状态串), 可选 `search` | `EktaPage<EktaMyActivity>`：`id`, `name`, `classifyName`, `address`, `organizationName`, `hours`, `startTime`, `endTime`, `status`, `applyStatus`(1待审/2通过/3驳回), `cancelStatus`(1取消待审/2已取消/3驳回), `grantHours`, `signType`, `signWay`, `signSwitch`, `attendanceType` |
| 8 | `GET` | `/activity/my-sign-in-out-list` | `fetchMySignInOutActivities` | `pageNum`(1), `pageSize`(30), `name`("") | `EktaPage<EktaMyActivity>`（ViewModel 与 #7 合并，按 `id` 去重且优先保留签到列表记录） |
| 9 | `GET` | `/activity/material/list` | `fetchActivityMaterials` | `activityId: Long`, `collectStage`(1), `isTeam`(0) | `List<EktaMaterialField>`：注意服务端拼写 `filedId`/`filedName`/`filedType`/`filedValue`/`filedValueTitle`（客户端均兼容正确拼写回退） |
| 10 | `GET` | `/activity/detail/participant` | `fetchActivityDetail` | `id: Long` | 成员视角活动详情（`identity >= 1` 时优先调用，失败回退 #11） |
| 11 | `GET` | `/activity/detail/non-member` | `fetchActivityDetail` | `id: Long` | 非成员视角详情；组合调用 #6 + #10/#11 + #12（非成员额外调用 #9），映射到 `EktaActivityDetail`（含 `collegeList`、`organizationList`、`attachment[]` 等） |
| 12 | `GET` | `/activity/noticeListNew` | `fetchActivityDetail` 内部 | `pageNum`(1), `pageSize`(20), `activityId: Long` | `data.list[]` → `List<EktaActivityNotice>`（`id`, `title`/`noticeTitle`, `content`/`noticeContent`, `ctime`/`createTime`） |
| 13 | `POST` | `/activity/enroll/person` | `enrollActivityAndVerify` | `id: Long`, `personMaterial: [{key, value, filedValueTitle}]`（仅 `isTeam == 0`） | 提交后强制轮询核验（最多 2 次，间隔 `1200ms`）：查 #6 与 #7(1, 50)，必要时补查 #10 返回 `EktaEnrollVerification` |
| 14 | `POST` | `/activity/enroll/cancel/person` | `cancelEnrollAndVerify` | `id: Long`, `applyInfo`（取消原因，已通过活动 UI 要求非空） | 已通过活动直接返回待审态；待审核活动轮询核验（最多 2 次，间隔 `800ms`）直至 `identity == 0` 或移出列表 |
| 15 | `POST` | `/activity/sign/in-out` | `submitQrSignInOut` | `id: String`(`activityId`), `userId: String`, `type: Int`(1签到/2签退), `sp: String` | 返回 `root.msg` 或默认成功提示 |

### 系统通知

| # | 方法 | 路径 | 客户端方法 | 请求参数（加密前 JSON） | 响应 `data` 与说明 |
| --- | --- | --- | --- | --- | --- |
| 16 | `GET` | `/message/notice/un-read-count` | `fetchUnreadNoticeCount` | 无 | `data.unReadCount: Int` |
| 17 | `GET` | `/message/notice/list` | `fetchNoticeList` | `pageNum`(1), `pageSize`(20) | `EktaPage<EktaNoticeItem>`：`id`, `subTypeName`/`title`, `content`, `ctime`, `isRead` |
| 18 | `POST` | `/message/notice/read-all` | `markAllNoticesRead` | `id: 0` | `code == 0` 即成功 |

### 诚信值与违约申诉

| # | 方法 | 路径 | 客户端方法 | 请求参数（加密前 JSON） | 响应 `data` 与说明 |
| --- | --- | --- | --- | --- | --- |
| 19 | `GET` | `/credit/user/detail` | `fetchCreditSummary` | 无 | 与 #20、#21 组合返回 `EktaCreditSummary`（`credit`、`faithUpdateTime`、`blacklistActive`、`blacklistDays`、`blacklistThreshold`、`tiers`） |
| 20 | `GET` | `/dict/school/system-para/credit/list` | `fetchCreditSummary` 内部 | 无 | `List<EktaCreditTier>`（`grade`、`minScore`、`maxScore`、`minViolateNumber`、`maxViolateNumber`） |
| 21 | `GET` | `/dict/school/system-para/list` | `fetchCreditSummary` 内部 | `fieldType: "blackList"` | 列表项 `id=="day"` → `blacklistDays`(默认 10)；`id=="num"` → `blacklistThreshold`(默认 5) |
| 22 | `GET` | `/credit/user/list` | `fetchCreditRecords` | `searchName`(""), `type`(1待履约/2守信/3违约扣分), `pageSize`(15), `pageNum`(1) | `EktaPage<EktaCreditRecord>`（含 `appealId`、`appealStatus`[1待审/2通过/3驳回]，`0` 或 `3` 可发起申诉） |
| 23 | `POST` | `/credit/user/appeal/submit` | `submitCreditAppeal` | `relationId: Long`, `sourceType: Int`, `applyInfo: String`, `attachUrl: []`, `isAdd: 1` | `code == 0` 即成功 |

### 奖励学时自主申报与证明上传

| # | 方法 | 路径 | 客户端方法 | 请求参数（加密前 JSON） | 响应 `data` 与说明 |
| --- | --- | --- | --- | --- | --- |
| 24 | `GET` | `/project/request/list1` | `fetchRewardRecords` | `search`(""), `pageNum`(1), `pageSize`(15), `status`("0,1,2,3"), `classifyId`(0) | `EktaPage<EktaRewardRecord>`（状态：0已撤销/1待审核/2已通过/3被驳回） |
| 25 | `GET` | `/project/home/page/list` | `fetchDeclarableProjects` | `search`(""), `pageNum`(1), `pageSize`(20), `sortType`(0), `classifyId`(0), `category`("") | `EktaPage<EktaDeclarableProject>` |
| 26 | `GET` | `/project/detail/info` | `fetchProjectDetail` | `id: Long` | `EktaProjectDetail`（含 `optionList[]`，`awardsValid`：1每学期/2每学年/其他在校期） |
| 27 | `GET` | `/dict/term/startTime` | `fetchTermStartDate` | 无 | `data.startDate`（ViewModel 截取 `YYYY-MM-DD` 校验申报开始日期不早于开学日） |
| 28 | `POST` | `/import/upload/image` | `uploadProofFile` | `multipart/form-data`：`file`（二进制与 MIME）+ `params`（原始加密 `{"type":4}`）。客户端限制 `<= 3 MB`，禁止 `.php/.html/.py/.js/.ts/.apk`；图片 `> 1.8 MB` 时 ViewModel 自动压 JPEG（质量 `82` 递减至 `>=30`） | `data` 为 URL 字符串或数组（含 `"/null"` 判失败）；返回 `EktaUploadedProof`（`type`：1图/3doc/4xls/5pdf/6其他） |
| 29 | `POST` | `/project/apply/add_3_0_1` | `submitRewardApply` | `projectId`, `optionId`, `startTime`(ms), `endTime`(ms), `relateActivityId: null`, `relateActivityName: ""`, `report`, `joinNumber`(>=1), `urls: [{id:0, url, name:"<1-based序号><原文件名>", size, type}]` | `data.id: Long` |

---

## 状态码与客户端过滤规则

- **活动状态码（`ektaActivityStatusLabel`）**：`1` 活动待审核、`3` 活动被驳回、`4` 报名未开始、`5` 报名中、`6` 待开始、`7` 进行中、`8` 已结束、`9` 完结审核中、`10` 完结被驳回、`11`/`12` 已完结。
- **“仅看可报名”过滤（`EktaActivityFilterRules.isTrulyEnrollable`）**：要求 `isAbleEnroll == 1`、`activityStatus == 5`、名额未满（`peopleLimit <= 0 || enrollCount < peopleLimit`），并基于正则排除“组织名/活动名属于其他具体班级”的泄露活动；ViewModel 以 `pageSize = 30` 最多连续扫描 5 页凑齐 `>= 10` 条有效结果。
