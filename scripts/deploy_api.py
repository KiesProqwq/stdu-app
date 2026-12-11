#!/usr/bin/env python3
"""Deploy server/api PHP files via FTP and apply MySQL schema using .env.deploy."""
import ftplib
import io
import json
import secrets
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ENV_FILE = ROOT / ".env.deploy"
API_DIR = ROOT / "server" / "api"


def load_env(path: Path) -> dict[str, str]:
    if not path.is_file():
        raise SystemExit(f"Missing {path}")
    data: dict[str, str] = {}
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        s = line.strip()
        if s and not s.startswith("#") and "=" in s:
            k, v = s.split("=", 1)
            data[k.strip()] = v.strip().strip('"').strip("'")
    return data


def php_str(value: str) -> str:
    return "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'"


def build_config_php(env: dict[str, str]) -> bytes:
    content = f"""<?php
declare(strict_types=1);

if (!defined('STDU_API_BOOT')) {{
    http_response_code(403);
    exit;
}}

return [
    'db_host'     => {php_str(env['DB_HOST'])},
    'db_port'     => {int(env.get('DB_PORT') or 3306)},
    'db_name'     => {php_str(env['DB_NAME'])},
    'db_user'     => {php_str(env['DB_USER'])},
    'db_pass'     => {php_str(env['DB_PASS'])},
    'admin_token' => {php_str(env['ADMIN_TOKEN'])},
    'site_name'   => '铁大通后台管理',
];
"""
    return content.encode("utf-8")


def to_ascii_url(url: str) -> str:
    u = urllib.parse.urlparse(url.rstrip("/"))
    host = (u.hostname or "").encode("idna").decode("ascii")
    netloc = f"{host}:{u.port}" if u.port else host
    return urllib.parse.urlunparse((u.scheme, netloc, u.path, "", "", ""))


def open_ftp(env: dict[str, str]) -> ftplib.FTP:
    use_tls = env.get("FTP_TLS", "").lower() in ("1", "true", "yes")
    ftp: ftplib.FTP = ftplib.FTP_TLS() if use_tls else ftplib.FTP()
    ftp.encoding = "utf-8"
    host = env["FTP_HOST"]
    if any(ord(c) > 127 for c in host):
        host = host.encode("idna").decode("ascii")
    ftp.connect(host, int(env.get("FTP_PORT") or 21), timeout=25)
    ftp.login(env["FTP_USER"], env["FTP_PASS"])
    if isinstance(ftp, ftplib.FTP_TLS):
        ftp.prot_p()
    return ftp


def ensure_remote_dir(ftp: ftplib.FTP, remote_dir: str) -> None:
    parts = [p for p in remote_dir.split("/") if p]
    cur = ""
    for p in parts:
        cur += "/" + p
        try:
            ftp.cwd(cur)
        except ftplib.error_perm:
            ftp.mkd(cur)
            ftp.cwd(cur)


def main() -> None:
    env = load_env(ENV_FILE)
    remote_dir = env.get("FTP_REMOTE_DIR", "/update/api").rstrip("/")
    site_base = to_ascii_url(env.get("SITE_BASE_URL", "https://奶龙铁道大学.icu/update/api"))

    files_to_upload: list[tuple[str, bytes]] = [
        (".htaccess", (API_DIR / ".htaccess").read_bytes()),
        ("config.php", build_config_php(env)),
        ("common.php", (API_DIR / "common.php").read_bytes()),
        ("index.php", (API_DIR / "index.php").read_bytes()),
        ("admin.php", (API_DIR / "admin.php").read_bytes()),
    ]

    schema_sql = (API_DIR / "schema.sql").read_text(encoding="utf-8")
    mig_token = secrets.token_hex(24)
    mig_name = f"_tmp_migrate_{secrets.token_hex(6)}.php"
    mig_php = f"""<?php
declare(strict_types=1);
define('STDU_API_BOOT', true);
require_once __DIR__ . '/common.php';
header('Content-Type: application/json; charset=utf-8');
$got = (string)($_SERVER['HTTP_X_MIGRATE_TOKEN'] ?? '');
if (!hash_equals({php_str(mig_token)}, $got)) {{
    http_response_code(403);
    echo json_encode(['ok' => false, 'error' => 'forbidden']);
    exit;
}}
try {{
    $pdo = db();
    $sql = {json.dumps(schema_sql)};
    $stmts = array_filter(array_map('trim', explode(';', $sql)));
    foreach ($stmts as $s) {{
        $pdo->exec($s);
    }}
    // Safe incremental column migrations for existing tables (MySQL 5.7 compatible).
    $hasCol = function(string $table, string $col) use ($pdo): bool {{
        $q = $pdo->prepare('SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?');
        $q->execute([$table, $col]);
        return (int)$q->fetchColumn() > 0;
    }};
    $hasIdx = function(string $table, string $idx) use ($pdo): bool {{
        $q = $pdo->prepare('SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND INDEX_NAME = ?');
        $q->execute([$table, $idx]);
        return (int)$q->fetchColumn() > 0;
    }};
    $migrated = [];
    if (!$hasCol('app_users', 'campus')) {{
        $pdo->exec("ALTER TABLE `app_users` ADD COLUMN `campus` VARCHAR(16) NOT NULL DEFAULT 'longshan' AFTER `device_model`");
        $migrated[] = 'app_users.campus';
    }}
    if (!$hasIdx('app_users', 'idx_campus')) {{
        $pdo->exec("ALTER TABLE `app_users` ADD KEY `idx_campus` (`campus`)");
        $migrated[] = 'app_users.idx_campus';
    }}
    if (!$hasCol('daily_active', 'campus')) {{
        $pdo->exec("ALTER TABLE `daily_active` ADD COLUMN `campus` VARCHAR(16) NOT NULL DEFAULT 'longshan' AFTER `app_version`");
        $migrated[] = 'daily_active.campus';
    }}
    if (!$hasIdx('daily_active', 'idx_date_campus')) {{
        $pdo->exec("ALTER TABLE `daily_active` ADD KEY `idx_date_campus` (`active_date`, `campus`)");
        $migrated[] = 'daily_active.idx_date_campus';
    }}
    if (!$hasCol('feedbacks', 'campus')) {{
        $pdo->exec("ALTER TABLE `feedbacks` ADD COLUMN `campus` VARCHAR(16) NOT NULL DEFAULT 'longshan' AFTER `user_id`");
        $migrated[] = 'feedbacks.campus';
    }}
    if (!$hasIdx('feedbacks', 'idx_campus_id')) {{
        $pdo->exec("ALTER TABLE `feedbacks` ADD KEY `idx_campus_id` (`campus`, `id`)");
        $migrated[] = 'feedbacks.idx_campus_id';
    }}
    if (!$hasCol('app_users', 'ux_opt_in')) {{
        $pdo->exec("ALTER TABLE `app_users` ADD COLUMN `ux_opt_in` TINYINT(1) NOT NULL DEFAULT 0 AFTER `campus`");
        $migrated[] = 'app_users.ux_opt_in';
    }}
    if (!$hasCol('app_users', 'ux_settings')) {{
        $pdo->exec("ALTER TABLE `app_users` ADD COLUMN `ux_settings` VARCHAR(160) NOT NULL DEFAULT '' AFTER `ux_opt_in`");
        $migrated[] = 'app_users.ux_settings';
    }}
    if (!$hasCol('app_users', 'admin_note')) {{
        $pdo->exec("ALTER TABLE `app_users` ADD COLUMN `admin_note` VARCHAR(120) NOT NULL DEFAULT '' AFTER `ux_settings`");
        $migrated[] = 'app_users.admin_note';
    }}
    if (!$hasCol('app_users', 'is_pinned')) {{
        $pdo->exec("ALTER TABLE `app_users` ADD COLUMN `is_pinned` TINYINT(1) NOT NULL DEFAULT 0 AFTER `admin_note`");
        $migrated[] = 'app_users.is_pinned';
    }}
    if (!$hasIdx('app_users', 'idx_pin_seen')) {{
        $pdo->exec("ALTER TABLE `app_users` ADD KEY `idx_pin_seen` (`is_pinned`, `last_seen_at`)");
        $migrated[] = 'app_users.idx_pin_seen';
    }}
    $tables = $pdo->query('SHOW TABLES')->fetchAll(PDO::FETCH_COLUMN);
    echo json_encode(['ok' => true, 'tables' => $tables, 'migrated' => $migrated], JSON_UNESCAPED_UNICODE);
}} catch (Throwable $e) {{
    http_response_code(500);
    echo json_encode(['ok' => false, 'error' => $e->getMessage()], JSON_UNESCAPED_UNICODE);
}}
""".encode("utf-8")

    ftp = open_ftp(env)
    ensure_remote_dir(ftp, remote_dir)
    for name, payload in files_to_upload:
        ftp.storbinary(f"STOR {name}", io.BytesIO(payload))
        print(f"UPLOADED: {remote_dir}/{name} ({len(payload)} bytes)")
    ftp.storbinary(f"STOR {mig_name}", io.BytesIO(mig_php))
    ftp.quit()

    try:
        req = urllib.request.Request(
            f"{site_base}/{mig_name}",
            headers={"X-Migrate-Token": mig_token, "User-Agent": "stdu-deploy/1.0"},
        )
        with urllib.request.urlopen(req, timeout=25) as r:
            body = r.read().decode("utf-8", errors="replace")
            print("MIGRATE_HTTP:", r.status, body)
            parsed = json.loads(body)
            if not parsed.get("ok"):
                raise SystemExit("Migration failed")
    except urllib.error.HTTPError as e:
        print("MIGRATE_HTTP_ERR:", e.code, e.read().decode("utf-8", errors="replace")[:500])
        raise SystemExit(1)
    finally:
        ftp2 = open_ftp(env)
        ftp2.cwd(remote_dir)
        try:
            ftp2.delete(mig_name)
            print("DELETED_TEMP_MIGRATOR: True")
        except Exception as exc:
            print("DELETE_MIGRATOR_WARN:", repr(exc))
        ftp2.quit()

    # Smoke checks
    for label, path, expect_status in [
        ("API_ROOT", "", 200),
        ("GUESTBOOK", "?action=guestbook_list", 200),
        ("ADMIN_PAGE", "admin.php", 200),
        ("CONFIG_PROTECT", "config.php", 403),
        ("COMMON_PROTECT", "common.php", 403),
    ]:
        url = f"{site_base}/{path}" if path and not path.startswith("?") else f"{site_base}/{path}"
        req = urllib.request.Request(url, headers={"User-Agent": "stdu-deploy/1.0"})
        try:
            with urllib.request.urlopen(req, timeout=15) as r:
                status = r.status
                snippet = r.read(200).decode("utf-8", errors="replace").replace("\n", " ")
        except urllib.error.HTTPError as e:
            status = e.code
            snippet = e.read(120).decode("utf-8", errors="replace").replace("\n", " ")
        ok = status == expect_status
        print(f"CHECK {label}: status={status} expected={expect_status} ok={ok} :: {snippet[:120]}")
        if not ok:
            raise SystemExit(f"Smoke check failed for {label}")


if __name__ == "__main__":
    main()
