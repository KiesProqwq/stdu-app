# 校内业务系统 API（校园卡 / 图书馆 / 外出登记）

校园卡、图书馆与龙山校区外出登记均通过 `TimetableApp` 注入 `StduAcademicClient.sessionClientFor`，与教务系统共享同一套按学号索引的 `OkHttpClient`（`connectTimeout = 15s`、`readTimeout = 20s`、`callTimeout = 30s`）及 `InMemoryCookieJar`；遇到校外反代人机校验（URL 路径含 `human-verify` 或正文含 `wengine-auth/human-verify`）时统一抛出 `PortalHumanVerifyException`，交由 `StduWebLoginDialog` 接管。

---

## 一、校园卡与离线门禁身份码

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/card/StduCardClient.kt`、`CampusCardModels.kt`、`CampusCardQrCodec.kt`。

### 1. 接入方式与会话重试（`StduCardClient`）

- **Base URL**：`https://portal.stdu.edu.cn`（走门户公网 JSON 接口，无需直连内网 `ecard.stdu.edu.cn`）。
- **响应外层结构**：`{ "error_code": 0, "message": "...", "data": ... }`。
- **鉴权与重试策略（`getPortalJson`）**：
  1. 直接携带共享会话 Cookie 发起 `GET`。
  2. 检测人机校验 → 若命中抛出 `PortalHumanVerifyException`。
  3. 若 JSON 中 `error_code == 0` 直接返回；若 `error_code` 存在且既非 `0` 也非 `-4`（业务错误），立即抛出 `IOException(message)`，不触发重登。
  4. 当未登录或 `error_code == -4` 时：无保存密码则提示用户点击“门户校验”；有密码则访问 `GET https://portal.stdu.edu.cn/application-center` 完成 CAS 表单提交后再重试原请求一次。

### 2. HTTP 接口清单

所有接口均为 `GET`，携带标准浏览器 `User-Agent` 与门户 Cookie。

| 功能 | 路径 | 查询参数 | 响应 `data` 解析与模型映射 |
| --- | --- | --- | --- |
| 卡信息与余额 | `/api/yikat/info` | 无 | 取 `data[0]`（数组）或 `data`（对象）→ `CampusCardInfo`：`kh`（卡号，空则回退学号）、余额依次取 `totalCount` → `yw` → `balance` → `0.0` |
| 分页消费流水 | `/api/yikat/consumerList` | `currentPage`(>=1, 默认 1), `pageSize`(1..100, 默认 20), `kssj`(开始日期), `jssj`(结束日期), `jylx`(交易类型，空串查全部) | `data.totalCount` + `data.items[]` → `CampusCardConsumerPage` / `CampusCardTransaction`：`xflx`(类型)、`xfsj`(时间)、`xfdd`(地点)、`xfe`(金额，保留前导 `+` 号并格式化 `%.2f`) |
| 月度消费趋势 | `/api/yikat/yikat/oneCardConsumptionInfoList`（注意双层 `/yikat/yikat/`） | `mnum`(1..24, 默认 6) | `data[]`：`month`(`yyyy-MM`)、`consumption`(Double)；客户端按当前月向前补齐连续 `mnum` 个月（缺失月份补 `0.0`） |
| 交易类型字典 | `/api/yikat/yikat/transactionType` | 无 | `data[]`：兼容对象（`jylx` 字段）或纯字符串，保序去重返回 `List<String>` |

### 3. 随行校园离线门禁身份码编解码（`CampusCardQrCodec`）

用于离线生成/导入校园门禁身份二维码（不涉及任何支付或网络请求）：

- **明文结构**（8 段竖线分隔 + 尾部必需 `|`）：
  ```text
  <prefix>|<studentId>|<yyyyMMddHHmmss>|<cardAccount>|<flag1>|<cardPhyId>|<flag2>|<name>|
  ```
  - 默认值：`prefix = "zz8"`、`flag1 = "1"`、`flag2 = "0"`；时间戳支持叠加本地 `clockOffsetSeconds` 偏移量。
- **编码算法**：将明文按 **GBK** 编码为字节数组，逐字节与常量 `0x16` 异或（`b xor 0x16`），输出两位大写十六进制并拼上前缀 `"zj"`。
- **解码校验**：要求忽略大小写以 `"zj"` 开头、总长度 `>= 18`、十六进制负载为偶数长度、异或 `0x16` 并按 GBK 解码后拆分不少于 8 段，且 `prefix`、`studentId`、`cardAccount`、`cardPhyId`、`name` 均非空。
- **二维码渲染**：ZXing `QRCodeWriter`，`ISO-8859-1`、`ErrorCorrectionLevel.M`、`MARGIN = 1`，默认 `720×720` `ARGB_8888`。

---

## 二、图书馆系统

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/library/StduLibraryClient.kt`、`LibraryModels.kt`。

### 1. Base URL 与校内外认证策略

- **个人借阅统计（门户）**：`https://portal.stdu.edu.cn`，未登录时通过 `GET https://portal.stdu.edu.cn/` 触发 CAS 登录并重试一次。
- **馆藏检索与明细（汇文 OPAC 5.x）**：`http://opac.lib.stdu.edu.cn`（明文 HTTP，已在 `network_security_config.xml` 放行 `*.stdu.edu.cn`）。
  - **校园网内**：可完全匿名直连检索与查馆藏。
  - **校外网络**：OPAC 自动 302 跳转至 `webproxy.stdu.edu.cn` → `cas.stdu.edu.cn`；客户端检测到非有效 JSON/表格响应或 CAS 页面后，访问 `GET http://opac.lib.stdu.edu.cn/opac/search.php`（若响应本身已在 CAS 页则直接复用）完成 CAS 登录并重试一次（无保存账密时提示需先登录统一身份认证）。

### 2. HTTP 接口清单

#### 2.1 个人借阅统计（门户）

- **请求**：`GET https://portal.stdu.edu.cn/api/tsg/library/info`
- **响应（`error_code == 0`，`data[0]` → `LibraryBorrowStats`）**：
  - `zh` → `studentId`（空回退学号）
  - `borrowBooksNumber` → `borrowCount`（当前在借）
  - `extendedNumber` → `expiringCount`（即将到期）
  - `expiredNumber` → `expiredCount`（已超期）
  - `historyBooksNumber` → `historyCount`（历史借阅）

#### 2.2 OPAC 高级馆藏检索

- **请求**：`POST http://opac.lib.stdu.edu.cn/opac/ajax_search_adv.php`
- **请求头**：`User-Agent: <BROWSER_UA>`、`Accept: application/json, text/javascript, */*; q=0.01`、`X-Requested-With: XMLHttpRequest`、`Content-Type: application/json; charset=UTF-8`
- **请求体（JSON）**：

```json
{
  "searchWords": [
    {
      "fieldList": [
        { "fieldCode": "any", "fieldValue": "操作系统" }
      ]
    }
  ],
  "filters": [
    { "fieldName": "docTypeFacet", "values": ["01"] }
  ],
  "unionFilters": [
    { "fieldName": "locationUnionFacet", "values": ["LS-A ", "LS-B "] }
  ],
  "limiter": [],
  "sortField": "relevance",
  "sortType": "desc",
  "pageSize": 20,
  "pageCount": 1,
  "locale": "zh_CN",
  "first": true
}
```

- **枚举与特殊编码注意事项**：
  - `fieldCode`：`any`(任意词)、`02`(题名)、`03`(责任者)、`05`(ISBN)、`08`(索书号，客户端自动转大写)、`09`(出版社)。
  - `docTypeFacet`：`ALL`(传空 `filters: []`)、`01`(中文图书)、`02`(西文图书)、`11`(中文期刊)、`12`(西文期刊)。
  - `sortField`：`relevance`、`cataDate`、`pubYear`、`title`。
  - **馆藏地代码定长 5 字符（保留尾部空格）**：汇文后端对 `locationUnionFacet` 严格区分尾空格，不可 `trim()`。例如龙山校区为 `["LS-A ", "LS-B "]`；本部包含 25 个常用阅览室代码（如 `"2cml "`、`"jxk  "`、`"mj1  "`）及 34 个历史/院系代码。
  - 分页约束：`pageSize` 限 `1..50`，`pageCount >= 1`，`first = (pageCount <= 1)`。
- **响应解析（`LibrarySearchResult`）**：
  - `err == true` 抛出 `IOException(errMsg)`。
  - `total`：总命中数。
  - `content[]` → `LibraryBookItem`：`marcRecNo`、`sourceMarcRecNo`、`title`、`author`、`publisher`、`pubYear`、`callNo`、`isbn`、`docTypeName`（书名/作者/出版社清洗 HTML 标签）。
  - `facetsList[]`（筛选 `id == "locationFacet"`）→ `LibraryLocationFacet(code, name, count)`（保留 `code` 尾空格）。

#### 2.3 单书馆藏明细

- **请求**：`GET http://opac.lib.stdu.edu.cn/opac/ajax_item.php?marc_no={URLEncode(marcRecNo)}`
- **有效响应校验**：非 CAS 页、Host 不含 `webproxy.` 且 HTML 含 `id="item"` 或 `<table`。
- **HTML 表格解析（`List<LibraryHoldingItem>`）**：提取 `<tr>` 中不少于 5 列的 `<td>`（跳过表头 `索书号`/`条码号`），依次映射为 `callNo`（索书号）、`barcode`（条码号）、`volume`（年卷期）、`location`（馆藏地，含 `"龙山"` 判为龙山馆藏）、`status`（书刊状态，含 `"可借"` 且不含 `"不可"` 判为可借）。

---

## 三、龙山校区外出登记与请假（学工系统）

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/outing/StduOutingClient.kt`、`OutingModels.kt`。

对接正方学工系统（`https://xgxt.stdu.edu.cn`，上下文路径 `/zftal-xgxt-web`），支持龙山校区**当日外出登记**（`bizCode = wcdj`，允许外出与返回时间在 `06:00:00`–`21:59:59` 之间）；超过 22:00 的隔夜/请假申请通过 WebView 跳转至 `${SSO_XGXT_URL}?service=${encode(leaveApplyUrl)}`（默认 `https://xgxt.stdu.edu.cn/apply/qjsq`）。

### 1. 会话失效判定与重登

- 学工接口外层 JSON 约定：`{ "code": 0, "msg": "...", "data": ... }`（`code == 0` 为成功）。
- 会话失效判定（`isSessionExpiredResponse`）：命中 CAS 页面、非 JSON 响应、`code ∈ {401, 403, -4}` 或 `msg` 含 `"登录"`/`"超时"`。
- 重登链路：访问 `GET https://xgxt.stdu.edu.cn/zftal-xgxt-web/teacher/xtgl/index/check.zf` 换取 `JSESSIONID`；命中 CAS 页且本地有密码时自动 `submitCasLogin` 并重试原请求一次；无密码则提示点击“学工校验”。

### 2. HTTP 接口清单

#### 2.1 门户办事目录定位（匿名）

- **请求**：`GET https://portal.stdu.edu.cn/api/service/all`
- **解析**：在 `error_code == 0` 的 `data[]` 数组中优先按 `fwid == "d0c31488770a4f77acd5155e8fdff1a7"` 或 `fwdz` 以 `"/information/1/wcdj"` 结尾匹配，回退按 `fwmc == "外出登记"` 匹配，返回 `PortalServiceItem`。

#### 2.2 学工 SSO 鉴权入口

- **请求**：`GET https://xgxt.stdu.edu.cn/zftal-xgxt-web/teacher/xtgl/index/check.zf`（WebView 场景可附带 `?service=<URL编码目标地址>`）

#### 2.3 拉取表单定义与学生自动预填值

- **主请求**：`GET https://xgxt.stdu.edu.cn/zftal-xgxt-web/dynamic/form/group/wcdj/default.zf?dataId=xsxx%7C%26wcdj%7C%26sj`（原始 `dataId = "xsxx|&wcdj|&sj"`）
- **可选动态值子请求**：若响应 `data.formDataUrl` 非空，自动拼接上下文路径请求 `GET <resolvedFormDataUrl>?dataId=<data.dataId 或默认 dataId>` 并将 `data` 对象扁平化合并进预填字段。
- **表单解析规则（`OutingFormDraft`）**：
  - 提取 `formCode`（默认 `wcdj`）、`formId`、`saveUrl`（默认 `/form-manage/add/wcdj.zf`，替换 `{bizCode}`）。
  - 遍历 `groupFields[*].fields[*]`（跳过 `showType == "empty"`）：若值为 `"now"` 按 `editType == "time"` 转为 `HH:mm:ss` 或 `yyyy-MM-dd HH:mm:ss`；展示标签依次取 `defaultLabel` → 递归匹配 `options` → `dynamicValues[code去dm后缀]` → 原始值。
  - 自动补齐隐藏空字段 `jtgj`、`lxr`、`lxdh`、`fj` 与当前申请时间 `sqsj`，并读取 `wxts`（温馨提示）和 `qjsq`（请假跳转地址）。
  - 自动预填学生信息字段：`xh`（学号）、`xm`（姓名）、`xb`（性别）、`zjhm`（身份证）、`sjhm`（手机号）、`nj`、`bmdm`（学院）、`zydm`（专业）、`bjdm`（班级）、`zzmmdm`、`yld`（楼栋）、`yqs`（寝室）、`xn`、`xq`。

#### 2.4 提交外出登记

- **客户端硬校验（与服务端一致）**：
  - `wcsj`（外出时间）与 `fhsj`（预计返回时间）均须匹配正则 `^(0[6-9]|1\d|2[0-1]):[0-5]\d:[0-5]\d$`（`06:00:00`–`21:59:59`）；
  - `fhsj` 严格晚于 `wcsj`；
  - `wcly`（外出事由）与 `xxdz`（外出地点）非空。
- **请求**：`POST https://xgxt.stdu.edu.cn/zftal-xgxt-web/form-manage/add/wcdj.zf`（以 `draft.saveUrl` 为准）
- **请求头**：
  - `User-Agent: <BROWSER_UA>`
  - `Accept: application/json, text/plain, */*`
  - `X-Requested-With: XMLHttpRequest`
  - `Origin: https://xgxt.stdu.edu.cn`
  - `Referer: https://xgxt.stdu.edu.cn/information/1/wcdj`
- **表单参数（`application/x-www-form-urlencoded`）**：包含 `draft.submitFields` 全字段，确保 `sqsj` 与 `jtgj`/`lxr`/`lxdh`/`fj` 存在，并覆盖用户填写的 `wcsj`、`fhsj`、`wcly`、`xxdz`。
- **响应**：`code == 0` 返回 `msg`（空则默认 `"操作成功"`）。

#### 2.5 查询个人历史外出登记记录

- **请求**：`GET https://xgxt.stdu.edu.cn/zftal-xgxt-web/form-manage/result/wcdj.zf?currentPage={>=1}&showCount={1..50}`（默认 `currentPage = 1`、`showCount = 15`）
- **响应解析（`List<OutingRecord>`）**：兼容 `data.items` / `data.list` / `data.rows` / 顶层数组 `data`，按大小写兼容键名提取：`ID`/`id`/`dataId`、`CREATE_TIME`/`create_time`/`cjsj`/`sqsj`、`sqsj`/`SQSJ`、`wcsj`/`WCSJ`、`fhsj`/`FHSJ`、`wcly`/`WCLY`、`xxdz`/`XXDZ`。
