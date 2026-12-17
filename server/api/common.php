<?php
declare(strict_types=1);

if (!defined('STDU_API_BOOT')) {
    http_response_code(403);
    exit;
}

date_default_timezone_set('Asia/Shanghai');

/**
 * Load runtime configuration generated during deployment.
 *
 * @return array<string, mixed>
 */
function app_config(): array
{
    static $cfg = null;
    if ($cfg === null) {
        $path = __DIR__ . '/config.php';
        if (!is_file($path)) {
            throw new RuntimeException('config.php missing');
        }
        $cfg = require $path;
    }
    return $cfg;
}

function db(): PDO
{
    static $pdo = null;
    if ($pdo === null) {
        $c = app_config();
        $dsn = sprintf(
            'mysql:host=%s;port=%d;dbname=%s;charset=utf8mb4',
            (string)$c['db_host'],
            (int)($c['db_port'] ?? 3306),
            (string)$c['db_name']
        );
        $pdo = new PDO($dsn, (string)$c['db_user'], (string)$c['db_pass'], [
            PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
            PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
            PDO::ATTR_EMULATE_PREPARES => false,
        ]);
        $pdo->exec("SET time_zone = '+08:00'");
    }
    return $pdo;
}

function now_str(): string
{
    return date('Y-m-d H:i:s');
}

function today_str(): string
{
    return date('Y-m-d');
}

function json_out(array $payload, int $status = 200): never
{
    http_response_code($status);
    header('Content-Type: application/json; charset=utf-8');
    header('Cache-Control: no-store');
    echo json_encode($payload, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    exit;
}

function json_ok(array $data = []): never
{
    json_out(array_merge(['ok' => true], $data), 200);
}

function json_err(string $message, int $status = 400, string $code = 'bad_request'): never
{
    json_out(['ok' => false, 'code' => $code, 'error' => $message], $status);
}

/**
 * @return array<string, mixed>
 */
function read_json_body(): array
{
    $raw = file_get_contents('php://input');
    if ($raw === false || trim($raw) === '') {
        return [];
    }
    if (strlen($raw) > 65536) {
        json_err('请求体过大', 413, 'payload_too_large');
    }
    $decoded = json_decode($raw, true);
    if (!is_array($decoded)) {
        json_err('无效的 JSON 请求', 400, 'invalid_json');
    }
    return $decoded;
}

function client_ip(): string
{
    $remote = trim((string)($_SERVER['REMOTE_ADDR'] ?? ''));
    if ($remote !== '') {
        return substr($remote, 0, 45);
    }
    return '0.0.0.0';
}

function valid_user_id(string $uid): bool
{
    return (bool)preg_match('/^[a-zA-Z0-9_-]{8,64}$/', $uid);
}

function clip_text(string $text, int $maxChars): string
{
    $clean = trim(str_replace(["\r\n", "\r"], "\n", $text));
    if (function_exists('mb_substr')) {
        return mb_substr($clean, 0, $maxChars, 'UTF-8');
    }
    return substr($clean, 0, $maxChars);
}

function text_len(string $text): int
{
    return function_exists('mb_strlen') ? mb_strlen($text, 'UTF-8') : strlen($text);
}

/** Normalize campus identifier to 'benbu', 'longshan', or '' when unspecified. */
function normalize_campus(string $raw): string
{
    $v = strtolower(trim($raw));
    if ($v === '' ) {
        return '';
    }
    if ($v === 'benbu' || $v === '1' || str_contains($v, '本部')) {
        return 'benbu';
    }
    if ($v === 'longshan' || $v === '2' || str_contains($v, '龙山')) {
        return 'longshan';
    }
    return '';
}

function campus_label(string $campus): string
{
    return $campus === 'benbu' ? '本部' : '龙山';
}

/**
 * Upsert user record and return ban status.
 *
 * @return array<string, mixed>
 */
function ensure_user(
    PDO $pdo,
    string $userId,
    string $appVersion = '',
    string $deviceModel = '',
    ?string $nickname = null,
    string $campus = '',
    ?bool $uxOptIn = null,
    string $uxSettings = ''
): array {
    $now = now_str();
    $ver = clip_text($appVersion, 32);
    $dev = clip_text($deviceModel, 64);
    $nick = $nickname !== null ? clip_text($nickname, 32) : '';
    $normCampus = normalize_campus($campus);
    $insertCampus = $normCampus !== '' ? $normCampus : 'longshan';
    $optVal = $uxOptIn === true ? 1 : 0;
    $settingsText = $uxOptIn === true ? clip_text($uxSettings, 160) : '';

    if ($uxOptIn === false) {
        // User declined or turned off UX improvement plan: keep anonymous count, campus & app_version; clear device/settings.
        $stmt = $pdo->prepare(
            'INSERT INTO app_users (user_id, nickname, app_version, device_model, campus, ux_opt_in, ux_settings, first_seen_at, last_seen_at)
             VALUES (?, ?, ?, "", ?, 0, "", ?, ?)
             ON DUPLICATE KEY UPDATE
               last_seen_at = VALUES(last_seen_at),
               app_version = IF(VALUES(app_version) <> "", VALUES(app_version), app_version),
               device_model = "",
               ux_opt_in = 0,
               ux_settings = "",
               nickname = IF(VALUES(nickname) <> "", VALUES(nickname), nickname),
               campus = IF(? <> "", ?, campus)'
        );
        $stmt->execute([$userId, $nick, $ver, $insertCampus, $now, $now, $normCampus, $normCampus]);
    } elseif ($uxOptIn === true) {
        $stmt = $pdo->prepare(
            'INSERT INTO app_users (user_id, nickname, app_version, device_model, campus, ux_opt_in, ux_settings, first_seen_at, last_seen_at)
             VALUES (?, ?, ?, ?, ?, 1, ?, ?, ?)
             ON DUPLICATE KEY UPDATE
               last_seen_at = VALUES(last_seen_at),
               app_version = IF(VALUES(app_version) <> "", VALUES(app_version), app_version),
               device_model = IF(VALUES(device_model) <> "", VALUES(device_model), device_model),
               ux_opt_in = 1,
               ux_settings = IF(VALUES(ux_settings) <> "", VALUES(ux_settings), ux_settings),
               nickname = IF(VALUES(nickname) <> "", VALUES(nickname), nickname),
               campus = IF(? <> "", ?, campus)'
        );
        $stmt->execute([$userId, $nick, $ver, $dev, $insertCampus, $settingsText, $now, $now, $normCampus, $normCampus]);
    } else {
        $stmt = $pdo->prepare(
            'INSERT INTO app_users (user_id, nickname, app_version, device_model, campus, ux_opt_in, ux_settings, first_seen_at, last_seen_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
             ON DUPLICATE KEY UPDATE
               last_seen_at = VALUES(last_seen_at),
               app_version = IF(VALUES(app_version) <> "", VALUES(app_version), app_version),
               device_model = IF(VALUES(device_model) <> "", VALUES(device_model), device_model),
               nickname = IF(VALUES(nickname) <> "", VALUES(nickname), nickname),
               campus = IF(? <> "", ?, campus)'
        );
        $stmt->execute([$userId, $nick, $ver, $dev, $insertCampus, $optVal, $settingsText, $now, $now, $normCampus, $normCampus]);
    }

    $q = $pdo->prepare('SELECT user_id, nickname, campus, ux_opt_in, is_banned, ban_reason FROM app_users WHERE user_id = ?');
    $q->execute([$userId]);
    $row = $q->fetch();
    return $row ?: ['user_id' => $userId, 'nickname' => $nick, 'campus' => $insertCampus, 'ux_opt_in' => $optVal, 'is_banned' => 0, 'ban_reason' => ''];
}

function require_not_banned(array $user): void
{
    if (!empty($user['is_banned'])) {
        $reason = trim((string)($user['ban_reason'] ?? ''));
        $msg = $reason !== '' ? "当前账号已被限制发言：{$reason}" : '当前账号已被管理员限制发言';
        json_err($msg, 403, 'banned');
    }
}

function record_daily_active(PDO $pdo, string $userId, string $appVersion = '', string $campus = '', ?bool $uxOptIn = null): void
{
    $normCampus = normalize_campus($campus);
    $insertCampus = $normCampus !== '' ? $normCampus : 'longshan';
    $ver = clip_text($appVersion, 32);
    $stmt = $pdo->prepare(
        'INSERT INTO daily_active (active_date, user_id, app_version, campus, created_at)
         VALUES (?, ?, ?, ?, ?)
         ON DUPLICATE KEY UPDATE
           app_version = IF(VALUES(app_version) <> "", VALUES(app_version), app_version),
           campus = IF(? <> "", ?, campus)'
    );
    $stmt->execute([today_str(), $userId, $ver, $insertCampus, now_str(), $normCampus, $normCampus]);
}

/**
 * Seamlessly migrate an older random UUID user into the new stable device-hash user ID
 * so existing users upgrading do not get double-counted and keep notes/messages/feedbacks.
 */
function merge_legacy_user(PDO $pdo, string $legacyId, string $newId): bool
{
    if ($legacyId === '' || $legacyId === $newId || $legacyId === 'admin_official') {
        return false;
    }
    if (!valid_user_id($legacyId) || !valid_user_id($newId)) {
        return false;
    }

    $pdo->beginTransaction();
    try {
        $qOld = $pdo->prepare('SELECT * FROM app_users WHERE user_id = ? FOR UPDATE');
        $qOld->execute([$legacyId]);
        $old = $qOld->fetch();
        if (!$old) {
            $pdo->commit();
            return true;
        }

        $qCur = $pdo->prepare('SELECT * FROM app_users WHERE user_id = ? FOR UPDATE');
        $qCur->execute([$newId]);
        $cur = $qCur->fetch();

        if (!$cur) {
            $ins = $pdo->prepare(
                'INSERT INTO app_users (user_id, nickname, app_version, device_model, campus, ux_opt_in, ux_settings, admin_note, is_pinned, is_banned, ban_reason, first_seen_at, last_seen_at)
                 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)'
            );
            $ins->execute([
                $newId,
                (string)$old['nickname'],
                (string)$old['app_version'],
                (string)$old['device_model'],
                (string)$old['campus'],
                (int)$old['ux_opt_in'],
                (string)$old['ux_settings'],
                (string)($old['admin_note'] ?? ''),
                (int)($old['is_pinned'] ?? 0),
                (int)$old['is_banned'],
                (string)$old['ban_reason'],
                (string)$old['first_seen_at'],
                (string)$old['last_seen_at'],
            ]);
        } else {
            $firstSeen = strcmp((string)$old['first_seen_at'], (string)$cur['first_seen_at']) < 0
                ? (string)$old['first_seen_at']
                : (string)$cur['first_seen_at'];
            $lastSeen = strcmp((string)$old['last_seen_at'], (string)$cur['last_seen_at']) > 0
                ? (string)$old['last_seen_at']
                : (string)$cur['last_seen_at'];
            $nick = trim((string)$cur['nickname']) !== '' ? (string)$cur['nickname'] : (string)$old['nickname'];
            $note = trim((string)($cur['admin_note'] ?? '')) !== '' ? (string)$cur['admin_note'] : (string)($old['admin_note'] ?? '');
            $pinned = max((int)($cur['is_pinned'] ?? 0), (int)($old['is_pinned'] ?? 0));
            $banned = max((int)$cur['is_banned'], (int)$old['is_banned']);
            $banReason = trim((string)$cur['ban_reason']) !== '' ? (string)$cur['ban_reason'] : (string)$old['ban_reason'];
            $upd = $pdo->prepare(
                'UPDATE app_users
                 SET nickname = ?, admin_note = ?, is_pinned = ?, is_banned = ?, ban_reason = ?, first_seen_at = ?, last_seen_at = ?
                 WHERE user_id = ?'
            );
            $upd->execute([$nick, $note, $pinned, $banned, $banReason, $firstSeen, $lastSeen, $newId]);
        }

        $pdo->prepare(
            'INSERT IGNORE INTO daily_active (active_date, user_id, app_version, campus, created_at)
             SELECT active_date, ?, app_version, campus, created_at FROM daily_active WHERE user_id = ?'
        )->execute([$newId, $legacyId]);
        $pdo->prepare('DELETE FROM daily_active WHERE user_id = ?')->execute([$legacyId]);

        $pdo->prepare('UPDATE direct_messages SET target_user_id = ? WHERE target_user_id = ?')
            ->execute([$newId, $legacyId]);

        $pdo->prepare(
            'INSERT IGNORE INTO message_reads (message_id, user_id, read_at)
             SELECT message_id, ?, read_at FROM message_reads WHERE user_id = ?'
        )->execute([$newId, $legacyId]);
        $pdo->prepare('DELETE FROM message_reads WHERE user_id = ?')->execute([$legacyId]);

        $pdo->prepare('UPDATE feedbacks SET user_id = ? WHERE user_id = ?')
            ->execute([$newId, $legacyId]);
        $pdo->prepare('UPDATE guestbook_posts SET user_id = ? WHERE user_id = ?')
            ->execute([$newId, $legacyId]);

        $pdo->prepare('DELETE FROM app_users WHERE user_id = ?')->execute([$legacyId]);
        $pdo->commit();
        return true;
    } catch (Throwable $e) {
        if ($pdo->inTransaction()) {
            $pdo->rollBack();
        }
        error_log('[stdu-api] legacy merge failed: ' . $e->getMessage());
        return false;
    }
}

function check_rate_limit(PDO $pdo, string $bucketKey, int $cooldownSec, int $maxInWindow, int $windowSec): ?string
{
    $now = time();
    $key = substr($bucketKey, 0, 120);

    $stmt = $pdo->prepare('SELECT last_hit_at, hit_count, window_start FROM rate_limits WHERE bucket_key = ?');
    $stmt->execute([$key]);
    $row = $stmt->fetch();

    if (!$row) {
        $ins = $pdo->prepare(
            'INSERT INTO rate_limits (bucket_key, last_hit_at, hit_count, window_start)
             VALUES (?, ?, 1, ?)
             ON DUPLICATE KEY UPDATE last_hit_at = VALUES(last_hit_at), hit_count = hit_count + 1'
        );
        $ins->execute([$key, $now, $now]);
        return null;
    }

    $lastHit = (int)$row['last_hit_at'];
    $hitCount = (int)$row['hit_count'];
    $winStart = (int)$row['window_start'];

    if ($cooldownSec > 0 && ($now - $lastHit) < $cooldownSec) {
        $wait = $cooldownSec - ($now - $lastHit);
        return "操作太频繁，请 {$wait} 秒后再试";
    }

    if (($now - $winStart) >= $windowSec) {
        $hitCount = 1;
        $winStart = $now;
    } else {
        if ($hitCount >= $maxInWindow) {
            return '当前提交次数已达上限，请稍后再试';
        }
        $hitCount++;
    }

    $upd = $pdo->prepare(
        'UPDATE rate_limits SET last_hit_at = ?, hit_count = ?, window_start = ? WHERE bucket_key = ?'
    );
    $upd->execute([$now, $hitCount, $winStart, $key]);

    // Occasional lightweight cleanup of expired buckets.
    if (($now % 97) === 0) {
        $pdo->prepare('DELETE FROM rate_limits WHERE last_hit_at < ?')->execute([$now - 86400]);
    }
    return null;
}

function unread_message_count(PDO $pdo, string $userId): int
{
    $stmt = $pdo->prepare(
        'SELECT COUNT(*) FROM direct_messages m
         LEFT JOIN message_reads r ON r.message_id = m.id AND r.user_id = ?
         WHERE (m.target_user_id = ? AND m.is_read = 0)
            OR (m.target_user_id IS NULL AND r.message_id IS NULL)'
    );
    $stmt->execute([$userId, $userId]);
    return (int)$stmt->fetchColumn();
}

function h(string $s): string
{
    return htmlspecialchars($s, ENT_QUOTES | ENT_SUBSTITUTE, 'UTF-8');
}

/**
 * Built-in baseline blocked terms for public guestbook (supplemented by DB blocked_words table).
 *
 * @return list<string>
 */
function default_blocked_words(): array
{
    return [
        // 常见粗口与人身攻击
        '操你妈', '草你妈', '肏你妈', '日你妈', '干你妈', '操你娘', '草泥马', '妈逼', '妈的逼',
        '傻逼', '煞笔', '沙比', '傻屄', '装逼', '牛逼死', '狗逼', '臭逼', '贱逼', '烂逼',
        '去死吧', '死全家', '全家死', '你妈死', '妈死了', '孤儿院', '贱人', '贱货', '婊子',
        '杂种', '畜生', '狗杂种', '王八蛋', '滚蛋', '吃屎', '脑残', '智障', '弱智', '废物东西',
        'cnm', 'nmsl', 'sb', 'tmd', 'nmb', 'mlgb', 'fuck', 'bitch', 'shit', 'whore', 'slut', 'dick', 'pussy', 'cunt',
        // 色情低俗与不良引流
        '色情', '黄片', '毛片', '三级片', '成人视频', '成人电影', '成人网站', '色站', '福利视频',
        '约炮', '援交', '卖淫', '嫖娼', '招嫖', '裸聊', '裸照', '色图', '偷拍', '强奸', '迷奸', '乱伦',
        'porn', 'pornhub', 'xvideos', 'xnxx', 'onlyfans', 'hentai', 'av女优',
        // 赌博诈骗与黑灰产广告
        '赌博', '网赌', '博彩', '六合彩', '时时彩', '澳门赌场', '线上赌场', '威尼斯人', '葡京娱乐',
        '刷单兼职', '日赚千元', '高薪日结', '裸贷', '套现', '办假证', '代考', '替考', '枪手代写',
        '冰毒', '海洛因', '大麻', '摇头丸', '吸毒', '贩毒', '枪支买卖', '迷药', '催情药',
    ];
}

function to_halfwidth_ascii(string $text): string
{
    // Strip zero-width characters commonly used to bypass filters.
    $clean = preg_replace('/[\x{200B}-\x{200F}\x{202A}-\x{202E}\x{FEFF}]/u', '', $text) ?? $text;
    // Convert full-width ASCII (U+FF01..U+FF5E) and full-width space (U+3000).
    $clean = str_replace("\u{3000}", ' ', $clean);
    return preg_replace_callback('/[\x{FF01}-\x{FF5E}]/u', static function (array $m): string {
        $cp = mb_ord($m[0], 'UTF-8');
        return $cp !== false ? chr($cp - 0xFEE0) : $m[0];
    }, $clean) ?? $clean;
}

function contains_url_or_domain(string $text): bool
{
    $norm = strtolower(to_halfwidth_ascii($text));
    // Explicit schemes or www prefix (including obfuscated hxxp / fullwidth colon or ideographic dot).
    if (preg_match('/(?:https?|ftp|hxxps?)\s*:\s*\/\//i', $norm)) {
        return true;
    }
    if (preg_match('/(?<![a-z0-9])www[\.。][a-z0-9-]{2,}/iu', $norm)) {
        return true;
    }
    // Domain + common TLDs (requires alphabetic TLD so numbers like 1.0.4 or 3.5 are not flagged).
    $tlds = 'com|cn|net|org|edu|gov|top|xyz|vip|icu|cc|tv|me|io|app|club|shop|site|online|fun|ink|win|bid|pro|info|biz|co|la|pw|tk|ml|ga|cf|gq|ru|jp|kr|uk|de|hk|tw|mo|gg|link|live|work|wang|ren|pub|cloud|store|tech|dev|ai|moe|ac|cx|sx|to|ly|gl|be|in|us|ca|au|xyz';
    if (preg_match('/(?<![a-z0-9])[a-z0-9-]{2,63}(?:[\.。][a-z0-9-]{1,63})*[\.。](?:' . $tlds . ')(?![a-z0-9])/iu', $norm)) {
        return true;
    }
    // Short invite domains and raw IPv4 addresses.
    if (preg_match('/(?<![a-z0-9])(?:t\.me|dwz\.cn|bit\.ly|tinyurl|suo\.im|url\.cn)\//i', $norm)) {
        return true;
    }
    if (preg_match('/(?<!\d)(?:25[0-5]|2[0-4]\d|1?\d?\d)(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3}(?::\d{1,5})?(?:\/|\b)/', $norm)) {
        return true;
    }
    return false;
}

/**
 * Validate guestbook nickname and content against URL filter + built-in and DB blocked words.
 * Returns Chinese error message when blocked, or null when clean.
 */
function check_guestbook_content(PDO $pdo, string $nickname, string $content): ?string
{
    if (contains_url_or_domain($nickname) || contains_url_or_domain($content)) {
        return '留言与昵称禁止包含网站链接或网址，请修改后再发布';
    }

    $words = default_blocked_words();
    try {
        $custom = $pdo->query('SELECT word FROM blocked_words')->fetchAll(PDO::FETCH_COLUMN);
        foreach ($custom as $w) {
            $w = trim((string)$w);
            if ($w !== '') {
                $words[] = $w;
            }
        }
    } catch (Throwable $e) {
        // Ignore if blocked_words table is not yet migrated.
    }

    $combined = $nickname . "\n" . $content;
    $normLower = mb_strtolower(to_halfwidth_ascii($combined), 'UTF-8');
    // Collapse whitespace and common obfuscation separators for multi-character Chinese matching.
    $collapsed = preg_replace('/[\s\*\#\@\_\-\.\,\!\?\~\·\•\|\/\\\`\'\"]+/u', '', $normLower) ?? $normLower;

    foreach ($words as $rawWord) {
        $w = mb_strtolower(to_halfwidth_ascii(trim($rawWord)), 'UTF-8');
        if ($w === '') {
            continue;
        }
        if (preg_match('/^[a-z0-9]+$/', $w)) {
            if (preg_match('/(?<![a-z])' . preg_quote($w, '/') . '(?![a-z])/i', $normLower)) {
                return '留言包含不雅或违禁词汇，请文明发言';
            }
        } else {
            $wCollapsed = preg_replace('/[\s\*\#\@\_\-\.\,\!\?\~\·\•\|\/\\\`\'\"]+/u', '', $w) ?? $w;
            if ($wCollapsed !== '' && mb_strpos($collapsed, $wCollapsed, 0, 'UTF-8') !== false) {
                return '留言包含不雅或违禁词汇，请文明发言';
            }
        }
    }
    return null;
}
