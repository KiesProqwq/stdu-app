#!/usr/bin/env python3
"""Deploy server/api PHP files via FTP and apply MySQL schema using .env.deploy."""
import argparse
import ftplib
import hashlib
import io
import json
import secrets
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


def build_config_php(env: dict[str, str], retention_auto: bool | None = None) -> bytes:
    if retention_auto is None:
        raw = env.get("RETENTION_AUTO", "true").strip().lower()
        retention_auto = raw not in ("0", "false", "no", "off")
    ret_literal = "true" if retention_auto else "false"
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
    'retention_auto' => {ret_literal},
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
    pin = env.get("FTP_TLS_SHA256", "").lower().replace(":", "")
    use_tls = bool(pin) or env.get("FTP_TLS", "").lower() in ("1", "true", "yes")
    ftp: ftplib.FTP = ftplib.FTP_TLS() if use_tls else ftplib.FTP()
    ftp.encoding = "utf-8"
    host = env["FTP_HOST"]
    if any(ord(c) > 127 for c in host):
        host = host.encode("idna").decode("ascii")
    ftp.connect(host, int(env.get("FTP_PORT") or 21), timeout=25)
    if pin:
        ftp.auth()
        if not secrets.compare_digest(hashlib.sha256(ftp.sock.getpeercert(True)).hexdigest(), pin):
            ftp.close()
            raise RuntimeError("FTPS certificate fingerprint mismatch")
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


def build_migration(mig_token: str) -> bytes:
    schema_sql = (API_DIR / "schema.sql").read_text(encoding="utf-8")
    return f"""<?php
declare(strict_types=1);
header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');
$got = (string)($_SERVER['HTTP_X_MIGRATE_TOKEN'] ?? '');
if (!hash_equals({php_str(mig_token)}, $got)) {{
    http_response_code(403);
    echo json_encode(['ok' => false, 'error' => 'forbidden']);
    exit;
}}
define('STDU_API_BOOT', true);
require_once __DIR__ . '/common.php';
try {{
    $pdo = db();
    $phase = $_GET['phase'] ?? '';
    if ($phase === 'backfill') {{
        $inferred = platform_from_id_sql('user_id');
        $report = [];
        foreach (['app_users', 'daily_active'] as $table) {{
            $rows = 0;
            do {{
                $n = $pdo->exec("UPDATE $table SET platform = $inferred
                    WHERE platform = 'unknown' AND ($inferred) <> 'unknown' LIMIT 500");
                $rows += $n;
            }} while ($n === 500);
            $report[$table] = [
                'changed' => $rows,
                'totals' => $pdo->query("SELECT platform, COUNT(*) FROM $table
                    WHERE user_id <> 'admin_official' GROUP BY platform")->fetchAll(PDO::FETCH_KEY_PAIR),
            ];
        }}
        json_ok(['backfill' => $report]);
    }}
    if ($phase !== 'schema') {{
        json_err('invalid phase');
    }}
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
    if (!$hasCol('feedbacks', 'closed_at')) {{
        $pdo->exec("ALTER TABLE feedbacks ADD COLUMN closed_at DATETIME NULL");
        $migrated[] = 'feedbacks.closed_at';
    }}
    // Historical closure dates are unknown. Give old cases a full retention period.
    $pdo->exec("UPDATE feedbacks SET closed_at=NOW() WHERE status='closed' AND closed_at IS NULL");
    foreach (['feedbacks' => ['idx_feedback_age', 'status, closed_at'],
              'direct_messages' => ['idx_message_age', 'created_at']] as $table => [$index, $fields]) {{
        if (!$hasIdx($table, $index)) {{
            $pdo->exec("ALTER TABLE $table ADD INDEX $index ($fields)");
            $migrated[] = "$table.$index";
        }}
    }}
    $columns = [
        'app_users' => ['platform', 'unknown'],
        'daily_active' => ['platform', 'unknown'],
        'direct_messages' => ['target_platform', 'all'],
    ];
    // Back up populated tables in the database before the first platform upgrade.
    $backups = [];
    $stamp = date('Ymd_His');
    foreach ($columns as $table => [$column, $default]) {{
        if (!$hasCol($table, $column) && $pdo->query("SELECT 1 FROM $table LIMIT 1")->fetchColumn()) {{
            $backup = $table . '_pre_platform_' . $stamp;
            $pdo->exec("CREATE TABLE $backup LIKE $table");
            $backups[$backup] = $pdo->exec("INSERT INTO $backup SELECT * FROM $table");
        }}
    }}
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
    foreach ($columns as $table => [$column, $default]) {{
        if (!$hasCol($table, $column)) {{
            $pdo->exec("ALTER TABLE $table ADD COLUMN $column VARCHAR(12) NOT NULL DEFAULT '$default'");
            $migrated[] = "$table.$column";
        }}
    }}
    foreach (['app_users' => ['idx_platform_seen', 'last_seen_at'],
              'daily_active' => ['idx_platform_date', 'active_date']] as $table => [$index, $field]) {{
        if (!$hasIdx($table, $index)) {{
            $pdo->exec("ALTER TABLE $table ADD INDEX $index (platform, $field)");
            $migrated[] = "$table.$index";
        }}
    }}
    json_ok(['migrated' => $migrated, 'backups' => $backups]);
}} catch (Throwable $e) {{
    http_response_code(500);
    echo json_encode(['ok' => false, 'code' => $e->getCode(), 'line' => $e->getLine()]);
}}
""".encode("utf-8")


def upload_php(ftp: ftplib.FTP, name: str, payload: bytes) -> None:
    # Keep PHP source behind the PHP handler, including while staging each file.
    staged = f"_tmp_{secrets.token_hex(10)}.php"
    try:
        ftp.storbinary(f"STOR {staged}", io.BytesIO(payload))
        received = io.BytesIO()
        ftp.retrbinary(f"RETR {staged}", received.write)
        if received.getvalue() != payload:
            raise RuntimeError(f"Upload verification failed: {name}")
        ftp.rename(staged, name)
    except Exception:
        try:
            ftp.delete(staged)
        except ftplib.error_perm:
            pass
        raise
    print(f"Verified and installed {name} ({len(payload)} bytes)")


def run_migration(site_base: str, name: str, token: str, phase: str) -> dict:
    req = urllib.request.Request(
        f"{site_base}/{name}?phase={phase}",
        headers={"X-Migrate-Token": token, "User-Agent": "stdu-deploy/1.0"},
    )
    try:
        with urllib.request.urlopen(req, timeout=60) as response:
            result = json.load(response)
    except urllib.error.HTTPError as exc:
        raise RuntimeError(f"{phase} failed: HTTP {exc.code}") from exc
    if not result.get("ok"):
        raise RuntimeError(f"{phase} failed")
    print(phase, result)
    return result


def smoke_checks(site_base: str) -> None:
    # Smoke checks
    for label, path, expect_status in [
        ("API_ROOT", "", 200),
        ("GUESTBOOK", "?action=guestbook_list", 200),
        ("ADMIN_PAGE", "admin.php", 200),
        ("CONFIG_PROTECT", "config.php", 403),
        ("COMMON_PROTECT", "common.php", 403),
        ("RETENTION_PROTECT", "retention.php", 403),
    ]:
        url = f"{site_base}/{path}"
        req = urllib.request.Request(url, headers={"User-Agent": "stdu-deploy/1.0"})
        try:
            with urllib.request.urlopen(req, timeout=15) as r:
                status = r.status
                if label in ("API_ROOT", "GUESTBOOK") and not json.load(r).get("ok"):
                    raise RuntimeError(f"Invalid response for {label}")
        except urllib.error.HTTPError as e:
            status = e.code
        ok = status == expect_status
        print(f"CHECK {label}: status={status} expected={expect_status} ok={ok}")
        if not ok:
            raise SystemExit(f"Smoke check failed for {label}")


def deploy(env: dict[str, str], keep_config: bool = False) -> None:
    remote_dir = env.get("FTP_REMOTE_DIR", "/update/api").rstrip("/")
    site_base = to_ascii_url(env.get("SITE_BASE_URL", "https://奶龙铁道大学.icu/update/api"))
    mig_token = secrets.token_hex(24)
    mig_name = f"_tmp_migrate_{secrets.token_hex(10)}.php"
    pause = ".pause-platform-broadcasts"
    with open_ftp(env) as ftp:
        ensure_remote_dir(ftp, remote_dir)
        existing = set(ftp.nlst())
        if not keep_config or ".htaccess" not in existing:
            ftp.storbinary("STOR .htaccess", io.BytesIO((API_DIR / ".htaccess").read_bytes()))
        if not keep_config or "config.php" not in existing:
            upload_php(ftp, "config.php", build_config_php(env))
        common = (API_DIR / "common.php").read_bytes()
        if "common.php" not in existing:
            upload_php(ftp, "common.php", common)

        # The old API tolerates the extra columns. Install platform-aware readers
        # before backfilling and before permitting any scoped broadcasts.
        try:
            ftp.storbinary(f"STOR {mig_name}", io.BytesIO(build_migration(mig_token)))
            schema = run_migration(site_base, mig_name, mig_token, "schema")
            pause_created = "direct_messages.target_platform" in schema["migrated"] and pause not in existing
            if pause_created:
                ftp.storbinary(f"STOR {pause}", io.BytesIO(b"paused"))
            if "common.php" in existing:
                upload_php(ftp, "common.php", common)
            upload_php(ftp, "retention.php", (API_DIR / "retention.php").read_bytes())
            upload_php(ftp, "index.php", (API_DIR / "index.php").read_bytes())
            run_migration(site_base, mig_name, mig_token, "backfill")
            upload_php(ftp, "admin.php", (API_DIR / "admin.php").read_bytes())
        finally:
            try:
                ftp.delete(mig_name)
            except ftplib.all_errors:
                with open_ftp(env) as cleanup:
                    cleanup.cwd(remote_dir)
                    cleanup.delete(mig_name)
            print("Temporary migrator removed")
        smoke_checks(site_base)
        if pause_created:
            ftp.delete(pause)
            print("Enabled platform broadcasts")


def set_remote_retention_auto(env: dict[str, str], enabled: bool) -> None:
    import re
    remote_dir = env.get("FTP_REMOTE_DIR", "/update/api").rstrip("/")
    literal = "true" if enabled else "false"
    with open_ftp(env) as ftp:
        ftp.cwd(remote_dir)
        buf = io.BytesIO()
        ftp.retrbinary("RETR config.php", buf.write)
        text = buf.getvalue().decode("utf-8")
        pattern = re.compile(r"('retention_auto'\s*=>\s*)(?:true|false)(\s*,?)")
        if pattern.search(text):
            updated = pattern.sub(rf"\g<1>{literal}\g<2>", text, count=1)
        else:
            idx = text.rfind("];")
            if idx == -1:
                raise RuntimeError("Unexpected config.php format: missing ];")
            prefix = text[:idx].rstrip()
            if not prefix.endswith(","):
                prefix += ","
            updated = f"{prefix}\n    'retention_auto' => {literal},\n{text[idx:]}"
        upload_php(ftp, "config.php", updated.encode("utf-8"))
        print(f"Remote config.php updated: retention_auto={literal}")


def run_remote_retention_preview(env: dict[str, str]) -> dict:
    remote_dir = env.get("FTP_REMOTE_DIR", "/update/api").rstrip("/")
    site_base = to_ascii_url(env.get("SITE_BASE_URL", "https://奶龙铁道大学.icu/update/api"))
    token = secrets.token_hex(24)
    probe_name = f"_tmp_retprev_{secrets.token_hex(10)}.php"
    probe_php = f"""<?php
declare(strict_types=1);
header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');
$got = (string)($_SERVER['HTTP_X_PREVIEW_TOKEN'] ?? '');
if (!hash_equals({php_str(token)}, $got)) {{
    http_response_code(403);
    echo json_encode(['ok' => false]);
    exit;
}}
define('STDU_API_BOOT', true);
require_once __DIR__ . '/common.php';
require_once __DIR__ . '/retention.php';
$pdo = db();
$last = $pdo->query('SELECT last_success FROM retention_state WHERE id=1')->fetchColumn();
$hiddenPosts = (int)$pdo->query('SELECT COUNT(*) FROM guestbook_posts WHERE is_deleted=1')->fetchColumn();
$closedFeedbacks = (int)$pdo->query("SELECT COUNT(*) FROM feedbacks WHERE status='closed'")->fetchColumn();
json_ok([
    'retention_auto' => (bool)(app_config()['retention_auto'] ?? true),
    'last_success' => $last ?: null,
    'preview' => retention_preview($pdo),
    'context' => [
        'historical_hidden_posts' => $hiddenPosts,
        'closed_feedbacks' => $closedFeedbacks,
    ],
]);
""".encode("utf-8")
    with open_ftp(env) as ftp:
        ftp.cwd(remote_dir)
        try:
            ftp.storbinary(f"STOR {probe_name}", io.BytesIO(probe_php))
            req = urllib.request.Request(
                f"{site_base}/{probe_name}",
                headers={"X-Preview-Token": token, "User-Agent": "stdu-deploy/1.0"},
            )
            with urllib.request.urlopen(req, timeout=30) as r:
                result = json.load(r)
        finally:
            try:
                ftp.delete(probe_name)
            except ftplib.all_errors:
                with open_ftp(env) as cleanup:
                    cleanup.cwd(remote_dir)
                    cleanup.delete(probe_name)
            print("Temporary preview probe removed")
    print("RETENTION_PREVIEW:", json.dumps(result, ensure_ascii=False))
    return result


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--keep-config", action="store_true", help="Preserve existing config.php and .htaccess")
    parser.add_argument("--ftps-sha256", help="Require FTPS and pin the server certificate by SHA-256")
    parser.add_argument("--set-retention-auto", choices=["true", "false"], help="Update retention_auto in remote config.php and exit")
    parser.add_argument("--retention-preview", action="store_true", help="Run read-only retention candidate count preview on server and exit")
    args = parser.parse_args()
    env = load_env(ENV_FILE)
    if args.ftps_sha256:
        env["FTP_TLS_SHA256"] = args.ftps_sha256
    if args.set_retention_auto is not None:
        set_remote_retention_auto(env, args.set_retention_auto == "true")
        return
    if args.retention_preview:
        run_remote_retention_preview(env)
        return
    deploy(env, args.keep_config)


if __name__ == "__main__":
    main()
