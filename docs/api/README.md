# 铁大通（STDU Campus）API 总览文档

本目录系统梳理铁大通仓库中全部网络接口、自建后端、认证加密协议、Cookie 管理、第三方校园服务以及发布部署脚本涉及的远端契约。所有内容均直接核对自客户端（Kotlin）、服务端（PHP / MySQL）与运维脚本（Python / PowerShell）源码。

---

## 文档目录

| 文档 | 覆盖范围 |
| --- | --- |
| [community.md](community.md) | 自建社区后端（`server/api/`）公开接口、管理后台 `admin.php`、匿名 ID 算法、内容审核、限流、MySQL 表结构与留存清理 CLI |
| [academic-sso.md](academic-sso.md) | 铁大统一身份认证（CAS / WebProxy / 微信扫码 / WebView 人机校验接管）、Shapiro RSA 加密、跨模块 Cookie 共享与正方教务系统（课表、校历、个人信息、成绩、考试、空教室） |
| [campus-services.md](campus-services.md) | 校内业务系统：校园卡（门户一卡通接口 + 随行校园离线门禁身份码 `zj` 编解码）、图书馆（门户统计 + 汇文 OPAC 检索与馆藏）、龙山外出登记与请假（学工系统） |
| [ekta.md](ekta.md) | 第二课堂（EKTA）29 个全量接口、AES-128-ECB 报文与 `Authorization` 加密、活动分享与签到二维码解析、无感续期 |
| [xuexitong.md](xuexitong.md) | 超星学习通登录（AES-128-CBC）、通知游标分页、课程与作业 HTML 解析、分域 Cookie 隔离与 WebView 兜底、后台 30 分钟轮询 |
| [campus-life.md](campus-life.md) | 校园生活第三方服务：天猫校园饮水（MTOP 签名 + 本地 TCP 回环同步）、慧生活798 饮水、饿了么 ALSC 领水券、一合物联洗衣机、龙山食堂餐饮列表、Open-Meteo 校园实时天气与快递取件深链 |
| [update-and-deploy.md](update-and-deploy.md) | 主包与配套版更新检测（GitHub Releases + 自建镜像 `latest.json`）、流式 APK 下载器与 SHA-256 校验、在线法律文档、发版与 FTPS 部署脚本契约 |

> 补充运维文档：[构建指南](../BUILD.md) · [社区保留期限与上线流程](../COMMUNITY_RETENTION.md) · [第三方开源声明](../THIRD_PARTY_NOTICES.md)

---

## 整体网络架构

```mermaid
flowchart LR
    App["铁大通 Android 客户端<br/>SharedHttpClient / Crypto(Keystore AES-GCM)"]

    subgraph STDU["石家庄铁道大学校方系统（共享 InMemoryCookieJar）"]
        CAS["cas.stdu.edu.cn<br/>webproxy.stdu.edu.cn"]
        JW["jw.stdu.edu.cn<br/>正方教务"]
        Portal["portal.stdu.edu.cn<br/>校园卡 / 图书馆统计 / 办事目录"]
        OPAC["opac.lib.stdu.edu.cn<br/>汇文 OPAC (HTTP)"]
        XGXT["xgxt.stdu.edu.cn<br/>学工外出登记"]
        EKTA["ekta-tuanwei.stdu.edu.cn<br/>第二课堂 (独立 AES Token)"]
    end

    subgraph SelfHosted["开发者自建服务（中国香港）"]
        Comm["奶龙铁道大学.icu/update/api<br/>PHP + MySQL 社区与管理后台"]
        Mirror["奶龙铁道大学.icu/update & /legal<br/>镜像分发 / 法律文档"]
    end

    subgraph ThirdParty["第三方学习与校园生活服务"]
        XXT["chaoxing.com<br/>学习通 (独立 CookieJar)"]
        MTOP["h5api.m.taobao.com<br/>waimai-guide.ele.me<br/>天猫校园饮水与领券 (MTOP)"]
        L798["WATER_API_GATEWAY<br/>慧生活798"]
        Yihe["www.szyhznkj.net<br/>一合物联洗衣"]
        Food["zs.intequick.com<br/>龙山食堂"]
        Weather["api.open-meteo.com<br/>校园天气"]
        GitHub["api.github.com<br/>Releases 更新源"]
    end

    App --> CAS
    CAS -.共享 SSO Cookie.-> JW
    CAS -.共享 SSO Cookie.-> Portal
    CAS -.共享 SSO Cookie.-> OPAC
    CAS -.共享 SSO Cookie.-> XGXT
    App --> EKTA
    App --> Comm
    App --> Mirror
    App --> XXT
    App --> MTOP
    App --> L798
    App --> Yihe
    App --> Food
    App --> Weather
    App --> GitHub
```

---

## 全局基础设施与安全机制

| 组件 | 源码路径 | 核心职责与参数 |
| --- | --- | --- |
| 共享 HTTP 池 | `app/src/main/java/top/kiespro/stdu/data/network/SharedHttpClient.kt` | 全局 `OkHttpClient` 单例（`connect=15s`、`read=20s`、`write=15s`），各模块通过 `newBuilder()` 复用同一 `ConnectionPool` 与 `Dispatcher`；仅 `MtopClient` 与 `WaterVoucherApi` 直接使用 `HttpURLConnection` |
| 人机校验异常 | `app/src/main/java/top/kiespro/stdu/data/network/PortalHumanVerifyException.kt` | 校外访问命中 `wengine-auth/human-verify` 时抛出，触发 `StduWebLoginDialog` 人工过检并回流 Cookie |
| 本机凭据加密 | `app/src/main/java/top/kiespro/stdu/data/local/Crypto.kt` | Android Keystore（别名 `timetable_master_key`）256 位 `AES/GCM/NoPadding`，随机 12 字节 IV 前置、128 位 Tag、Base64 `NO_WRAP`，加密教务/二课/学习通密码与 Cookie（密钥失效自动重建） |
| 明文传输策略 | `app/src/main/res/xml/network_security_config.xml` | 全局默认强制 HTTPS，仅对 `stdu.edu.cn`（含子域）放行明文 HTTP（兼容 `webproxy` → `http://cas.stdu.edu.cn` 跳转及 `http://opac.lib.stdu.edu.cn`） |
| 构建期私密配置 | `app/build.gradle.kts`、`config/water.properties.example` | 读取根目录 `water.properties` 注入 `BuildConfig.WATER_API_GATEWAY` 与 `BuildConfig.WATER_API_CID`（`demo` 变体强制置空） |

---

## 全项目外部域名与鉴权速查表

| 模块 | Host / Base URL | 协议 / 传输 | 鉴权与加密机制 | 详情文档 |
| --- | --- | --- | --- | --- |
| 自建社区 API | `https://奶龙铁道大学.icu/update/api`（`xn--psszg58co75h8ve4zs.icu`） | HTTPS / OkHttp | `ANDROID_ID` 加盐 SHA-256 匿名 ID（`stdu_<12hex>`）；管理后台 Session + CSRF | [community.md](community.md) |
| 统一身份认证 & 反代 | `https://cas.stdu.edu.cn`<br>`https://webproxy.stdu.edu.cn`<br>`https://webvpn.stdu.edu.cn` | HTTPS（允许校内 HTTP 跳转） / OkHttp | Shapiro RSA（反序密码） / 微信扫码（`open.weixin.qq.com`） / WebView Cookie 回流 | [academic-sso.md](academic-sso.md) |
| 正方教务系统 | `https://jw.stdu.edu.cn`（可配置） | HTTPS / OkHttp | 共享 CAS SSO Cookie；直连回退为 `RSA/ECB/PKCS1Padding` + `csrftoken` | [academic-sso.md](academic-sso.md) |
| 门户（校园卡 / 图书馆统计 / 办事目录） | `https://portal.stdu.edu.cn` | HTTPS / OkHttp | 共享 CAS SSO Cookie（`/api/service/all` 支持匿名） | [campus-services.md](campus-services.md) |
| 汇文图书馆 OPAC | `http://opac.lib.stdu.edu.cn` | HTTP / OkHttp | 校园网免登；校外自动走 `webproxy` + CAS Cookie | [campus-services.md](campus-services.md) |
| 学工外出登记 | `https://xgxt.stdu.edu.cn/zftal-xgxt-web` | HTTPS / OkHttp | 共享 CAS SSO Cookie（`check.zf` 换取 `JSESSIONID`） | [campus-services.md](campus-services.md) |
| 第二课堂（EKTA） | `https://ekta-tuanwei.stdu.edu.cn/api/app/client/v1` | HTTPS / OkHttp | 无状态 AES-128-ECB（`stdux#Client2212`）加密 `Authorization`、`params` 与响应体 | [ekta.md](ekta.md) |
| 超星学习通 | `https://passport2.chaoxing.com`<br>`https://notice.chaoxing.com`<br>`https://mooc1.chaoxing.com` | HTTPS / OkHttp（双客户端手动 5 跳重定向） | AES-128-CBC（`u2oh6Vu^HWe4_AES`）账密登录或 WebView 采集分域 `XuexitongCookieJar` | [xuexitong.md](xuexitong.md) |
| 天猫校园饮水 | `https://h5api.m.taobao.com/h5/` | HTTPS / `HttpURLConnection` | MTOP v2.7.2（`appKey=12574478`，`_m_h5_tk` + MD5 签名）+ `cookie2`（本机 `127.0.0.1:42741` 回环或手动导入） | [campus-life.md](campus-life.md) |
| 慧生活798 饮水 | `BuildConfig.WATER_API_GATEWAY` | HTTPS / OkHttp | 短信登录 MD5 加盐签名 + 裸 `Authorization: <token>` | [campus-life.md](campus-life.md) |
| 天猫校园领水券 | `https://waimai-guide.ele.me/h5/` | HTTPS / `HttpURLConnection` | MTOP v2.7.3（MD5 签名 + `asac` 头）+ WebView 采集 `ele.me` Cookie | [campus-life.md](campus-life.md) |
| 一合物联洗衣 | `https://www.szyhznkj.net/xcxInterface/app` | HTTPS / OkHttp | 请求头 `accTel` + 北京时间 + MD5 大写签名；登录密码 AES-128-ECB | [campus-life.md](campus-life.md) |
| 龙山食堂餐饮 | `https://zs.intequick.com/app/wxapp.php` | HTTPS / OkHttp | 无鉴权（微擎 `we7_wmall` 公开搜索接口） | [campus-life.md](campus-life.md) |
| 校园实时天气 | `https://api.open-meteo.com/v1/forecast` | HTTPS / OkHttp | 无鉴权（15 分钟本地 + 内存二级缓存） | [campus-life.md](campus-life.md) |
| 应用更新与法律页 | `https://api.github.com`<br>`https://xn--psszg58co75h8ve4zs.icu` | HTTPS / OkHttp | 客户端公开只读；发版脚本用 GitHub Bearer Token、部署脚本用 FTPS（可选证书 SHA-256 指纹锁）+ 一次性请求头令牌 | [update-and-deploy.md](update-and-deploy.md) |
