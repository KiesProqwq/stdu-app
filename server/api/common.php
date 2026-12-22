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
    return strcasecmp($uid, 'admin_official') !== 0 && (bool)preg_match('/^[a-zA-Z0-9_-]{8,64}$/D', $uid);
}

/** Opaque per-author key for client-side user blocking without exposing raw user_id. */
function guestbook_author_key(string $userId): string
{
    $cfg = app_config();
    $secret = (string)($cfg['author_hmac_key'] ?? $cfg['admin_token'] ?? 'stdu-guestbook');
    return substr(hash_hmac('sha256', 'guestbook-author-v1:' . $userId, $secret), 0, 16);
}

const PLATFORM_PATTERNS = [
    'ios' => '^stdu_ios_[0-9a-f]{32}$',
    'android' => '^stdu_[0-9a-f]{12}$',
];

function client_platform(mixed $value): string
{
    return is_string($value) && isset(PLATFORM_PATTERNS[$value]) ? $value : 'unknown';
}

function platform_from_id(string $uid): string
{
    foreach (PLATFORM_PATTERNS as $platform => $pattern) {
        if (preg_match('/' . $pattern . '/D', $uid)) {
            return $platform;
        }
    }
    return 'unknown';
}

// For historical rows whose owner has been cleared. Only pass a fixed SQL column name.
function platform_from_id_sql(string $column): string
{
    $sql = 'CASE';
    foreach (PLATFORM_PATTERNS as $platform => $pattern) {
        $sql .= " WHEN $column COLLATE utf8mb4_bin REGEXP '$pattern' THEN '$platform'";
    }
    return $sql . " ELSE 'unknown' END";
}

function request_platform(array $body = []): string
{
    $query = client_platform($_GET['platform'] ?? null);
    $posted = client_platform($body['platform'] ?? null);
    if ($query !== 'unknown' && $posted !== 'unknown' && $posted !== $query) {
        error_log('[stdu-api] conflicting platform in request body and URL');
    }
    return $posted !== 'unknown' ? $posted : $query;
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
    string $uxSettings = '',
    string $platform = 'unknown'
): array {
    $now = now_str();
    $ver = clip_text($appVersion, 32);
    $dev = $uxOptIn === true ? clip_text($deviceModel, 64) : '';
    $nick = $nickname !== null ? clip_text($nickname, 32) : '';
    $normCampus = normalize_campus($campus);
    $insertCampus = $normCampus !== '' ? $normCampus : 'longshan';
    $optVal = $uxOptIn === true ? 1 : 0;
    $settingsText = $uxOptIn === true ? clip_text($uxSettings, 160) : '';

    $declared = client_platform($platform);
    $inferred = platform_from_id($userId);
    $candidate = $inferred !== 'unknown' ? $inferred : $declared;
    // Preserve the first known platform atomically, even on concurrent first requests.
    $uxUpdate = match ($uxOptIn) {
        false => ', ux_opt_in = 0, device_model = "", ux_settings = ""',
        true => ', ux_opt_in = 1,
                 device_model = IF(VALUES(device_model) <> "", VALUES(device_model), device_model),
                 ux_settings = IF(VALUES(ux_settings) <> "", VALUES(ux_settings), ux_settings)',
        null => '',
    };
    $stmt = $pdo->prepare(
        'INSERT INTO app_users (user_id, nickname, app_version, device_model, campus, platform, ux_opt_in, ux_settings, first_seen_at, last_seen_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
         ON DUPLICATE KEY UPDATE
           last_seen_at = VALUES(last_seen_at),
           platform = IF(platform IN ("ios", "android"), platform, VALUES(platform)),
           app_version = IF(VALUES(app_version) <> "", VALUES(app_version), app_version),
           nickname = IF(VALUES(nickname) <> "", VALUES(nickname), nickname),
           campus = IF(? <> "", VALUES(campus), campus)' . $uxUpdate
    );
    $stmt->execute([$userId, $nick, $ver, $dev, $insertCampus, $candidate,
        $optVal, $settingsText, $now, $now, $normCampus]);

    $q = $pdo->prepare('SELECT user_id, platform, nickname, campus, ux_opt_in, is_banned, ban_reason FROM app_users WHERE user_id = ?');
    $q->execute([$userId]);
    $row = $q->fetch();
    if (!$row || $row['user_id'] !== $userId) {
        json_err('用户标识不匹配');
    }
    $saved = client_platform($row['platform']);
    if (($declared !== 'unknown' && $declared !== $saved) || ($inferred !== 'unknown' && $inferred !== $saved)) {
        error_log("[stdu-api] platform conflict: saved=$saved inferred=$inferred declared=$declared");
    }
    return $row;
}

function require_not_banned(array $user): void
{
    if (!empty($user['is_banned'])) {
        $reason = trim((string)($user['ban_reason'] ?? ''));
        $msg = $reason !== '' ? "当前账号已被限制发言：{$reason}" : '当前账号已被管理员限制发言';
        json_err($msg, 403, 'banned');
    }
}

function record_daily_active(PDO $pdo, string $userId, string $appVersion = '', string $campus = '', ?bool $uxOptIn = null, string $platform = 'unknown'): void
{
    $normCampus = normalize_campus($campus);
    $insertCampus = $normCampus !== '' ? $normCampus : 'longshan';
    $ver = clip_text($appVersion, 32);
    $stmt = $pdo->prepare(
        'INSERT INTO daily_active (active_date, user_id, app_version, campus, platform, created_at)
         VALUES (?, ?, ?, ?, ?, ?)
         ON DUPLICATE KEY UPDATE
           platform = IF(platform IN ("ios", "android"), platform, VALUES(platform)),
           app_version = IF(VALUES(app_version) <> "", VALUES(app_version), app_version),
           campus = IF(? <> "", ?, campus)'
    );
    $snapshot = $platform === 'unknown' ? platform_from_id($userId) : client_platform($platform);
    $stmt->execute([today_str(), $userId, $ver, $insertCampus, $snapshot, now_str(), $normCampus, $normCampus]);
}

/**
 * Seamlessly migrate an older random UUID user into the new stable device-hash user ID
 * so existing users upgrading do not get double-counted and keep notes/messages/feedbacks.
 */
function merge_legacy_user(PDO $pdo, string $legacyId, string $newId): bool
{
    // Only the Android random-to-stable ID migration uses this endpoint.
    if ($legacyId === $newId || platform_from_id($legacyId) !== 'android' || platform_from_id($newId) !== 'android') {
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

        $foreign = $pdo->prepare('SELECT 1 FROM daily_active WHERE user_id IN (?, ?) AND platform = "ios" LIMIT 1 FOR UPDATE');
        $foreign->execute([$legacyId, $newId]);
        if ($old['user_id'] !== $legacyId || $old['platform'] === 'ios'
            || ($cur && ($cur['user_id'] !== $newId || $cur['platform'] === 'ios')) || $foreign->fetchColumn()) {
            $pdo->rollBack();
            error_log('[stdu-api] blocked incompatible legacy merge');
            return false;
        }

        if (!$cur) {
            $ins = $pdo->prepare(
                'INSERT INTO app_users (user_id, platform, nickname, app_version, device_model, campus, ux_opt_in, ux_settings, admin_note, is_pinned, is_banned, ban_reason, first_seen_at, last_seen_at)
                 VALUES (?, "android", ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)'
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
                 SET platform = "android", nickname = ?, admin_note = ?, is_pinned = ?, is_banned = ?, ban_reason = ?, first_seen_at = ?, last_seen_at = ?
                 WHERE user_id = ?'
            );
            $upd->execute([$nick, $note, $pinned, $banned, $banReason, $firstSeen, $lastSeen, $newId]);
        }

        $pdo->prepare(
            'INSERT INTO daily_active (active_date, user_id, app_version, campus, platform, created_at)
             SELECT active_date, ?, app_version, campus, "android", created_at FROM daily_active WHERE user_id = ?
             ON DUPLICATE KEY UPDATE platform = "android"'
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
        error_log('[stdu-api] legacy merge failed: ' . $e->getCode());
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

// The same switch gates delivery, read receipts and the admin send form.
function platform_broadcasts_enabled(): bool
{
    return !is_file(__DIR__ . '/.pause-platform-broadcasts');
}

function message_platform(string $platform): string
{
    return platform_broadcasts_enabled() && client_platform($platform) !== 'unknown' ? $platform : 'all';
}

const VISIBLE_BROADCAST = "(m.target_user_id IS NULL AND (m.target_platform = 'all' OR m.target_platform = ?))";
const VISIBLE_MESSAGE = '(m.target_user_id = BINARY ? OR ' . VISIBLE_BROADCAST . ')';
const UNREAD_MESSAGE = VISIBLE_MESSAGE . ' AND IF(m.target_user_id IS NULL, r.message_id IS NULL, m.is_read = 0)';

function unread_message_count(PDO $pdo, string $userId, string $platform = 'all'): int
{
    $stmt = $pdo->prepare(
        'SELECT COUNT(*) FROM direct_messages m
         LEFT JOIN message_reads r ON r.message_id = m.id AND r.user_id = ?
         WHERE ' . UNREAD_MESSAGE
    );
    $stmt->execute([$userId, $userId, $platform]);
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
        // 校园霸凌、挂人与人肉搜索
        '挂人', '人肉搜索', '求人肉', '人肉他', '人肉她', '社工库', '盒武器',
        '开户籍', '查户籍', '查开房', '查身份证', '卖个人信息', '爆手机号', '爆微信号', '爆qq号',
        '爆身份证', '爆住址', '爆家庭住址', '爆黑料', '发黑料', '曝光隐私', '泄露隐私', '造黄谣',
        '网暴', '网络暴力', '公开处刑', '校园霸凌', '活该被孤立', '活该被欺负',
        '孤立他', '孤立她', '一起孤立', '全班孤立', '全宿舍孤立', '滚出学校', '滚出宿舍', '滚出班级', '滚出铁大', '赶紧退学',
        '打死你', '弄死你', '砍死你', '捅死你', '整死你', '搞死你', '干死你', '揍死你', '打残你', '打断腿',
        '堵校门', '校门口堵', '放学别走', '放学堵', '下课堵', '找人打你', '叫人打你', '群殴',
        '去跳楼', '跳楼吧', '割腕吧', '去自杀', '自杀吧', '不如去死', '赶紧去死', '早点去死', '怎么不去死', '自我了断',
        '死变态', '死肥猪', '死胖子', '绿茶婊', '心机婊', '骚货',
        // 校园贷、代课代写与兼职诈骗
        '校园贷', '学生贷', '无抵押贷款', '无征信贷款', '黑户贷款', '秒批贷款', '秒放款',
        '低息放款', '私人借贷', '私人放款', '高利贷', '套路贷', '培训贷', '美容贷', '凭学生证借钱', '学生证贷款', '急用钱找我',
        '替课', '代上课', '替上课', '代点名', '替点名', '代签到', '替签到', '代签退', '替签退', '代打卡', '替打卡',
        '替跑', '代体测', '替体测', '代刷步数', '代刷课', '代刷网课', '网课代刷', '有偿刷课', '收费刷课',
        '帮刷网课', '代看网课', '代刷学时', '代刷二课', '代抢课', '有偿抢课',
        '代做作业', '代做毕设', '代做课设', '代做课程设计', '代做实验', '代做代码', '代做ppt',
        '代画图', '代画cad', '有偿代做', '接代做', '求代做',
        '论文代发', '代发论文', '四六级包过', '四六级答案', '考研助考', '考前答案', '卖答案', '作弊器材',
        '假病假条', '假病历', '假诊断证明', '假学生证', '假公章', '刻假章',
        '刷单', '刷単', '垫付返现', '刷流水', '跑分兼职', '银行卡跑分', '手机口', '架设goip', '买卖两卡',
        '租微信', '收微信号', '租qq', '租支付宝', '租银行卡', '收银行卡', '收手机卡', '收电话卡', '高价收卡',
        '日赚百元', '日赚几百', '轻松日赚', '一单一结', '在家日结', '零门槛高薪', '无押金日结', '学生可做日结',
        '高薪招聘兼职', '招打字员', '打字员兼职', '招点赞员', '点赞赚钱', '看视频赚钱', '动动手指赚钱',
        '免费领皮肤', '免费领点券', '稳赚不赔', '杀猪盘', '带单老师',
        // 谐音、拼音缩写与变体词
        '操尼玛', '曹尼玛', '曹你妈', '草拟吗', '草泥妈', '艹你妈', '艹你娘', '艹你大爷', '艹泥马', '肏你娘',
        '操你全家', '草你全家', '日你全家', '干你全家', '操你大爷', '草你大爷', '操你祖宗', '去你妈的', '滚你妈的', '去尼玛',
        '妈屄', '你麻痹', '你妈比', '你马痹', '妈了个巴子', '妈卖批', '麻卖批', '妈买批',
        '你妈炸了', '你妈没了', '你妈飞了', '你马死了', '尼玛死了', '死妈', '司马玩意', '司马东西', '司马货', '全家暴毙', '出门被车撞',
        '傻比', '傻币', '傻批', '傻吊', '傻叉', '沙逼', '沙币', '沙叉', '煞逼', '煞比', '傻缺', '二逼', '傻b', '煞b',
        '脑瘫', '低能儿', '畜牲', '狗东西', '狗日的', '狗娘养的', '杂碎', '贱种', '滚犊子',
        '福利姬', '黄色网站', '黄色直播', '菠菜网', '菠菜平台', '棋牌上下分', '上下分客服', '回血上岸', '带人回血',
        'cnmb', 'rnm', 'gnm', 'qnm', 'qnmd', 'gnmd', 'ctmd', 'wcnm', 'nmlgb', 'wqnmlgb', 'wdnmd', 'mmp', 'smwy', 'sabi', 'shabi',
        'caonima', 'nimabi', 'nimasile', 'qunima', 'tamade', 'gundan', 'naocan', 'zhizhang', 'biaozi',
        'fucking', 'fucker', 'motherfucker', 'bullshit', 'asshole', 'bastard', 'dickhead', 'fck', 'fuk', 'btch',
    ];
}

/**
 * Context-aware blocked patterns for terms with common benign campus compounds.
 *
 * @return list<string>
 */
function default_blocked_patterns(): array
{
    return [
        // 开盒（排除“打开盒子/盒饭/盒装/开盒测评”等日常用法）
        '/(?<![打拆撕揭掀])开盒(?!子|饭|装|盖|测评)/u',
        // 代课（排除“代课老师/教师”）
        '/代课(?!老师|教师)/u',
        // 代写（排除“现代/当代/古代/近代写作”）
        '/(?<![现当古近])代写/u',
        // 校园代跑（排除“代跑腿”）
        '/代跑(?!腿)/u',
    ];
}

function to_halfwidth_ascii(string $text): string
{
    // Strip zero-width and invisible formatting characters commonly used to bypass filters.
    $clean = preg_replace('/[\x{00AD}\x{200B}-\x{200F}\x{202A}-\x{202E}\x{2060}-\x{206F}\x{FEFF}]/u', '', $text) ?? $text;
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

    $fields = [];
    foreach ([$nickname, $content] as $rawField) {
        $normLower = mb_strtolower(to_halfwidth_ascii($rawField), 'UTF-8');
        // Collapse whitespace, punctuation and symbols for obfuscation-resistant matching.
        $collapsed = preg_replace('/[\s\p{P}\p{S}]+/u', '', $normLower) ?? $normLower;
        $fields[] = [$normLower, $collapsed];
    }

    foreach (default_blocked_patterns() as $pattern) {
        foreach ($fields as [, $collapsed]) {
            if ($collapsed !== '' && preg_match($pattern, $collapsed) === 1) {
                return '留言包含不雅或违禁词汇，请文明发言';
            }
        }
    }

    foreach ($words as $rawWord) {
        $w = mb_strtolower(to_halfwidth_ascii(trim($rawWord)), 'UTF-8');
        if ($w === '') {
            continue;
        }
        if (preg_match('/^[a-z0-9]+$/', $w)) {
            $sep = strlen($w) >= 3 ? '[\s\p{P}\p{S}]*' : '[\p{P}\p{S}]*';
            $pattern = '/(?<![a-z])' . implode($sep, str_split($w)) . '(?![a-z])/iu';
            foreach ($fields as [$normLower]) {
                if ($normLower !== '' && preg_match($pattern, $normLower) === 1) {
                    return '留言包含不雅或违禁词汇，请文明发言';
                }
            }
        } else {
            $wCollapsed = preg_replace('/[\s\p{P}\p{S}]+/u', '', $w) ?? $w;
            if ($wCollapsed === '') {
                continue;
            }
            $startsAscii = preg_match('/^[a-z]/', $wCollapsed) === 1;
            $endsAscii = preg_match('/[a-z]$/', $wCollapsed) === 1;
            if ($startsAscii || $endsAscii) {
                $pattern = '/' . ($startsAscii ? '(?<![a-z])' : '') . preg_quote($wCollapsed, '/') . ($endsAscii ? '(?![a-z])' : '') . '/iu';
                foreach ($fields as [, $collapsed]) {
                    if ($collapsed !== '' && preg_match($pattern, $collapsed) === 1) {
                        return '留言包含不雅或违禁词汇，请文明发言';
                    }
                }
            } else {
                foreach ($fields as [, $collapsed]) {
                    if ($collapsed !== '' && mb_strpos($collapsed, $wCollapsed, 0, 'UTF-8') !== false) {
                        return '留言包含不雅或违禁词汇，请文明发言';
                    }
                }
            }
        }
    }
    return null;
}
