# 校园生活与第三方服务 API

本文档总结铁大通对接的校园生活第三方接口，包括饮水服务（天猫校园 MTOP、慧生活798、淘宝闪购/饿了么领水券）、一合物联（颐和）洗衣机、龙山食堂餐饮列表、校园实时天气（Open-Meteo）以及快递取件深链跳转。

---

## 一、天猫校园饮水服务（MTOP 协议）

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/water/MtopClient.kt`、`WaterApi.kt`、`DeviceIdParser.kt`、`WaterSessionImport.kt`。

### 1. MTOP 网关与签名协议（`MtopClient`）

- **底层传输**：使用 `java.net.HttpURLConnection`（`GET`），`connectTimeout = 15s`、`readTimeout = 15s`。
- **网关前缀**：`https://h5api.m.taobao.com/h5/`
- **固定常量**：`appKey = "12574478"`、`jsv = "2.7.2"`、`front-app-ver = "1.1.0"`、`TOKEN_COOKIE = "_m_h5_tk"`。
- **请求头**：
  - `User-Agent`：`Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36`
  - `Referer`：`https://share.confong.cn/`
  - `Accept`：`application/json`
  - `front-app-ver`：`1.1.0`
  - `Cookie`：内存 Cookie Map 拼接（非空时发送）
- **签名算法**：
  1. 提取令牌：`token = cookies["_m_h5_tk"]?.substringBefore('_')?.trim() ?: ""`（首次握手为空串）。
  2. 将请求体 Map 序列化为无空格紧凑 JSON `data`（`WaterJson.stringify`，整值 `Double` 输出为整数）。
  3. 计算 `sign = MD5_LOWER_HEX(UTF-8("$token&$t&$appKey&$data"))`（`t` 为毫秒时间戳）。
- **请求 URL 格式**：
  ```text
  GET https://h5api.m.taobao.com/h5/{api}/{v}/?jsv=2.7.2&appKey=12574478&t={t}&sign={sign}&api={api}&v={v}&type=originaljson&dataType=json&data={URLEncode(data)}
  ```
- **Cookie 吸收与会话保护**：
  - 自动吸收响应 `Set-Cookie` 更新 `_m_h5_tk`；但当已有非空 `cookie2` 时，**仅允许 `domain=confong.cn` 或 `.confong.cn` 的非空 `Set-Cookie` 覆盖 `cookie2`**，防止 `.taobao.com` 覆盖校园会话。
- **自动重试与错误码**：
  - 响应 `ret[0]` 以 `"SUCCESS"` 开头即成功。
  - 遇到 `FAIL_SYS_TOKEN_EMPTY`、`FAIL_SYS_TOKEN_EXOIRED`（上游拼写）、`FAIL_SYS_TOKEN_EXPIRED`、`FAIL_SYS_ILLEGAL_ACCESS` 时使用新吸收的 `_m_h5_tk` 自动重签重试（最多重试 2 次，总计 3 次尝试）。
  - 会话失效码：`FAIL_SYS_SESSION_EXPIRED`、`CM_FAIL_BIZ_USER_NOT_LOG_IN`、`GET_CAMPUS_USER_ERROR`。

### 2. MTOP 饮水接口清单（`TmallWaterApi`，均为 `v = 1.0`）

公共业务常量：`isv = "CAMPUS"`、`businessType = "WASH_AND_CARE"`、`paymentChannel = "TMXY_APP"`、`deviceType = "DRINKING_MACHINE"`、`DEFAULT_MAX_OUT_WATER_AMOUNT = 200`（分）。

| 客户端方法 | MTOP `api` | `data` 参数结构 | 响应解析 |
| --- | --- | --- | --- |
| `deviceInfo(query)` | `mtop.tmall.campus.share.applet.general.device.info` | `{"requestType":"DEVICE_INFO_GET","requestJson":"{\"isv\":\"CAMPUS\",\"businessType\":\"WASH_AND_CARE\",\"resNo\":\"<query>\",\"paymentChannel\":\"TMXY_APP\"}"}` | 解析 `$.data.data.deviceResponse`（设备编号/名称/楼宇/校区/在线状态/故障信息/最大预扣金额）、`bizTimeConfig.isInBusinessTime`、`deviceBusinessAttributeDTO.isv`，计算 `unlockable` |
| `fetchUsableCoupons(info)` | `mtop.tmall.campus.share.water.coupon.list.get` | `{"requestType":"WATER_COUPON_INSTANCE_LIST","requestJson":"<innerJSON>"}`（含 `orderTypeCode="SERVICE_ORDER"`、`resNo`、`deviceId`、`deviceType`、`isv`、`maxOutWaterAmount` 及可选 `campusAreaCode`） | 依次从 `data.data.response.canUseList` / `data.response.canUseList` / `data.data.canUseList` / `data.canUseList` 解析可用水券并构建 `promotionDetail`（兑换券 `EXCHANGE_COUPON` 按 `ALL_FREE` 或实付金额计算 `promotionFee` 分值） |
| `start(resNo, ...)` | `mtop.tmall.campus.share.applet.device.water.start` | `deviceId`, `paymentChannel="TMXY_APP"`，可选 `promotionDetailDTOListStr`（单元素列表 JSON）或 `smartSelectCoupon=true`、可选 `deviceConsumeSourceStr`（默认 `"FAST_START"`） | 返回 `$.data.isvOrderId`、`$.data.shareServiceInfoId` 及原始响应体 |
| `stop(resNo)` | `mtop.tmall.campus.share.applet.device.water.stop` | `{"deviceId": "<resNo>"}` | 返回原始响应体 |
| `probeCampusSession()` | `mtop.tmall.campus.member.app.user.get` | `{}` | 探测会话有效性，返回 `CampusProbeResult.Ok` 或带排查指引的 `Failed` |

### 3. 本地回环会话同步与二维码解析

- **本地 TCP 回环同步（`CookiePuller`）**：向配套版 `com.tmall.campus.and` 暴露的本机 `127.0.0.1:42741` 发送 `"fktm-cookie-pull-v1\n"`（连接超时 `2.5s`、读超时 `5s`、响应上限 `256 KiB`），读取 JSON Cookie（`READ_TIMEOUT` 或空响应时 400ms 后重试一次），校验必须含非空 `cookie2`。
- **手动导入格式（`WaterSessionImport.parseManualCookies`）**：支持 `{"cookies":{...}}`、扁平 JSON 对象、`Cookie: k=v; ...` 字符串或长度 `>=16` 的裸 `cookie2` 令牌。
- **设备码识别（`QrCodec` / `DeviceIdParser`）**：
  - 天猫校园特征：含 `confong.cn`/`tmallcampus`/`devicecode=` 或匹配 `tmxy\d{8,24}`；提取顺序为查询参数 `id`/`devicecode`/`resno`/`deviceid` → `tmxy\d{8,24}` → 纯数字 `\d{6,24}`。
  - 慧生活798 特征：含 `hnkzy.com`/`ilife798`、`ilife://` 前缀或 `[?&#]did=`；桌面组件绑定前缀约定：天猫校园用 `"tmall:<id>"`，慧生活798 用裸 `<id>`。

---

## 二、慧生活798 饮水服务（`Life798WaterApi`）

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/water/Life798WaterApi.kt`、`config/water.properties.example`。

### 1. 构建配置、认证与请求头

- **构建配置**：从根目录 `water.properties` 注入 `BuildConfig.WATER_API_GATEWAY`（须以 `https://` 开头）与 `BuildConfig.WATER_API_CID`（非空校验，`demo` 构建强制置空）。
- **OkHttpClient**：`SharedHttpClient.newBuilder()` 派生，`connectTimeout = 15s`、`readTimeout = 20s`、`retryOnConnectionFailure = false`。
- **普通业务请求头**（除 `/acc/login` 外）：
  - `ApplicationType`: `"1,1"`（App 端，传 `app = false` 时为 `"1,5"`）
  - `VersionCode`: `"3.1.9"`
  - `User-Agent`: `"Android_ilife798_3.1.9"`
  - `Content-Type`: `"application/json"`
  - `Accept-Language`: `"zh-Hans-CN;q=1"`
  - `Authorization`: `<token>`（裸令牌，无 `Bearer` 前缀）
- **登录请求头（模拟 iOS 3.1.9）**：仅发送 `VersionCode: 3.1.9`、`User-Agent: iLife798/3.1.9 (iPhone; iOS 17.0; Scale/3.00) iOS_ilife798_3.1.9`、`Content-Type: application/json`。
- **登录签名算法**：`sign = MD5_LOWER_HEX("authCode=$code&un=$phone" + "aB3dF6hJ9kL2nP5rT8wY1eG4iM7oQ0v")`。

### 2. HTTP 接口清单（Base：`BuildConfig.WATER_API_GATEWAY`）

| 方法 | 路径 | 鉴权 / 参数 | 响应与说明 |
| --- | --- | --- | --- |
| `GET` | `/captcha/?s={key}&r={nowMs}` | 无 | 返回图形验证码图片字节流 |
| `POST` | `/acc/login/code` | JSON: `{"un": phone, "authCode": graph, "s": key}` | 发送短信验证码 |
| `POST` | `/acc/login?sign={md5}` | iOS 请求头；JSON: `{"authCode": code, "un": phone}` | 返回 `$.data.al.token` |
| `GET` | `/ui/app/master` | `Authorization` | 校验 `$.data.account != null`（空抛 `WaterSessionExpired`）；返回去重后的 `$.data.favos[]`（`id`, `name`） |
| `GET` | `/dev/favo?did={id}&remove=0` | `Authorization` | 收藏/绑定设备 |
| `GET` | `/qr/use?id={id}` | `Authorization` | 将扫码 ID 解析为真实设备 ID（`$.data.dev.id`，失败回退原 ID） |
| `GET` | `/ui/app/dev/status?did={id}&more=false` | `Authorization` | 解析 `$.data.device.status`（`link`，`0`=离线）与 `gene.status`（`98`=停用，`99` 且在线=可用） |
| `GET` | `/dev/start?did={id}&upgrade=true&ptype={91}&args=&rcp=false&cnt=1` | `Authorization` | 下发启水指令（默认 `ptype = 91`） |

### 3. 业务错误码

HTTP `401` 或 JSON `code` 为 `-99`/`-21` 抛出 `WaterSessionExpired`；其余已知错误码：`-88`（未完成代扣签约）、`-87`（代扣签约已过期）、`-52`（账户欠费）、`-20`（未绑定一卡通）、`-19`（设备准备中）、`-82`（未完成支付）。

---

## 三、天猫校园专享饮水券（饿了么 ALSC MTOP）

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/water/WaterVoucherApi.kt`、`app/src/main/java/top/kiespro/stdu/ui/water/VoucherWebLoginDialog.kt`。

### 1. 网关、请求格式与 Cookie 采集

- **底层传输**：`HttpURLConnection` `POST`（`application/x-www-form-urlencoded`，正文 `data=<URLEncode(payload)>`），超时 `15s/15s`。
- **网关**：`https://waimai-guide.ele.me/h5/{api}/1.0/?jsv=2.7.3&appKey=12574478&t={t}&sign={sign}&api={api}&v=1.0&type=originaljson&dataType=json&ttid=H5@Web_android_11.25.6`（签名复用 `MtopClient.sign`）。
- **固定请求头**：`User-Agent`（含 `AliApp(TB/10.30.0)`）、`Referer: https://tb.ele.me/`、`Origin: https://tb.ele.me`、`x-ele-ua`（含 `H5Version/11.25.6`、经纬度 `38.0816 / 114.5152`）、`x-decode-ua: false`；查券与领券额外携带 `asac: 2A20B259IKRJS99WQ6SC3Q`。
- **保护 Cookie**：`SID`、`USERID`、`cookie2`、`unb`、`munb` 不允许被空值 `Set-Cookie` 覆盖。
- **会话失效判定**：`FAIL_SYS_SESSION_EXPIRED`、`FAIL_SYS_ILLEGAL_ACCESS` 或 `$.data.errorCode == "000502"` → 抛出 `VoucherSessionExpired`。
- **WebView 登录接管（`VoucherWebLoginDialog`）**：主入口 `https://h5.ele.me/login/#/?from=https%3A%2F%2Ftb.ele.me%2F`（备用 `https://tb.ele.me/wow/msite/act/login`），拦截非 `http/https` Scheme，采集 `ele.me`、`h5.ele.me`、`tb.ele.me`、`waimai-guide.ele.me` 及当前 `ele.me` 域 Cookie。

### 2. MTOP 领券接口（`v = 1.0`）

场景常量：`shortCode = "e4b4863348aa4b01bb05c3f768bec414"`、`DEFAULT_PLAN_ID = "60003951"`、`SPM_AB = "a2f6g.33780595"`、默认坐标 `38.0816, 114.5152`。

| 客户端方法 | MTOP `api` | 核心 `data` 字段 | 响应处理 |
| --- | --- | --- | --- |
| `checkSession()` | `mtop.alsc.user.session.ele.check` | `{}` | 返回 `$.data.value.localId`（回退 `havanaId`），失效返回 `null` |
| `fetchPlanId()` | `mtop.alibaba.alsc.guide.delivery.pageinfo.query` | `scene`, `extend`（含 `PAGE_REFERER_URL` 与 `contentFormat="json"`）, `experimentInfo="{}"`, `latitude`, `longitude` | 从组件 `@ali/ad-weex-mod-student-combined-rights` 提取 `data.tmWaterCoupon.deliveryPlanId`，失败回退 `"60003951"` |
| `queryVoucher(planId, userId)` | `mtop.alibaba.o2o.alsc.play.delivery.et`（带 `asac` 头） | `identityId`, `shortCode`, `spm="a2f6g.33780595.tm-water-coupon"`, `planId`, `latitude`, `longitude`, `extend`, `experimentInfo` | 解析 `$.data.result.result`：`isHide`、`hasDrawCoupon`、`mainHeadline`、`subHeadline` |
| `drawVoucher(planId, userId)` | `mtop.alibaba.o2o.alsc.play.draw.v2`（带 `asac` 头） | 同上 + `action="draw"`, `spm="a2f6g.33780595"` | `code ∈ {"200","201"}` 为成功；`msg` 含 `已领`/`上限`/`重复` 视为 `alreadyClaimed` |

---

## 四、一合物联（颐和）洗衣机 API（`YiheLaundryApi`）

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/laundry/YiheLaundryApi.kt`。

### 1. 基础配置、签名与密码加密

- **Base URL**：`https://www.szyhznkj.net/xcxInterface/app`（所有接口均为 `POST`，`Content-Type: application/json; charset=utf-8`）。
- **OkHttpClient**：`connectTimeout = 12s`、`readTimeout = 15s`、`writeTimeout = 15s`。
- **请求头签名（`Authorization`）**：
  - 时间戳 `timeStamp`：北京时间 `yyyyMMddHHmmss`。
  - `tel = accTel.ifBlank { "0" }`。
  - `sign = MD5_UPPER_HEX(UTF-8("accTel=$tel&timeStamp=$timeStamp&key=appYhznkjyxgs2505"))`。
  - 请求头格式：`Authorization: accTel=$tel&timeStamp=$timeStamp&sign=$sign`。
- **密码加密**：`AES/ECB/PKCS5Padding`，密钥 `P12appYhznkjyxgs`（16 字节 UTF-8），标准 Base64 输出。
- **响应外层与单位**：`{ "code": 0, "msg": "...", "error": "...", "data": ... }`（`code != 0` 抛 `YiheApiException`）；余额与价格单位均为 **厘**（`1/1000` 元，总余额 = `accMr + accMg`）；`accStatusId == 2` 表示已销户。默认铁大运营商 ID `DEFAULT_STDU_ISP_ID = 1999`。

### 2. HTTP 接口清单

| 客户端方法 | 路径 | 请求体 JSON | 关键响应字段 / 说明 |
| --- | --- | --- | --- |
| `getDevParaByMac` | `/getDevParaByMac` | `{"accTel": Long(0), "ispId": Int(0), "devMac": String}` | `devid`, `ispid`, `ispname`, `areaname`, `devname`, `txtypeid`(2=4G), `listmoney`(逗号分隔厘), `descript`(模式名，1-based `chooseIdx`) |
| `getDeviceStatus` | `/getDeviceStatus` | `{"accTel": Long(0), "ispId": Int, "devMac": String}` | `isUse`(非 `"0"` 可用), `statusId`(`"1"` 在线), `useId`(0空闲/1使用中/2故障), `errId`(0正常), `onLineDt`, `lastXfDt`, `lastAccId` |
| `sendSmsCode` | `/aliMsgSend` | `{"accTel": Long}` | 发送登录短信验证码 |
| `loginBySms` | `/appMsgLogin` | `{"accTel": Long, "msgCode": String}` | 返回 `YiheAccount`（允许 `retCode` 为 `0` 或 `1`） |
| `loginByPassword` | `/appTelLogin` | `{"accTel": Long, "accPwd": "<AES_Base64>"}` | 返回 `YiheAccount`（要求 `retCode == 0`） |
| `queryAccountInfo` | `/appQryTelInfo` | `{"accTel": Long, "ispId": Int, "accId": Int}` | 刷新账户余额与状态 |
| `bindIsp` | `/appBindIsp` | `{"accTel": Long, "ispId": Int, "accId": Int}` | 绑定校区运营商 |
| `createOrder` | `/createXfOrder` | `{"devMac": String, "ispId": Int, "accId": Int, "devId": Int, "chooseIdx": Int}` | 创建并启动洗衣订单，返回 `orderId`（回退 `xfOrderId`） |
| `downQueryCmd` | `/downQueryCmd` | `{"ispId": Int, "devId": Int, "devMac": String}` | 下发 4G 设备心跳查询指令，用于核对 `onLineDt` 是否推进 |
| `cancelOrder` | `/cancelXfOrder` | `{"accTel": Long, "devMac": String, "ispId": Int, "devId": Int, "orderId": Int\|String}` | 取消订单 |
| `stopOrder` | `/stopXfOrder` | `{"accTel": Long, "devMac": String, "ispId": Int, "devId": Int, "orderId": Int\|String}` | 提前终止订单 |

### 3. 辅助规则与支付宝小程序跳转

- **设备 MAC 提取（`parseDevMac`）**：正则 `(?i)(?:^|[?&]name=|\b)(YH[A-Z0-9]{6,20})(?:$|[&#\s])`，统一转大写。
- **支付宝小程序 Scheme**：
  - 直连：`alipays://platformapi/startapp?appId=2018121762556958&page=pages/index/index&clearTop=true&query=query%3D<encode("ver=h5App&qrCode=" + encode("https://www.szyhznkj.net/minapp?name=<devMac>"))>&_t=<nowMs>`
  - 网页回退：`https://ds.alipay.com/?scheme=<encode(directScheme)>`（默认缺省 MAC `YH2436000903`）。

---

## 五、龙山食堂餐饮列表 API（`LongshanFoodApi`）

> 源码位置：`app/src/main/java/top/kiespro/stdu/data/food/LongshanFoodApi.kt`。

- **接口**：`GET https://zs.intequick.com/app/wxapp.php`（匿名，无需登录；微擎 `we7_wmall` 小程序接口）。
- **OkHttpClient**：`connectTimeout = 10s`、`readTimeout = 12s`。
- **请求头**：桌面 Chrome `User-Agent` + `Accept: application/json, text/plain, */*`。
- **查询参数**：
  - 固定参数：`i=1`、`m=we7_wmall`、`c=entry`、`do=mobile`、`lang=zh-cn`、`ctrl=wmall`、`ac=home`、`op=search`、`ta=index`、`from=wxapp`、`device=wxapp`、`u=wxapp`、`lv=v6`、`lat=37.882035`、`lng=114.368983`、`child_id=0`
  - 分页与分类：`cid=0`（全部分类；食堂分类 ID：`1194` 一楼、`1195` 二楼、`1196` 四楼）、`page`（`1..min(pagetotal, 10)`）、`psize=100`
- **响应与客户端规则**：
  - 校验 `$.message.errno == 0`，从 `$.message.message.stores` 读取 `pagetotal` 与 `stores[]`（`id`, `title`, `address`, `score`, `sailed`, `send_price`, `delivery_price`, `business_hours_cn`, `is_in_business`, `is_rest`, `cate_parentid1`, `cate_parentid2`），跨页按 `id` 去重。
  - `LongshanFoodRules` 自动过滤非营业/休息店铺及黑名单（ID `20191` / 店名 `"金铲铲小馆"`）。

---

## 六、校园实时天气 API（`WidgetWeather`）

> 源码位置：`app/src/main/java/top/kiespro/stdu/widget/WidgetWeather.kt`。

- **接口**：
  ```text
  GET https://api.open-meteo.com/v1/forecast?latitude=38.078&longitude=114.513&current=temperature_2m,weather_code&minutely_15=precipitation&forecast_minutely_15=8&timezone=Asia%2FShanghai
  ```
- **OkHttpClient**：`SharedHttpClient.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()`（匿名免鉴权）。
- **响应解析**：
  - `current.temperature_2m` 四舍五入为整数温度、`current.weather_code` 映射 WMO 天气图标与中文描述。
  - 遍历 `minutely_15.precipitation` 前 8 个 15 分钟切片（未来 2 小时），首个降水量 `> 0.05` mm 的索引 `idx` 换算为 `rainMinutes = idx * 15`（`0` 表示正在下雨，全未超过则为 `null`）。
- **缓存与并发**：首页与桌面小组件共用 **15 分钟**内存 + SharedPreferences（`widget_weather_cache`）二级缓存，使用协程 `Mutex` 合并并发刷新。

---

## 七、快递取件深链跳转（`PickupLauncher`）

> 源码位置：`app/src/main/java/top/kiespro/stdu/ui/misc/PickupLauncher.kt`、`PickupShortcutActivity.kt`。

不发起后端 API 请求，按“目标 App 指定 `appUris` → 目标 App 打开 `webUri` → 系统浏览器打开 `webUri`”顺序回退跳转：

| 目标 | 包名 | App Deep Link（按优先级） | Web 回退 URL |
| --- | --- | --- | --- |
| 拼多多身份码（可固定桌面） | `com.xunmeng.pinduoduo` | `pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11&refer_page_name=login&refer_page_sn=10169`<br>`pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11`<br>`pinduoduo://com.xunmeng.pinduoduo/mdkd/package` | `https://m.pinduoduo.net/mdkd/package?entry_source=18&extra_params=from_wx_jump%3D1&p_channel=0` |
| 拼多多待取件 | `com.xunmeng.pinduoduo` | `pinduoduo://com.xunmeng.pinduoduo/mdkd/package` | 同上 |
| 淘宝身份码（可固定桌面） | `com.taobao.taobao` | `taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code%3Fx-ssr%3Dtrue`<br>`tbopen://m.taobao.com/tbopen/index.html?...`（同上 `h5Url`） | `https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code?x-ssr=true` |
