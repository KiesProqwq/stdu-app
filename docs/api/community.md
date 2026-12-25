# 社区后端与管理后台 API

自建社区服务由仓库内的 PHP + MySQL 后端（`server/api/`）与 Android 客户端（`CommunityApi`）共同构成，同时服务于 Android 与 iOS 双端，提供匿名活跃统计、定向消息与公告、用户反馈、公开留言室以及用户数据自主删除能力。

> 数据保留策略、上线迁移步骤及回退说明另见 [COMMUNITY_RETENTION.md](../COMMUNITY_RETENTION.md) 与 [BUILD.md](../BUILD.md)。

## 服务基本信息

| 项目 | 说明 |
| --- | --- |
| 默认 Base URL | `https://奶龙铁道大学.icu/update/api`（Punycode：`https://xn--psszg58co75h8ve4zs.icu/update/api`） |
| 公开接口入口 | `{baseUrl}/index.php?action=<action>` |
| 管理后台入口 | `{baseUrl}/admin.php`（HTML + 表单 POST） |
| 留存清理入口 | `php server/api/retention.php [--dry-run\|--apply]`（禁止 HTTP 直接访问，返回 `403`） |
| 数据库与时区 | MySQL / MariaDB（InnoDB，`utf8mb4`），PHP 与数据库会话统一使用北京时间（`Asia/Shanghai` / `+08:00`） |
| 客户端实现 | `app/src/main/java/top/kiespro/stdu/data/community/CommunityApi.kt`、`CommunityIdGenerator.kt` |
| 服务端源码 | `server/api/index.php`、`common.php`、`admin.php`、`retention.php`、`schema.sql` |

### 客户端 HTTP 配置

`CommunityApi` 基于 `SharedHttpClient.newBuilder()` 派生：

- `connectTimeout = 10s`、`readTimeout = 15s`、`writeTimeout = 15s`
- `retryOnConnectionFailure = true`
- 请求前通过 `UpdateChecker.toAsciiUrl()` 将中文国际化域名转为 Punycode
- `GET` 请求附带 `Accept: application/json`、`Cache-Control: no-cache`；`POST` 请求体为 `application/json; charset=utf-8`

---

## 身份标识与平台识别

### 匿名社区 ID 生成（`CommunityIdGenerator`）

1. 读取 Android 8+ 按应用签名隔离的 `ANDROID_ID`（去空格转小写），若长度 `< 8` 或等于已知无效值（`9774d56d682e549c`、`0000000000000000`）则跳过。
2. 计算 `SHA-256("stdu-campus-community-v1:" + cleanAndroidId)`，取前 6 字节（12 位小写十六进制）拼装为 `stdu_<12位hex>`。同一设备卸载重装后保持一致，且绝不上传原始 `ANDROID_ID`。
3. 无法获取有效 `ANDROID_ID` 时退回随机 UUID 前 12 位：`stdu_<12位hex>`。

### 服务端校验与平台推断

- **合法性正则**：`^[a-zA-Z0-9_-]{8,64}$`，且不区分大小写禁止使用保留 ID `admin_official`。
- **平台识别优先级**（`ensure_user`）：
  1. 优先根据 `user_id` 前缀模式推断：
     - `ios`：`^stdu_ios_[0-9a-f]{32}$`
     - `android`：`^stdu_[0-9a-f]{12}$`
  2. 未命中时使用请求中声明的 `platform`（POST body 优先于 URL query），仅接受 `ios` / `android`，其余记为 `unknown`。
  3. 已有用户一旦记录为 `ios` 或 `android`，后续请求不会覆盖其平台值。
- **匿名作者拉黑标识（`author_key`）**：留言列表中不向客户端暴露原始 `user_id`，而是返回 `HMAC-SHA256("guestbook-author-v1:" + user_id, secret)` 的前 16 位十六进制（`secret` 依次取 `config.php` 中的 `author_hmac_key`、`admin_token` 或默认回退值 `'stdu-guestbook'`），供客户端本地拉黑同一作者。

---

## 通用响应格式与错误码

- 请求体上限：`65536` 字节（64 KB），超限返回 `413`。
- 所有响应均带 `Content-Type: application/json; charset=utf-8` 与 `Cache-Control: no-store`。
- 成功响应：`{ "ok": true, ... }`（HTTP `200`）。
- 错误响应：`{ "ok": false, "code": "<error_code>", "error": "<中文错误提示>" }`。

| HTTP 状态码 | `code` | 触发场景 |
| --- | --- | --- |
| `400` | `bad_request` | 缺少/无效 `user_id`、参数非法、正文过短或为空、用户标识大小写不匹配 |
| `400` | `invalid_json` | POST 请求体不是合法 JSON 对象/数组 |
| `400` | `content_blocked` | 留言昵称或正文命中网址拦截规则或屏蔽词库 |
| `403` | `banned` | 用户处于封禁状态（`app_users.is_banned = 1`），无法发留言或提反馈 |
| `404` | `unknown_action` | 未知的 `action` 参数 |
| `405` | `method_not_allowed` | POST 接口使用了非 POST 方法 |
| `413` | `payload_too_large` | 请求体超过 `65536` 字节 |
| `429` | `rate_limited` | 触发冷却间隔或时间窗口内次数上限 |
| `500` | `server_error` | 数据库异常或配置缺失 |

### 限流规则总表

基于数据库表 `rate_limits`（`bucket_key` 维度，同时校验冷却时间与滑动窗口计数）：

| 接口 | 维度 Key | 最小冷却间隔 | 时间窗口上限 |
| --- | --- | --- | --- |
| `feedback_submit` | `fb:u:{user_id}` | 30 秒 | 8 次 / 小时 |
| `feedback_submit` | `fb:ip:{ip}` | 15 秒 | 20 次 / 小时 |
| `guestbook_post` | `gb:u:{user_id}` | 10 秒 | 20 次 / 小时 |
| `guestbook_post` | `gb:ip:{ip}` | 5 秒 | 40 次 / 小时 |
| `delete_my_data` | `del:ip:{ip}` | 3 秒 | 15 次 / 小时 |
| `admin.php` 登录 | `adm_login:{ip}` | 1 秒 | 15 次 / 10 分钟 |

---

## 公开客户端接口（`server/api/index.php`）

### 1. 服务健康检查

- **请求**：`GET /index.php`（不传 `action` 或 `action` 为空）
- **响应**：

```json
{
  "ok": true,
  "service": "stdu-community-api",
  "status": "ready"
}
```

---

### 2. 心跳同步与未读消息检查（`ping`）

应用启动、回到前台、切换校区或变更体验改进计划开关时调用（客户端节流间隔 `3` 分钟，校区或授权状态变化时跳过节流）。

- **请求**：`POST /index.php?action=ping`
- **请求体（JSON）**：

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `user_id` | string | 是 | 匿名社区 ID |
| `campus` | string | 否 | 校区标识；归一化规则：`benbu` / `1` / 含 `本部` → `benbu`，`longshan` / `2` / 含 `龙山` → `longshan`，默认 `longshan` |
| `app_version` | string | 否 | 应用版本号，截断至 32 字符 |
| `ux_opt_in` | boolean | 否 | 用户体验改进计划授权状态。传 `false` 时清空服务端 `app_users.device_model`、`ux_settings` 及该用户所有 `feedbacks.device_info` |
| `device_model` | string | 否 | 仅 `ux_opt_in=true` 时记录，截断至 64 字符（客户端格式：`{MANUFACTURER} {MODEL} / Android {RELEASE}`） |
| `ux_settings` | string | 否 | 仅 `ux_opt_in=true` 时记录，截断至 160 字符 |
| `legacy_user_id` | string | 否 | Android 旧版随机 ID 迁移到稳定设备哈希 ID 时传入；仅允许同为 `android` 平台且不涉及 `ios` 历史记录的事务合并 |
| `platform` | string | 否 | 可选平台声明（`ios` / `android`） |

- **响应**：

```json
{
  "ok": true,
  "unread_count": 1,
  "latest_unread": {
    "id": 42,
    "title": "反馈回复",
    "content": "你提交的反馈已有回复...",
    "is_broadcast": false,
    "is_read": false,
    "created_at": "2026-12-24 20:15:00"
  },
  "legacy_merged": false
}
```

- **服务端副作用**：
  1. Upsert `app_users` 并写入当日 `daily_active`。
  2. 故意不向客户端返回任何总用户数或 DAU 统计。
  3. 若配置 `retention_auto` 为 `true`（默认开启），注册 `register_shutdown_function('retention_after_ping')`，在响应发送后异步尝试执行每日一次的过期数据清理（每类上限 500 条）。

---

### 3. 拉取定向消息与公告（`messages`）

- **请求**：`GET /index.php?action=messages&user_id={uid}&limit={1..100}`（可选 `&platform=android|ios`）
- **可见性规则**：
  - 定向给本人的消息（`target_user_id = BINARY uid`），已读状态取 `direct_messages.is_read`；
  - 公告（`target_user_id IS NULL`）且 `target_platform = 'all'` 或等于用户平台，已读状态按 `message_reads` 表计算；
  - 若 API 目录存在 `.pause-platform-broadcasts` 哨兵文件，则所有平台均退回仅展示 `target_platform = 'all'` 的全平台公告。
- **响应**：

```json
{
  "ok": true,
  "items": [
    {
      "id": 42,
      "title": "全员通知",
      "content": "欢迎使用铁大通",
      "is_broadcast": true,
      "is_read": false,
      "created_at": "2026-12-24 12:00:00"
    }
  ],
  "unread_count": 1
}
```

---

### 4. 标记消息已读（`messages_read`）

- **请求**：`POST /index.php?action=messages_read`
- **请求体（JSON）**：

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `user_id` | string | 是 | 匿名社区 ID |
| `message_id` | integer | 否 | 大于 `0` 时仅标记该条消息；`<= 0` 或省略时标记当前所有可见消息与公告已读 |
| `platform` | string | 否 | 可选平台声明 |

- **响应**：`{ "ok": true, "unread_count": 0 }`

---

### 5. 提交用户反馈 / 举报留言（`feedback_submit`）

- **请求**：`POST /index.php?action=feedback_submit`
- **请求体（JSON）**：

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `user_id` | string | 是 | 匿名社区 ID（封禁用户返回 `403 banned`） |
| `campus` | string | 否 | 校区（`benbu` / `longshan`，默认 `longshan`） |
| `category` | string | 否 | 分类：`bug` / `suggestion` / `other`，非法值回退为 `suggestion` |
| `content` | string | 是 | 正文，最少 3 字，截断至 1000 字符 |
| `contact` | string | 否 | 选填联系方式，截断至 80 字符 |
| `app_version` | string | 否 | 应用版本号，截断至 32 字符 |
| `device_info` | string | 否 | 设备与 API 信息，截断至 100 字符；**仅当服务端 `app_users.ux_opt_in = 1` 时落库**，否则存为空串 |
| `platform` | string | 否 | 可选平台声明 |

> 客户端的公开留言举报功能（`CommunityViewModel.reportGuestbookPost`）同样复用此接口：本地立即隐藏该条留言，并以 `category = "other"`、`device_info = ""` 提交带 `[公开留言举报 #<id>]` 模板的正文。

- **响应**：`{ "ok": true, "id": 108 }`

---

### 6. 查询我的反馈记录（`feedback_list`）

- **请求**：`GET /index.php?action=feedback_list&user_id={uid}`
- **说明**：按 `id DESC` 返回该用户最近 30 条反馈及管理员回复。
- **响应**：

```json
{
  "ok": true,
  "items": [
    {
      "id": 108,
      "campus": "longshan",
      "category": "bug",
      "content": "课表刷新偶尔超时",
      "contact": "",
      "status": "replied",
      "admin_reply": "已在 1.1.4 优化重试逻辑",
      "replied_at": "2026-12-24 18:00:00",
      "created_at": "2026-12-24 10:00:00"
    }
  ]
}
```

`status` 枚举：`open`（待处理）、`replied`（已回复）、`closed`（已关闭）。

---

### 7. 分页拉取公开留言室（`guestbook_list`）

- **请求**：`GET /index.php?action=guestbook_list&user_id={uid}&page={>=1}&limit={1..50}`
  - `user_id` 可选，传入时用于计算每条留言的 `is_mine`（采用 `hash_equals` 常量时间比较，官方留言恒为 `false`）。
  - `limit` 默认 `30`，上限 `50`。
- **排序**：置顶优先，其后按 ID 倒序（`is_pinned DESC, id DESC`），自动过滤 `is_deleted = 1`。
- **响应**：

```json
{
  "ok": true,
  "items": [
    {
      "id": 501,
      "nickname": "铁大同学",
      "content": "新版本很流畅",
      "is_pinned": false,
      "is_admin": false,
      "is_mine": true,
      "author_key": "a1b2c3d4e5f60718",
      "created_at": "2026-12-24 19:30:00"
    }
  ],
  "page": 1,
  "total": 120,
  "has_more": true
}
```

---

### 8. 发布公开留言（`guestbook_post`）

- **请求**：`POST /index.php?action=guestbook_post`
- **请求体（JSON）**：

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `user_id` | string | 是 | 匿名社区 ID（封禁用户返回 `403 banned`） |
| `nickname` | string | 否 | 昵称，截断至 20 字符，为空时默认 `匿名同学` |
| `content` | string | 是 | 正文，至少 1 字，截断至 500 字符 |
| `app_version` | string | 否 | 应用版本号 |
| `device_model` | string | 否 | 设备型号（服务端仅在 `ux_opt_in = true` 时更新） |
| `platform` | string | 否 | 可选平台声明 |

- **内容审核规则（`check_guestbook_content`）**：
  1. 预处理：剥离零宽与不可见格式字符（`U+00AD`、`U+200B..U+200F`、`U+202A..U+202E`、`U+2060..U+206F`、`U+FEFF`），将全角 ASCII 与全角空格归一化为半角。
  2. **网址与 IP 拦截**：禁止协议头（`http://`/`https://`/`ftp://`/`hxxp://`）、`www.` 前缀、常见顶级域名、常见短链（`t.me`/`dwz.cn`/`bit.ly` 等）及裸 IPv4 地址（版本号如 `1.0.4` 不会被误拦）。
  3. **违禁词库**：合并内置词表、上下文敏感正则（如放行“代课老师”“打开盒子”“代跑腿”“现代写作”等正常校园词汇）以及数据库 `blocked_words` 表自定义词；对中英文均做去空格/标点混淆对抗匹配。
- **响应**：`{ "ok": true, "item": { ...GuestbookPost } }`

---

### 9. 删除本人留言（`guestbook_delete_mine`）

- **请求**：`POST /index.php?action=guestbook_delete_mine`
- **请求体（JSON）**：`{ "user_id": "<uid>", "post_id": 501 }`
- **说明**：仅允许删除本人发布的非管理员留言，执行物理删除（`DELETE FROM guestbook_posts`），同时移除对应的 `client_ip`。
- **响应**：`{ "ok": true, "deleted": true }`

---

### 10. 自主删除全部社区数据（`delete_my_data`）

- **请求**：`POST /index.php?action=delete_my_data`
- **请求体（JSON）**：`{ "user_id": "<uid>" }`
- **说明**：单事务物理删除该用户的非管理员公开留言、用户反馈、消息已读回执、定向消息、每日活跃记录。
  - 未封禁用户：删除 `app_users` 档案（`profile: true, ban_retained: false`）。
  - 已封禁用户：清空 `nickname`、`app_version`、`device_model`、`ux_opt_in`、`ux_settings`，仅保留封禁记录（`profile: false, ban_retained: true`）。
- **响应**：

```json
{
  "ok": true,
  "deleted": {
    "posts": 2,
    "feedbacks": 1,
    "messages": 3,
    "reads": 5,
    "daily": 14,
    "profile": true,
    "ban_retained": false
  }
}
```

---

## 管理后台接口（`server/api/admin.php`）

管理后台采用服务端渲染 HTML + Session Cookie 鉴权（无独立 JSON REST 接口）。

### 安全与会话机制

- Session Cookie 名：`STDU_ADMIN_SID`，有效期 7 天，`HttpOnly`、`SameSite=Lax`，HTTPS 下自动开启 `Secure`。
- 安全响应头：`Cache-Control: no-store`、`X-Frame-Options: DENY`、`X-Content-Type-Options: nosniff`、`Referrer-Policy: no-referrer`。
- 认证方式：`POST op=login`，使用 `hash_equals` 校验 `config.php` 中的 `admin_token`，通过后调用 `session_regenerate_id(true)` 并轮换 40 位 hex CSRF Token（`$_SESSION['csrf']`）。
- 除 `login` 外，所有 POST 操作均要求已登录且校验 `csrf` 字段。

### 页面视图与查询参数（`GET /admin.php`）

| 参数 | 可选值 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `tab` | `overview` / `messages` / `feedbacks` / `guestbook` / `users` | `overview` | 功能标签页 |
| `platform` | `all` / `ios` / `android` / `unknown`（`guestbook` 额外支持 `admin`） | `all` | 平台筛选 |
| `days` | `7` / `14` / `30` | `14` | 概览趋势折线图与明细天数 |
| `fb_status` | `all` / `open` / `replied` / `closed` | `all` | 反馈状态筛选 |
| `show_deleted` | `0` / `1` | `0` | 留言管理是否包含已隐藏记录 |
| `campus` | `all` / `benbu` / `longshan` | `all` | 用户列表校区筛选 |
| `activity` | `all` / `active14` / `idle14` / `churn30` | `all` | 用户列表活跃度分层 |
| `q` | 最长 64 字符 | `""` | 用户 ID / 昵称 / 备注模糊搜索 |
| `page` | `>= 1` | `1` | 页码 |
| `per_page` | `20` / `50` / `100` / `200` | `50` | 每页条数 |

### 管理操作清单（`POST /admin.php`，`application/x-www-form-urlencoded`）

| `op` | 主要参数 | 说明 |
| --- | --- | --- |
| `login` | `token` | 口令登录（受 IP 限流） |
| `logout` | `csrf` | 销毁会话退出 |
| `compose_message` | `csrf`, `target_user_id` | 预填目标用户 ID 跳转到发消息表单（避免将用户 ID 暴露在 URL 查询串与访问日志中） |
| `send_message` | `csrf`, `audience`(`user`/`all`/`ios`/`android`), `target_user_id`, `title`, `content` | 发送单人定向消息或分平台/全平台公告；成功后 `303` 重定向 |
| `delete_message` | `csrf`, `id` | 删除指定消息及对应 `message_reads` 回执 |
| `reply_feedback` | `csrf`, `id`, `reply`, `also_dm`(`1`) | 保存回复、置状态为 `replied` 并清空 `closed_at`；勾选 `also_dm` 时同步写入一条关联 `feedback_id` 的定向消息 |
| `close_feedback` | `csrf`, `id` | 置状态为 `closed` 并以 `COALESCE(closed_at, NOW())` 首次记录关闭时间（重复关闭不延期） |
| `admin_post_guestbook` | `csrf`, `nickname`, `content`, `is_pinned`(`1`) | 以 `user_id = "admin_official"`、`is_admin = 1` 发布官方留言 |
| `toggle_pin` | `csrf`, `id` | 切换公开留言置顶状态 |
| `toggle_delete_post` | `csrf`, `id` | 切换公开留言软隐藏状态（`is_deleted`） |
| `add_blocked_words` | `csrf`, `words` | 按换行或中英文逗号拆分批量添加自定义屏蔽词 |
| `delete_blocked_word` | `csrf`, `id` | 删除自定义屏蔽词 |
| `toggle_ban` | `csrf`, `user_id`, `ban_reason` | 封禁或解封用户 |
| `save_user_note` | `csrf`, `user_id`, `admin_note` | 保存管理员备注（非空自动置顶，清空取消置顶） |
| `toggle_pin_user` | `csrf`, `user_id` | 切换用户在列表中的置顶状态 |
| `purge_inactive_users` | `csrf` | 手动清理最多 500 个超过 365 天未活跃且无任何业务关联的社区身份（全平台生效） |

---

## 数据留存清理 CLI（`server/api/retention.php`）

- **命令**：
  - `php retention.php --dry-run`（默认只读预览各到期桶计数）
  - `php retention.php --apply`（执行最多 100 批事务清理，每批每类最多 500 条）
- **互斥锁**：使用 MySQL 命名锁 `GET_LOCK('stdu.retention.' + sha1(DATABASE()), 0)`，与 `ping` 触发的自动清理互斥。
- **退出码**：`0` 表示全部清理完成或预览成功；`1` 表示仍有剩余批次（`more: true`）或锁被占用（`busy: true`）；`2` 表示命令行参数错误。
- **清理条件**：
  - 反馈联系方式：`status='closed'` 且 `closed_at <= NOW() - INTERVAL 30 DAY` → 清空 `contact`。
  - 反馈整行：`status='closed'` 且 `closed_at <= NOW() - INTERVAL 180 DAY` → 删除。
  - 定向消息及回执：`target_user_id IS NOT NULL AND target_user_id <> ''` 且 `created_at <= NOW() - INTERVAL 180 DAY` → 同事务删除（不含公告）。
  - 每日活跃明细：`active_date <= CURDATE() - INTERVAL 90 DAY` → 删除。
  - 无关联僵尸身份：`user_id <> 'admin_official'`、`last_seen_at < NOW() - INTERVAL 365 DAY`、未置顶/未封禁/无备注/无封禁原因，且在其余 5 张业务表均无关联记录 → 删除。

---

## 数据库表结构（`server/api/schema.sql`）

| 表名 | 主键 | 用途与核心字段 |
| --- | --- | --- |
| `app_users` | `user_id` | 社区身份档案：`nickname`、`app_version`、`device_model`、`campus`、`platform`、`ux_opt_in`、`ux_settings`、`admin_note`、`is_pinned`、`is_banned`、`ban_reason`、`first_seen_at`、`last_seen_at` |
| `daily_active` | `(active_date, user_id)` | 每日活跃快照：`app_version`、`campus`、`platform`、`created_at` |
| `direct_messages` | `id` (自增) | 定向消息与公告：`target_user_id`（NULL 为公告）、`target_platform`（`all`/`ios`/`android`）、`feedback_id`、`title`、`content`、`is_read`、`read_at`、`created_at` |
| `message_reads` | `(message_id, user_id)` | 公告逐人已读回执：`read_at` |
| `feedbacks` | `id` (自增) | 用户反馈：`user_id`、`campus`、`category`、`content`、`contact`、`app_version`、`device_info`、`status`、`admin_reply`、`closed_at`、`replied_at`、`created_at` |
| `guestbook_posts` | `id` (自增) | 公开留言：`user_id`、`nickname`、`content`、`is_pinned`、`is_admin`、`is_deleted`、`client_ip`、`created_at` |
| `rate_limits` | `bucket_key` | 限流桶：`last_hit_at`、`hit_count`、`window_start` |
| `blocked_words` | `id` (自增，唯一键 `word`) | 管理员自定义敏感词 |
| `retention_state` | `id`（固定 `1`） | 自动留存清理调度状态：`last_success`、`retry_after` |
