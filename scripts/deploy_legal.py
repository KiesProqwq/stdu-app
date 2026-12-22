#!/usr/bin/env python3
"""Render canonical Android/iOS legal text docs into static HTTPS pages and deploy via FTP."""
from __future__ import annotations

import argparse
import datetime as dt
import ftplib
import html
import io
import os
import re
import secrets
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(Path(__file__).resolve().parent))
import deploy_api  # noqa: E402

ANDROID_ASSETS = ROOT / "app" / "src" / "main" / "assets"
DEFAULT_IOS_RESOURCES = Path(r"D:\IOSAPP\stdu-app-ios\StduApp\Resources")
SITE_ORIGIN = os.environ.get("LEGAL_SITE_ORIGIN", "https://xn--psszg58co75h8ve4zs.icu").rstrip("/")
LEGAL_PREFIX = "/legal"
CONTACT_EMAIL = os.environ.get("LEGAL_CONTACT_EMAIL", "1511936608@qq.com")
OPERATOR_DISPLAY = os.environ.get("LEGAL_OPERATOR_NAME", "KiesPro（个人独立开发者）").strip()
SERVER_REGION = os.environ.get("LEGAL_SERVER_REGION", "中国香港").strip()
APP_ICP_NUMBER = os.environ.get("LEGAL_APP_ICP", "").strip()
WEB_ICP_NUMBER = os.environ.get("LEGAL_WEB_ICP", "").strip()
DOC_VERSION = "v1.1"
DOC_DATE = "2026 年 12 月 21 日"

DOCS = [
    ("privacy", "PrivacyPolicy.txt", "隐私政策"),
    ("privacy-lists", "PrivacyLists.txt", "个人信息与第三方清单"),
    ("terms", "UserAgreement.txt", "用户协议"),
    ("notice", "UnofficialNotice.txt", "第三方非官方应用声明"),
]

URL_RE = re.compile(r"(https://[^\s，。；、）)<>\"']+)")
EMAIL_RE = re.compile(r"([a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,})")
BOLD_RE = re.compile(r"\*\*(.+?)\*\*")

BASE_CSS = """
:root {
  color-scheme: light dark;
  --bg: #f6f7f9;
  --card: #ffffff;
  --ink: #14171c;
  --muted: #5c6573;
  --line: #e3e7ee;
  --brand: #1b7f5a;
  --brand-soft: rgba(27, 127, 90, 0.10);
  --warn-bg: rgba(217, 119, 6, 0.10);
  --warn-ink: #92400e;
}
@media (prefers-color-scheme: dark) {
  :root {
    --bg: #0f1216;
    --card: #171c22;
    --ink: #eef2f6;
    --muted: #9aa5b4;
    --line: #28313d;
    --brand: #3cc68f;
    --brand-soft: rgba(60, 198, 143, 0.14);
    --warn-bg: rgba(245, 158, 11, 0.14);
    --warn-ink: #fcd34d;
  }
}
* { box-sizing: border-box; }
body {
  margin: 0;
  font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", "Segoe UI", sans-serif;
  background: var(--bg);
  color: var(--ink);
  line-height: 1.75;
  -webkit-font-smoothing: antialiased;
}
a { color: var(--brand); text-decoration: none; word-break: break-word; }
a:hover { text-decoration: underline; }
.topbar {
  position: sticky;
  top: 0;
  z-index: 10;
  background: color-mix(in srgb, var(--card) 88%, transparent);
  backdrop-filter: blur(12px);
  border-bottom: 1px solid var(--line);
}
.topbar-inner {
  max-width: 820px;
  margin: 0 auto;
  padding: 12px 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.brand {
  font-weight: 700;
  font-size: 16px;
  color: var(--ink);
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.nav {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 14px;
}
.nav a { color: var(--muted); font-weight: 500; }
.nav a[aria-current="page"] { color: var(--brand); font-weight: 600; }
.wrap {
  max-width: 820px;
  margin: 0 auto;
  padding: 28px 20px 64px;
}
.card {
  background: var(--card);
  border: 1px solid var(--line);
  border-radius: 16px;
  padding: 26px 24px;
  margin-bottom: 20px;
}
.badge {
  display: inline-block;
  font-size: 12px;
  font-weight: 600;
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--brand-soft);
  color: var(--brand);
}
.notice-bar {
  background: var(--warn-bg);
  color: var(--warn-ink);
  border-radius: 12px;
  padding: 12px 15px;
  font-size: 14px;
  margin: 14px 0 0;
}
h1 { margin: 8px 0 6px; font-size: 26px; line-height: 1.3; }
h2 { margin: 24px 0 10px; font-size: 18px; line-height: 1.4; }
h3 { margin: 16px 0 8px; font-size: 15px; }
p { margin: 10px 0; font-size: 15px; }
ul { margin: 10px 0; padding-left: 20px; }
li { margin: 7px 0; font-size: 15px; }
.meta { color: var(--muted); font-size: 14px; margin: 0 0 14px; }
.tabs {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin: 16px 0 4px;
}
.tab {
  display: inline-block;
  padding: 6px 14px;
  border-radius: 999px;
  border: 1px solid var(--line);
  font-size: 13px;
  font-weight: 600;
  color: var(--ink);
  background: var(--bg);
}
.tab.active {
  background: var(--brand);
  border-color: var(--brand);
  color: #fff;
}
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(230px, 1fr));
  gap: 14px;
  margin-top: 14px;
}
.tile {
  display: block;
  background: var(--bg);
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 16px;
  color: var(--ink);
}
.tile:hover { border-color: var(--brand); text-decoration: none; }
.tile strong { display: block; font-size: 15px; margin-bottom: 4px; color: var(--ink); }
.tile span { display: block; font-size: 13px; color: var(--muted); }
.kv {
  width: 100%;
  border-collapse: collapse;
  margin-top: 10px;
  font-size: 14px;
}
.kv th, .kv td {
  text-align: left;
  padding: 10px 8px;
  border-bottom: 1px solid var(--line);
  vertical-align: top;
}
.kv th { width: 130px; color: var(--muted); font-weight: 600; }
footer {
  margin-top: 28px;
  color: var(--muted);
  font-size: 13px;
  text-align: center;
}
@media (max-width: 560px) {
  .card { padding: 20px 16px; }
  h1 { font-size: 22px; }
  .kv th { width: 96px; }
}
""".strip()


def linkify(text: str) -> str:
    escaped = html.escape(text)
    escaped = BOLD_RE.sub(r"<strong>\1</strong>", escaped)
    escaped = URL_RE.sub(lambda m: f'<a href="{m.group(1)}" rel="noopener">{m.group(1)}</a>', escaped)
    escaped = EMAIL_RE.sub(lambda m: f'<a href="mailto:{m.group(1)}">{m.group(1)}</a>', escaped)
    return escaped


def render_doc_body(raw_text: str) -> tuple[str, str, str]:
    lines = [line.strip() for line in raw_text.replace("\r\n", "\n").splitlines() if line.strip()]
    title = lines[0] if lines else "铁大通说明文档"
    subtitle = lines[1] if len(lines) > 1 else ""
    parts: list[str] = []
    in_list = False
    for line in lines[2:]:
        if line.startswith("•"):
            if not in_list:
                parts.append("<ul>")
                in_list = True
            item = line.lstrip("•").strip()
            parts.append(f"<li>{linkify(item)}</li>")
            continue
        if in_list:
            parts.append("</ul>")
            in_list = False
        if len(line) >= 2 and line[1] == "、":
            parts.append(f"<h2>{html.escape(line)}</h2>")
        else:
            parts.append(f"<p>{linkify(line)}</p>")
    if in_list:
        parts.append("</ul>")
    return title, subtitle, "\n".join(parts)


def page_shell(page_title: str, description: str, active_nav: str, body_html: str) -> bytes:
    nav_items = [
        ("index", f"{LEGAL_PREFIX}/", "总览"),
        ("privacy", f"{LEGAL_PREFIX}/privacy.html", "隐私政策"),
        ("privacy-lists", f"{LEGAL_PREFIX}/privacy-lists.html", "信息与第三方清单"),
        ("terms", f"{LEGAL_PREFIX}/terms.html", "用户协议"),
        ("notice", f"{LEGAL_PREFIX}/notice.html", "非官方声明"),
        ("support", f"{LEGAL_PREFIX}/support.html", "技术支持"),
    ]
    nav_links = "\n      ".join(
        f'<a href="{href}"' + (' aria-current="page"' if key == active_nav else "") + f">{label}</a>"
        for key, href, label in nav_items
    )
    icp_parts = []
    if WEB_ICP_NUMBER:
        icp_parts.append(f'网站备案：<a href="https://beian.miit.gov.cn/" rel="noopener">{html.escape(WEB_ICP_NUMBER)}</a>')
    if APP_ICP_NUMBER:
        icp_parts.append(f'App 备案：<a href="https://beian.miit.gov.cn/" rel="noopener">{html.escape(APP_ICP_NUMBER)}</a>')
    icp_line = f'\n  <p>{" · ".join(icp_parts)}</p>' if icp_parts else ""
    doc = f"""<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="robots" content="index,follow">
<title>{html.escape(page_title)} · 铁大通</title>
<meta name="description" content="{html.escape(description)}">
<link rel="icon" type="image/png" href="/favicon.png">
<style>
{BASE_CSS}
</style>
</head>
<body>
<header class="topbar">
  <div class="topbar-inner">
    <a class="brand" href="{LEGAL_PREFIX}/">铁大通 · 法律与支持</a>
    <nav class="nav" aria-label="文档导航">
      {nav_links}
    </nav>
  </div>
</header>
<main class="wrap">
{body_html}
<footer>
  <p>铁大通由 {html.escape(OPERATOR_DISPLAY)} 独立开发与运营，非石家庄铁道大学官方应用 · <a href="mailto:{CONTACT_EMAIL}">{CONTACT_EMAIL}</a> · <a href="/update/">下载与更新</a></p>{icp_line}
</footer>
</main>
</body>
</html>
"""
    return doc.encode("utf-8")


def build_pages(android_dir: Path, ios_dir: Path) -> dict[str, bytes]:
    pages: dict[str, bytes] = {}
    parsed: dict[tuple[str, str], tuple[str, str, str]] = {}

    for slug, filename, label in DOCS:
        android_txt = (android_dir / filename).read_text(encoding="utf-8")
        ios_txt = (ios_dir / filename).read_text(encoding="utf-8")
        parsed[(slug, "ios")] = render_doc_body(ios_txt)
        parsed[(slug, "android")] = render_doc_body(android_txt)

        # Standalone iOS & Android pages
        for plat, plat_label, other_plat, other_label in [
            ("ios", "iOS 版", "android", "Android 版"),
            ("android", "Android 版", "ios", "iOS 版"),
        ]:
            title, subtitle, content = parsed[(slug, plat)]
            body = f"""<article class="card">
  <span class="badge">{plat_label}</span>
  <h1>{html.escape(title)}</h1>
  <p class="meta">{html.escape(subtitle)}</p>
  <div class="tabs" role="navigation" aria-label="平台版本">
    <a class="tab active" href="{LEGAL_PREFIX}/{slug}-{plat}.html">{plat_label}</a>
    <a class="tab" href="{LEGAL_PREFIX}/{slug}-{other_plat}.html">查看 {other_label}</a>
    <a class="tab" href="{LEGAL_PREFIX}/{slug}.html">双端对照</a>
  </div>
  {content}
</article>"""
            pages[f"{slug}-{plat}.html"] = page_shell(
                f"{title}（{plat_label}）",
                f"铁大通 {plat_label}{label}，由 KiesPro 独立开发和运营。",
                slug,
                body,
            )

        # Combined page (accessible without JS; shows both iOS and Android with quick jump anchors)
        ios_title, ios_sub, ios_body = parsed[(slug, "ios")]
        and_title, and_sub, and_body = parsed[(slug, "android")]
        combined_body = f"""<section class="card">
  <span class="badge">iOS &amp; Android</span>
  <h1>{html.escape(ios_title)}</h1>
  <p class="meta">本页汇总 iOS 与 Android 两端现行文本，与客户端内置文档保持一致，支持无登录匿名访问。</p>
  <div class="tabs" role="navigation" aria-label="选择平台">
    <a class="tab active" href="#ios">iOS 版</a>
    <a class="tab" href="#android">Android 版</a>
    <a class="tab" href="{LEGAL_PREFIX}/{slug}-ios.html">iOS 独立页</a>
    <a class="tab" href="{LEGAL_PREFIX}/{slug}-android.html">Android 独立页</a>
  </div>
</section>
<article class="card" id="ios">
  <span class="badge">iOS 版</span>
  <h1>{html.escape(ios_title)}</h1>
  <p class="meta">{html.escape(ios_sub)}</p>
  {ios_body}
</article>
<article class="card" id="android">
  <span class="badge">Android 版</span>
  <h1>{html.escape(and_title)}</h1>
  <p class="meta">{html.escape(and_sub)}</p>
  {and_body}
</article>"""
        pages[f"{slug}.html"] = page_shell(
            ios_title,
            f"铁大通 iOS 与 Android 版{label}。",
            slug,
            combined_body,
        )

    # Support & Contact page
    icp_rows = ""
    if APP_ICP_NUMBER:
        icp_rows += f'\n    <tr><th>App ICP 备案号</th><td><a href="https://beian.miit.gov.cn/" rel="noopener">{html.escape(APP_ICP_NUMBER)}</a></td></tr>'
    if WEB_ICP_NUMBER:
        icp_rows += f'\n    <tr><th>网站 ICP 备案号</th><td><a href="https://beian.miit.gov.cn/" rel="noopener">{html.escape(WEB_ICP_NUMBER)}</a></td></tr>'
    support_body = f"""<section class="card">
  <span class="badge">技术支持与联系</span>
  <h1>铁大通技术支持与隐私联系</h1>
  <p class="meta">{DOC_VERSION} · 更新于 {DOC_DATE} · 生效于 {DOC_DATE} · 适用于铁大通 iOS 版与 Android 版（包名 / Bundle ID：<code>top.kiespro.stdu</code>）</p>
  <div class="notice-bar">铁大通由 {html.escape(OPERATOR_DISPLAY)} 独立开发与运营，并非石家庄铁道大学或任何校园服务商的官方应用。</div>

  <h2>一、联系方式与主体信息</h2>
  <table class="kv">
    <tr><th>个人信息处理者</th><td>{html.escape(OPERATOR_DISPLAY)}</td></tr>
    <tr><th>联系邮箱</th><td><a href="mailto:{CONTACT_EMAIL}">{CONTACT_EMAIL}</a></td></tr>
    <tr><th>自建服务器地域</th><td>{html.escape(SERVER_REGION)}（学校教务与第三方生活服务由客户端直连对应服务商服务器，不经过开发者中转）</td></tr>
    <tr><th>AI 与内购说明</th><td>不含生成式人工智能（AI）功能；当前不含应用内购买或自动续费订阅</td></tr>{icp_rows}
    <tr><th>应用内反馈</th><td>打开应用 →「我的」→「互动与反馈」→「用户反馈」（可在应用内查看开发者回复）</td></tr>
    <tr><th>举报处理时限</th><td>公开留言室举报在收到后 <strong>24 小时内</strong>核查处理</td></tr>
    <tr><th>隐私与删除请求</th><td>核验必要信息后，一般将在 <strong>7 个工作日内</strong>受理并回复</td></tr>
  </table>

  <h2>二、社区违规内容过滤、举报与拉黑（仅 Android 版含公开留言室）</h2>
  <ul>
    <li><strong>平台差异说明</strong>：iOS 版仅提供开发者定向消息与一对一用户反馈，不包含公开留言室；以下公开留言室治理规则适用于 Android 版。</li>
    <li><strong>服务器自动过滤</strong>：公开留言与昵称均经过服务器违规词库与网址链接过滤，拦截辱骂攻击、人肉挂人、校园贷、代课代写与垃圾引流内容。</li>
    <li><strong>应用内即时举报与拉黑</strong>：在公开留言室点击他人留言右侧菜单，可选择「举报这条留言」「隐藏这条留言」或「拉黑该用户」（按不可逆作者标识屏蔽该用户全部留言，不仅限于隐藏单个昵称）。举报或拉黑后会立即在本机生效，且随时可在列表顶部「恢复显示」。</li>
    <li><strong>邮件或反馈举报与申诉</strong>：也可通过邮箱 <a href="mailto:{CONTACT_EMAIL}">{CONTACT_EMAIL}</a> 或「用户反馈」提交违规说明或对处理结果提出申诉。</li>
  </ul>

  <h2>三、应用内数据删除、清除凭据与注销说明</h2>
  <ul>
    <li><strong>应用内一键删除服务器社区数据（注销社区身份）</strong>：在应用「我的 → 个人账户」或「我的 → 互动与反馈」点击「删除我的社区与反馈数据」，确认后将立即删除服务器中与你当前社区编号关联的全部公开留言（含发帖 IP）、用户反馈、个人定向消息、已读与活跃记录，清除本机拉黑/屏蔽记录并暂停后台社区同步（违规封禁防滥用标识除外）。</li>
    <li><strong>本机密码与凭据清除</strong>：教务账号密码默认不保存（优先保存会话 Cookie）；已保存密码可在「我的 → 个人账户 → 教务系统账户」单独清除，或在「我的 → 个人账户」退出登录并清除全部本机服务凭据。关闭「用户体验改进计划」后，下次成功同步即清除服务器保存的设备与偏好字段。</li>
    <li><strong>到期自动清理</strong>：反馈关闭满 30 天自动清除选填联系方式、满 180 天删除反馈及回复；个人定向消息满 180 天删除；日活明细保留 90 个自然日；超 365 天无活跃且无关联的社区身份自动清理。</li>
    <li><strong>人工协助与原平台账号</strong>：如需人工查询或更正记录，请发信至 <a href="mailto:{CONTACT_EMAIL}">{CONTACT_EMAIL}</a> 并附「社区编号尾号」（<strong>切勿发送密码、验证码或 Cookie</strong>）。铁大通不代管学校或第三方平台账号，退出本应用不会撤销原平台业务或注销原平台账号。</li>
  </ul>

  <h2>四、常见问题</h2>
  <ul>
    <li><strong>没有学校账号能否体验 iOS 版？</strong>可以。在欢迎页、登录页或「我的」选择「体验演示模式」，即可零联网使用本地样例数据体验课表、成绩、空教室、图书、校园卡、外出登记、第二课堂及模拟生活服务。</li>
    <li><strong>课表或成绩与学校教务系统不一致？</strong>请先在「我的 → 同步与数据」手动刷新；涉及考试、毕业、还书、审批或计费扣款时，请务必以学校官方系统或对应运营商记录为准。</li>
    <li><strong>校园网外无法同步教务或查馆藏？</strong>请在登录页或「教务系统账户」使用「网页 / WebVPN 登录」刷新统一身份认证会话后重试。</li>
  </ul>

  <h2>五、相关法律文档与三张清单</h2>
  <div class="grid">
    <a class="tile" href="{LEGAL_PREFIX}/privacy-ios.html"><strong>iOS 隐私政策</strong><span>适用于 TestFlight 与 App Store</span></a>
    <a class="tile" href="{LEGAL_PREFIX}/privacy-android.html"><strong>Android 隐私政策</strong><span>适用于 Android 客户端</span></a>
    <a class="tile" href="{LEGAL_PREFIX}/privacy-lists.html"><strong>个人信息与第三方清单</strong><span>收集清单 · 第三方共享清单 · SDK 清单</span></a>
    <a class="tile" href="{LEGAL_PREFIX}/terms.html"><strong>用户协议</strong><span>双端服务条款、加粗重点提示与管辖法院</span></a>
    <a class="tile" href="{LEGAL_PREFIX}/notice.html"><strong>第三方非官方应用声明</strong><span>开发者身份与权利声明</span></a>
  </div>
</section>"""
    pages["support.html"] = page_shell(
        "技术支持与联系",
        "铁大通技术支持、开发者联系方式、举报拉黑与隐私数据删除指南。",
        "support",
        support_body,
    )

    # Index hub page
    index_body = f"""<section class="card">
  <span class="badge">合规文档与支持中心</span>
  <h1>铁大通法律文档与技术支持</h1>
  <p class="meta">开发运营者：{html.escape(OPERATOR_DISPLAY)} · 应用标识：<code>top.kiespro.stdu</code> · {DOC_VERSION} · {DOC_DATE}更新并生效</p>
  <p>本页面提供铁大通（iOS 版与 Android 版）现行有效的隐私政策、三张个人信息与第三方清单、用户协议、第三方非官方应用声明及技术支持入口，无需登录即可直接访问。</p>
  <div class="notice-bar">铁大通为第三方独立开发的校园助手，并非石家庄铁道大学官方应用。</div>
  <div class="grid">
    <a class="tile" href="{LEGAL_PREFIX}/privacy-ios.html"><strong>隐私政策（iOS 版）</strong><span>零联网同意、直连说明、服务器地域与注销入口</span></a>
    <a class="tile" href="{LEGAL_PREFIX}/privacy-android.html"><strong>隐私政策（Android 版）</strong><span>权限说明、设备身份、服务器地域与注销入口</span></a>
    <a class="tile" href="{LEGAL_PREFIX}/privacy-lists.html"><strong>个人信息与第三方清单</strong><span>收集清单 · 第三方接口清单 · SDK 清单</span></a>
    <a class="tile" href="{LEGAL_PREFIX}/terms.html"><strong>用户协议（双端）</strong><span>加粗重点条款、举报拉黑与争议解决</span></a>
    <a class="tile" href="{LEGAL_PREFIX}/notice.html"><strong>第三方非官方应用声明</strong><span>独立开发身份、名称归属与联系渠道</span></a>
    <a class="tile" href="{LEGAL_PREFIX}/support.html"><strong>技术支持与联系</strong><span>联系邮箱、应用内数据删除与常见问题</span></a>
  </div>
</section>"""
    pages["index.html"] = page_shell(
        "法律文档与技术支持",
        "铁大通 iOS 与 Android 版隐私政策、用户协议、第三方非官方声明与技术支持。",
        "index",
        index_body,
    )
    return pages


def upload_file_verified(ftp: ftplib.FTP, name: str, payload: bytes) -> None:
    staged = f"_tmp_{secrets.token_hex(8)}_{name}"
    try:
        ftp.storbinary(f"STOR {staged}", io.BytesIO(payload))
        received = io.BytesIO()
        ftp.retrbinary(f"RETR {staged}", received.write)
        if received.getvalue() != payload:
            raise RuntimeError(f"Upload verification failed for {name}")
        ftp.rename(staged, name)
    except Exception:
        try:
            ftp.delete(staged)
        except ftplib.error_perm:
            pass
        raise
    print(f"Uploaded & verified {ftp.pwd().rstrip('/')}/{name} ({len(payload)} bytes)")


def patch_update_footer(ftp: ftplib.FTP, backup_dir: Path) -> None:
    ftp.cwd("/update")
    buf = io.BytesIO()
    ftp.retrbinary("RETR index.html", buf.write)
    raw = buf.getvalue()
    backup_dir.mkdir(parents=True, exist_ok=True)
    (backup_dir / "update_index.html").write_bytes(raw)
    text = raw.decode("utf-8")
    if "/legal/" in text:
        print("Skipped /update/index.html footer (already links /legal/)")
        return
    marker = "</footer>"
    if marker not in text:
        print("Skipped /update/index.html footer (no </footer> marker)")
        return
    addition = (
        '    <p style="margin-top:8px">'
        '<a href="/legal/privacy.html">隐私政策</a> · '
        '<a href="/legal/terms.html">用户协议</a> · '
        '<a href="/legal/notice.html">非官方声明</a> · '
        '<a href="/legal/support.html">技术支持与联系</a>'
        "</p>\n  </footer>"
    )
    updated = text.replace(marker, addition, 1).encode("utf-8")
    upload_file_verified(ftp, "index.html", updated)


def verify_http(names: list[str]) -> None:
    agents = [
        ("browser", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"),
        ("applebot", "Applebot/0.1"),
    ]
    for name in names:
        path = f"{LEGAL_PREFIX}/" if name == "index.html" else f"{LEGAL_PREFIX}/{name}"
        url = SITE_ORIGIN + path
        for label, ua in agents:
            req = urllib.request.Request(url, headers={"User-Agent": ua})
            with urllib.request.urlopen(req, timeout=15) as r:
                body = r.read().decode("utf-8")
                if r.status != 200 or "铁大通" not in body or CONTACT_EMAIL not in body:
                    raise RuntimeError(f"HTTP check ({label}) failed for {url}: status={r.status}")
        print(f"HTTP 200 OK (browser+applebot) {url}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ios-dir", type=Path, default=DEFAULT_IOS_RESOURCES, help="Path to iOS StduApp/Resources")
    parser.add_argument("--out-dir", type=Path, help="Optional directory to write generated HTML locally")
    parser.add_argument("--dry-run", action="store_true", help="Only render locally without uploading via FTP")
    parser.add_argument("--update-footer", action="store_true", help="Also link /legal/ in /update/index.html footer")
    args = parser.parse_args()

    pages = build_pages(ANDROID_ASSETS, args.ios_dir)
    if args.out_dir:
        args.out_dir.mkdir(parents=True, exist_ok=True)
        for name, data in pages.items():
            (args.out_dir / name).write_bytes(data)
        print(f"Wrote {len(pages)} pages to {args.out_dir}")

    if args.dry_run:
        print(f"Dry-run OK: rendered {len(pages)} HTML pages")
        return

    env = deploy_api.load_env(deploy_api.ENV_FILE)
    stamp = dt.datetime.now().strftime("%Y%m%d_%H%M%S")
    backup_dir = ROOT / ".release-private" / f"web-backup-{stamp}"
    with deploy_api.open_ftp(env) as ftp:
        deploy_api.ensure_remote_dir(ftp, LEGAL_PREFIX)
        for name, data in sorted(pages.items()):
            upload_file_verified(ftp, name, data)
        if args.update_footer:
            patch_update_footer(ftp, backup_dir)

    verify_http(sorted(pages.keys()))


if __name__ == "__main__":
    main()
