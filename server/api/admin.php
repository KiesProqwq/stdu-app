<?php
declare(strict_types=1);

define('STDU_API_BOOT', true);
require_once __DIR__ . '/common.php';

$cfg = app_config();
$siteName = (string)($cfg['site_name'] ?? '铁大通后台管理');
$adminToken = (string)($cfg['admin_token'] ?? '');

session_name('STDU_ADMIN_SID');
session_set_cookie_params([
    'lifetime' => 86400 * 7,
    'path' => '',
    'secure' => !empty($_SERVER['HTTPS']) && $_SERVER['HTTPS'] !== 'off',
    'httponly' => true,
    'samesite' => 'Lax',
]);
session_start();

header('Content-Type: text/html; charset=utf-8');
header('X-Frame-Options: DENY');
header('X-Content-Type-Options: nosniff');
header('Referrer-Policy: no-referrer');

$pdo = db();
$flash = '';
$flashErr = false;

if (empty($_SESSION['csrf'])) {
    $_SESSION['csrf'] = bin2hex(random_bytes(20));
}
$csrf = (string)$_SESSION['csrf'];
$authed = !empty($_SESSION['stdu_admin_authed']);

if ($_SERVER['REQUEST_METHOD'] === 'POST') {
    $op = (string)($_POST['op'] ?? '');
    if ($op === 'login') {
        $input = trim((string)($_POST['token'] ?? ''));
        $limitErr = check_rate_limit($pdo, 'adm_login:' . client_ip(), 1, 15, 600);
        if ($limitErr !== null) {
            $flash = $limitErr;
            $flashErr = true;
        } elseif ($adminToken !== '' && hash_equals($adminToken, $input)) {
            session_regenerate_id(true);
            $_SESSION['stdu_admin_authed'] = true;
            $_SESSION['csrf'] = bin2hex(random_bytes(20));
            header('Location: admin.php');
            exit;
        } else {
            $flash = '管理口令不正确';
            $flashErr = true;
        }
    } elseif ($authed) {
        $postedCsrf = (string)($_POST['csrf'] ?? '');
        if (!hash_equals($csrf, $postedCsrf)) {
            $flash = '表单已过期，请重试';
            $flashErr = true;
        } else {
            try {
                switch ($op) {
                    case 'logout':
                        $_SESSION = [];
                        session_destroy();
                        header('Location: admin.php');
                        exit;

                    case 'send_message':
                        $target = trim((string)($_POST['target_user_id'] ?? ''));
                        $title = clip_text((string)($_POST['title'] ?? ''), 80);
                        $content = clip_text((string)($_POST['content'] ?? ''), 2000);
                        if ($target !== '' && !valid_user_id($target)) {
                            throw new RuntimeException('目标用户 ID 格式无效');
                        }
                        if ($content === '') {
                            throw new RuntimeException('消息内容不能为空');
                        }
                        $finalTitle = $title !== '' ? $title : ($target === '' ? '全员通知' : '开发者消息');
                        $stmt = $pdo->prepare(
                            'INSERT INTO direct_messages (target_user_id, title, content, is_read, created_at)
                             VALUES (?, ?, ?, 0, ?)'
                        );
                        $stmt->execute([$target === '' ? null : $target, $finalTitle, $content, now_str()]);
                        $flash = $target === '' ? '已发送全员公告' : "已向 {$target} 发送定向消息";
                        break;

                    case 'delete_message':
                        $id = (int)($_POST['id'] ?? 0);
                        if ($id > 0) {
                            $pdo->prepare('DELETE FROM message_reads WHERE message_id = ?')->execute([$id]);
                            $pdo->prepare('DELETE FROM direct_messages WHERE id = ?')->execute([$id]);
                            $flash = "已删除消息 #{$id}";
                        }
                        break;

                    case 'reply_feedback':
                        $id = (int)($_POST['id'] ?? 0);
                        $reply = clip_text((string)($_POST['reply'] ?? ''), 2000);
                        $alsoDm = !empty($_POST['also_dm']);
                        if ($id <= 0 || $reply === '') {
                            throw new RuntimeException('回复内容不能为空');
                        }
                        $q = $pdo->prepare('SELECT id, user_id, content FROM feedbacks WHERE id = ?');
                        $q->execute([$id]);
                        $fb = $q->fetch();
                        if (!$fb) {
                            throw new RuntimeException('反馈记录不存在');
                        }
                        $now = now_str();
                        $pdo->prepare(
                            'UPDATE feedbacks SET admin_reply = ?, status = "replied", replied_at = ? WHERE id = ?'
                        )->execute([$reply, $now, $id]);

                        if ($alsoDm) {
                            $snippet = clip_text((string)$fb['content'], 36);
                            $dmBody = "你提交的反馈「{$snippet}」已有回复：\n\n{$reply}";
                            $pdo->prepare(
                                'INSERT INTO direct_messages (target_user_id, feedback_id, title, content, is_read, created_at)
                                 VALUES (?, ?, "反馈回复", ?, 0, ?)'
                            )->execute([(string)$fb['user_id'], $id, $dmBody, $now]);
                        }
                        $flash = $alsoDm ? "已回复反馈 #{$id} 并推送定向消息" : "已回复反馈 #{$id}";
                        break;

                    case 'close_feedback':
                        $id = (int)($_POST['id'] ?? 0);
                        if ($id > 0) {
                            $pdo->prepare('UPDATE feedbacks SET status = "closed" WHERE id = ?')->execute([$id]);
                            $flash = "已关闭反馈 #{$id}";
                        }
                        break;

                    case 'admin_post_guestbook':
                        $nick = clip_text((string)($_POST['nickname'] ?? '开发者'), 20);
                        $content = clip_text((string)($_POST['content'] ?? ''), 500);
                        $pinned = !empty($_POST['is_pinned']) ? 1 : 0;
                        if ($content === '') {
                            throw new RuntimeException('留言内容不能为空');
                        }
                        $pdo->prepare(
                            'INSERT INTO guestbook_posts (user_id, nickname, content, is_pinned, is_admin, is_deleted, client_ip, created_at)
                             VALUES ("admin_official", ?, ?, ?, 1, 0, ?, ?)'
                        )->execute([$nick !== '' ? $nick : '开发者', $content, $pinned, client_ip(), now_str()]);
                        $flash = '已发布官方留言';
                        break;

                    case 'toggle_pin':
                        $id = (int)($_POST['id'] ?? 0);
                        if ($id > 0) {
                            $pdo->prepare('UPDATE guestbook_posts SET is_pinned = 1 - is_pinned WHERE id = ?')->execute([$id]);
                            $flash = "已切换留言 #{$id} 置顶状态";
                        }
                        break;

                    case 'toggle_delete_post':
                        $id = (int)($_POST['id'] ?? 0);
                        if ($id > 0) {
                            $pdo->prepare('UPDATE guestbook_posts SET is_deleted = 1 - is_deleted WHERE id = ?')->execute([$id]);
                            $flash = "已切换留言 #{$id} 显示/删除状态";
                        }
                        break;

                    case 'add_blocked_words':
                        $rawWords = (string)($_POST['words'] ?? '');
                        $parts = preg_split('/[\r\n,，]+/u', $rawWords) ?: [];
                        $added = 0;
                        $insWord = $pdo->prepare('INSERT IGNORE INTO blocked_words (word, created_at) VALUES (?, ?)');
                        $now = now_str();
                        foreach ($parts as $w) {
                            $clean = clip_text($w, 64);
                            if ($clean !== '') {
                                $insWord->execute([$clean, $now]);
                                $added += $insWord->rowCount();
                            }
                        }
                        $flash = $added > 0 ? "已添加 {$added} 个自定义屏蔽词" : '未添加新屏蔽词（可能为空或已存在）';
                        break;

                    case 'delete_blocked_word':
                        $wid = (int)($_POST['id'] ?? 0);
                        if ($wid > 0) {
                            $pdo->prepare('DELETE FROM blocked_words WHERE id = ?')->execute([$wid]);
                            $flash = '已删除该自定义屏蔽词';
                        }
                        break;

                    case 'toggle_ban':
                        $uid = trim((string)($_POST['user_id'] ?? ''));
                        $reason = clip_text((string)($_POST['ban_reason'] ?? '违反社区规范'), 120);
                        if (!valid_user_id($uid)) {
                            throw new RuntimeException('无效用户 ID');
                        }
                        $q = $pdo->prepare('SELECT is_banned FROM app_users WHERE user_id = ?');
                        $q->execute([$uid]);
                        $row = $q->fetch();
                        if ($row) {
                            $next = empty($row['is_banned']) ? 1 : 0;
                            $pdo->prepare('UPDATE app_users SET is_banned = ?, ban_reason = ? WHERE user_id = ?')
                                ->execute([$next, $next ? $reason : '', $uid]);
                            $flash = $next ? "已封禁用户 {$uid}" : "已解封用户 {$uid}";
                        }
                        break;

                    case 'save_user_note':
                        $uid = trim((string)($_POST['user_id'] ?? ''));
                        $note = clip_text((string)($_POST['admin_note'] ?? ''), 120);
                        if (!valid_user_id($uid)) {
                            throw new RuntimeException('无效用户 ID');
                        }
                        // Adding a note automatically pins the user; clearing it unpins.
                        $pinned = $note !== '' ? 1 : 0;
                        $pdo->prepare('UPDATE app_users SET admin_note = ?, is_pinned = ? WHERE user_id = ?')
                            ->execute([$note, $pinned, $uid]);
                        $flash = $note !== '' ? "已保存 {$uid} 的备注并默认置顶" : "已清空 {$uid} 的备注并取消置顶";
                        break;

                    case 'toggle_pin_user':
                        $uid = trim((string)($_POST['user_id'] ?? ''));
                        if (!valid_user_id($uid)) {
                            throw new RuntimeException('无效用户 ID');
                        }
                        $pdo->prepare('UPDATE app_users SET is_pinned = 1 - is_pinned WHERE user_id = ?')
                            ->execute([$uid]);
                        $flash = "已切换用户 {$uid} 置顶状态";
                        break;

                    case 'purge_inactive_users':
                        $inactiveDays = max(7, min(365, (int)($_POST['inactive_days'] ?? 30)));
                        $keepPinned = !empty($_POST['keep_pinned']);
                        $cutoff = (new DateTimeImmutable(now_str()))->modify("-{$inactiveDays} days")->format('Y-m-d H:i:s');
                        $cond = $keepPinned ? 'last_seen_at < ? AND is_pinned = 0' : 'last_seen_at < ?';
                        $qIds = $pdo->prepare("SELECT user_id FROM app_users WHERE {$cond}");
                        $qIds->execute([$cutoff]);
                        $targetIds = $qIds->fetchAll(PDO::FETCH_COLUMN);
                        if (!$targetIds) {
                            $flash = "没有超过 {$inactiveDays} 天未活跃的可清理用户";
                        } else {
                            $pdo->beginTransaction();
                            try {
                                $delReads = $pdo->prepare('DELETE FROM message_reads WHERE user_id = ?');
                                $delUser = $pdo->prepare('DELETE FROM app_users WHERE user_id = ?');
                                foreach ($targetIds as $tid) {
                                    $delReads->execute([(string)$tid]);
                                    $delUser->execute([(string)$tid]);
                                }
                                $pdo->commit();
                                $flash = '已清理 ' . count($targetIds) . " 位超过 {$inactiveDays} 天未活跃（疑似卸载）的用户（历史每日活跃趋势已保留）";
                            } catch (Throwable $e) {
                                if ($pdo->inTransaction()) {
                                    $pdo->rollBack();
                                }
                                throw $e;
                            }
                        }
                        break;
                }
            } catch (Throwable $e) {
                $flash = $e->getMessage();
                $flashErr = true;
            }
        }
    }
}

$tab = (string)($_GET['tab'] ?? 'overview');
if (!in_array($tab, ['overview', 'messages', 'feedbacks', 'guestbook', 'users'], true)) {
    $tab = 'overview';
}
$prefillTarget = trim((string)($_GET['target'] ?? ''));
if ($prefillTarget !== '' && !valid_user_id($prefillTarget)) {
    $prefillTarget = '';
}
$fbFilter = (string)($_GET['fb_status'] ?? 'all');
$campusFilter = (string)($_GET['campus'] ?? 'all');
$activityFilter = (string)($_GET['activity'] ?? 'all');
if (!in_array($activityFilter, ['all', 'active14', 'idle14', 'churn30'], true)) {
    $activityFilter = 'all';
}
$userQuery = clip_text((string)($_GET['q'] ?? ''), 64);
$showDeleted = !empty($_GET['show_deleted']);
$page = max(1, (int)($_GET['page'] ?? 1));
$trendDays = (int)($_GET['days'] ?? 14);
if (!in_array($trendDays, [7, 14, 30], true)) {
    $trendDays = 14;
}
$perPage = (int)($_GET['per_page'] ?? 50);
if (!in_array($perPage, [20, 50, 100, 200], true)) {
    $perPage = 50;
}

/**
 * Render unlimited pagination bar with direct page jump.
 *
 * @param array<string, string|int> $params
 */
function render_pager(int $page, int $totalPages, int $totalItems, array $params): void
{
    if ($totalItems <= 0) {
        return;
    }
    $buildUrl = static function (int $p) use ($params): string {
        $q = $params;
        $q['page'] = $p;
        return '?' . http_build_query($q);
    };
    $start = max(1, $page - 2);
    $end = min($totalPages, $page + 2);
    echo '<div class="pager">';
    echo '<span class="pager-info">共 ' . $totalItems . ' 条 · 第 ' . $page . ' / ' . $totalPages . ' 页</span>';
    if ($totalPages > 1) {
        echo '<div class="pager-links">';
        if ($page > 1) {
            echo '<a class="btn btn-ghost btn-sm" href="' . h($buildUrl(1)) . '">首页</a>';
            echo '<a class="btn btn-ghost btn-sm" href="' . h($buildUrl($page - 1)) . '">上一页</a>';
        }
        if ($start > 1) {
            echo '<span class="pager-dots">…</span>';
        }
        for ($i = $start; $i <= $end; $i++) {
            $cls = $i === $page ? 'btn btn-sm' : 'btn btn-ghost btn-sm';
            echo '<a class="' . $cls . '" href="' . h($buildUrl($i)) . '">' . $i . '</a>';
        }
        if ($end < $totalPages) {
            echo '<span class="pager-dots">…</span>';
        }
        if ($page < $totalPages) {
            echo '<a class="btn btn-ghost btn-sm" href="' . h($buildUrl($page + 1)) . '">下一页</a>';
            echo '<a class="btn btn-ghost btn-sm" href="' . h($buildUrl($totalPages)) . '">末页</a>';
        }
        echo '<form method="get" class="pager-jump">';
        foreach ($params as $k => $v) {
            if ($k === 'page') continue;
            echo '<input type="hidden" name="' . h((string)$k) . '" value="' . h((string)$v) . '">';
        }
        echo '<input type="number" name="page" min="1" max="' . $totalPages . '" value="' . $page . '" aria-label="页码">';
        echo '<button type="submit" class="btn-ghost btn-sm">跳转</button>';
        echo '</form>';
        echo '</div>';
    }
    echo '</div>';
}
?>
<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title><?= h($siteName) ?></title>
<style>
:root{--bg:#f5f6f8;--card:#fff;--ink:#1d1d1f;--muted:#6e6e73;--brand:#174b8e;--brand-soft:#e8edf4;--danger:#c62828;--ok:#1b7f4b;--line:#e5e7eb}
*{box-sizing:border-box}
body{margin:0;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,"PingFang SC","Microsoft YaHei",sans-serif;background:var(--bg);color:var(--ink);line-height:1.5}
header{background:var(--brand);color:#fff;padding:14px 20px;display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px}
header h1{margin:0;font-size:18px;font-weight:700}
.wrap{max-width:1280px;margin:0 auto;padding:18px 16px 60px}
.tabs{display:flex;gap:8px;flex-wrap:wrap;margin-bottom:16px}
.tab{padding:8px 14px;border-radius:10px;text-decoration:none;color:var(--ink);background:var(--card);border:1px solid var(--line);font-size:14px;font-weight:500}
.tab.active{background:var(--brand);color:#fff;border-color:var(--brand)}
.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(160px,1fr));gap:12px;margin-bottom:18px}
.stat{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:14px 16px}
.stat .k{font-size:12px;color:var(--muted)}
.stat .v{font-size:28px;font-weight:700;margin-top:4px;color:var(--brand)}
.stat .sub{font-size:12px;color:var(--muted);margin-top:4px}
.stat.warn .v{color:var(--danger)}
.card{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:16px;margin-bottom:16px}
.card h2{margin:0 0 12px;font-size:16px}
.flash{padding:10px 14px;border-radius:10px;margin-bottom:14px;font-size:14px;background:#e8f5e9;color:var(--ok);border:1px solid #c8e6c9}
.flash.err{background:#fdecea;color:var(--danger);border-color:#f5c6cb}
input[type=text],input[type=password],textarea{width:100%;padding:9px 11px;border:1px solid #cfd5de;border-radius:8px;font:inherit;font-size:14px;margin-bottom:10px}
textarea{min-height:82px;resize:vertical}
button,.btn{display:inline-block;padding:7px 13px;border-radius:8px;border:none;background:var(--brand);color:#fff;font-size:13px;font-weight:500;cursor:pointer;text-decoration:none;white-space:nowrap;flex-shrink:0}
.btn-ghost{background:var(--brand-soft);color:var(--brand)}
.btn-danger{background:#fdecea;color:var(--danger)}
.btn-sm{padding:5px 10px;font-size:12px}
table{width:100%;border-collapse:collapse;font-size:13px}
th,td{text-align:left;padding:10px 10px;border-bottom:1px solid var(--line);vertical-align:middle}
th{color:var(--muted);font-weight:600;white-space:nowrap}
.mono{font-family:ui-monospace,SFMono-Regular,Consolas,monospace;font-size:12px;word-break:break-all}
.nowrap{white-space:nowrap;word-break:normal}
.tag{display:inline-block;padding:2px 8px;border-radius:999px;font-size:11px;font-weight:600;background:var(--brand-soft);color:var(--brand);white-space:nowrap;line-height:1.4}
.tag.red{background:#fdecea;color:var(--danger)}
.tag.green{background:#e8f5e9;color:var(--ok)}
.tag.amber{background:#fef3c7;color:#b45309}
.tag.gray{background:#eceef2;color:#555}
.tags-row{display:flex;gap:5px;flex-wrap:wrap;align-items:center}
.item{border:1px solid var(--line);border-radius:12px;padding:12px 14px;margin-bottom:10px}
.item.deleted{opacity:.6;background:#fafafa}
.meta{font-size:12px;color:var(--muted);display:flex;gap:8px;flex-wrap:wrap;align-items:center;margin-bottom:6px}
.actions{display:flex;gap:8px;flex-wrap:wrap;margin-top:8px;align-items:center}
.inline-form{display:inline}
.note-form{display:inline-flex;gap:5px;align-items:center;flex-wrap:nowrap}
.note-form input[type=text]{width:104px;min-width:104px;margin:0;padding:5px 7px;font-size:12px}
.row-pinned{background:#fffbeb}
.pager{display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:10px;margin-top:14px;padding-top:12px;border-top:1px solid var(--line)}
.pager-info{font-size:12px;color:var(--muted)}
.pager-links{display:flex;gap:6px;flex-wrap:wrap;align-items:center}
.pager-dots{color:var(--muted);font-size:12px;padding:0 2px}
.pager-jump{display:inline-flex;gap:4px;align-items:center;margin-left:4px}
.pager-jump input[type=number]{width:66px;padding:4px 6px;border:1px solid #cfd5de;border-radius:6px;font-size:12px;margin:0}
.login-box{max-width:380px;margin:80px auto;background:var(--card);border:1px solid var(--line);border-radius:16px;padding:24px}
.bar{height:8px;background:var(--brand);border-radius:4px;min-width:4px}
.chart-wrap{position:relative;width:100%;overflow-x:auto}
.chart-svg{display:block;width:100%;min-width:560px;height:260px}
.chart-legend{display:flex;gap:14px;flex-wrap:wrap;align-items:center;font-size:12px;color:var(--muted);margin-bottom:8px}
.legend-item{display:inline-flex;align-items:center;gap:6px}
.legend-dot{width:10px;height:10px;border-radius:50%;display:inline-block}
.chart-tip{position:absolute;pointer-events:none;background:rgba(29,29,31,.94);color:#fff;padding:8px 11px;border-radius:8px;font-size:12px;line-height:1.55;white-space:nowrap;box-shadow:0 6px 18px rgba(0,0,0,.18);display:none;z-index:20}
.delta-up{color:var(--ok);font-weight:600}
.delta-down{color:var(--danger);font-weight:600}
.delta-flat{color:var(--muted)}
@media(max-width:640px){table{font-size:12px}th,td{padding:7px 5px}}
</style>
</head>
<body>
<?php if (!$authed): ?>
<div class="login-box">
    <h2 style="margin-top:0"><?= h($siteName) ?></h2>
    <p style="font-size:13px;color:var(--muted);margin-top:0">请输入管理口令登录后台。</p>
    <?php if ($flash !== ''): ?><div class="flash <?= $flashErr ? 'err' : '' ?>"><?= h($flash) ?></div><?php endif; ?>
    <form method="post">
        <input type="hidden" name="op" value="login">
        <input type="password" name="token" placeholder="管理口令 (ADMIN_TOKEN)" required autofocus>
        <button type="submit" style="width:100%;padding:10px">登录</button>
    </form>
</div>
</body>
</html>
<?php exit; endif; ?>

<?php
$totalUsers = (int)$pdo->query('SELECT COUNT(*) FROM app_users')->fetchColumn();
$benbuUsers = (int)$pdo->query('SELECT COUNT(*) FROM app_users WHERE campus = "benbu"')->fetchColumn();
$longshanUsers = (int)$pdo->query('SELECT COUNT(*) FROM app_users WHERE campus <> "benbu"')->fetchColumn();

$dauToday = (int)$pdo->query('SELECT COUNT(*) FROM daily_active WHERE active_date = CURDATE()')->fetchColumn();
$dauBenbu = (int)$pdo->query('SELECT COUNT(*) FROM daily_active WHERE active_date = CURDATE() AND campus = "benbu"')->fetchColumn();
$dauLongshan = (int)$pdo->query('SELECT COUNT(*) FROM daily_active WHERE active_date = CURDATE() AND campus <> "benbu"')->fetchColumn();

$wau7 = (int)$pdo->query('SELECT COUNT(DISTINCT user_id) FROM daily_active WHERE active_date >= DATE_SUB(CURDATE(), INTERVAL 6 DAY)')->fetchColumn();
$wau7Benbu = (int)$pdo->query(
    'SELECT COUNT(DISTINCT d.user_id) FROM daily_active d
     JOIN app_users u ON u.user_id = d.user_id
     WHERE d.active_date >= DATE_SUB(CURDATE(), INTERVAL 6 DAY) AND u.campus = "benbu"'
)->fetchColumn();
$wau7Longshan = max(0, $wau7 - $wau7Benbu);

$mau30 = (int)$pdo->query('SELECT COUNT(DISTINCT user_id) FROM daily_active WHERE active_date >= DATE_SUB(CURDATE(), INTERVAL 29 DAY)')->fetchColumn();
$mau30Benbu = (int)$pdo->query(
    'SELECT COUNT(DISTINCT d.user_id) FROM daily_active d
     JOIN app_users u ON u.user_id = d.user_id
     WHERE d.active_date >= DATE_SUB(CURDATE(), INTERVAL 29 DAY) AND u.campus = "benbu"'
)->fetchColumn();
$mau30Longshan = max(0, $mau30 - $mau30Benbu);

$openFeedbacks = (int)$pdo->query('SELECT COUNT(*) FROM feedbacks WHERE status = "open"')->fetchColumn();
$totalPosts = (int)$pdo->query('SELECT COUNT(*) FROM guestbook_posts WHERE is_deleted = 0')->fetchColumn();
$bannedUsers = (int)$pdo->query('SELECT COUNT(*) FROM app_users WHERE is_banned = 1')->fetchColumn();
$uxOptInUsers = (int)$pdo->query('SELECT COUNT(*) FROM app_users WHERE ux_opt_in = 1')->fetchColumn();

$active14Users = (int)$pdo->query('SELECT COUNT(*) FROM app_users WHERE last_seen_at >= DATE_SUB(NOW(), INTERVAL 14 DAY)')->fetchColumn();
$active14Benbu = (int)$pdo->query('SELECT COUNT(*) FROM app_users WHERE last_seen_at >= DATE_SUB(NOW(), INTERVAL 14 DAY) AND campus = "benbu"')->fetchColumn();
$active14Longshan = max(0, $active14Users - $active14Benbu);
$idle14Users = (int)$pdo->query('SELECT COUNT(*) FROM app_users WHERE last_seen_at < DATE_SUB(NOW(), INTERVAL 14 DAY) AND last_seen_at >= DATE_SUB(NOW(), INTERVAL 30 DAY)')->fetchColumn();
$churn30Users = (int)$pdo->query('SELECT COUNT(*) FROM app_users WHERE last_seen_at < DATE_SUB(NOW(), INTERVAL 30 DAY)')->fetchColumn();
?>
<header>
    <h1><?= h($siteName) ?></h1>
    <form method="post" class="inline-form">
        <input type="hidden" name="op" value="logout">
        <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
        <button type="submit" class="btn-sm" style="background:rgba(255,255,255,.18)">退出登录</button>
    </form>
</header>

<div class="wrap">
    <?php if ($flash !== ''): ?><div class="flash <?= $flashErr ? 'err' : '' ?>"><?= h($flash) ?></div><?php endif; ?>

    <div class="tabs">
        <a class="tab <?= $tab === 'overview' ? 'active' : '' ?>" href="?tab=overview">概览与人数统计</a>
        <a class="tab <?= $tab === 'messages' ? 'active' : '' ?>" href="?tab=messages">定向消息 / 公告</a>
        <a class="tab <?= $tab === 'feedbacks' ? 'active' : '' ?>" href="?tab=feedbacks">用户反馈 <?= $openFeedbacks > 0 ? "({$openFeedbacks})" : '' ?></a>
        <a class="tab <?= $tab === 'guestbook' ? 'active' : '' ?>" href="?tab=guestbook">公开留言室 (<?= $totalPosts ?>)</a>
        <a class="tab <?= $tab === 'users' ? 'active' : '' ?>" href="?tab=users">用户列表 (<?= $totalUsers ?>)</a>
    </div>

    <?php if ($tab === 'overview'): ?>
        <div class="grid">
            <div class="stat">
                <div class="k">累计使用人数</div>
                <div class="v"><?= $totalUsers ?></div>
                <div class="sub">本部 <?= $benbuUsers ?> · 龙山 <?= $longshanUsers ?></div>
            </div>
            <div class="stat">
                <div class="k">本部用户（累计）</div>
                <div class="v" style="color:var(--ok)"><?= $benbuUsers ?></div>
                <div class="sub">今日活跃 <?= $dauBenbu ?></div>
            </div>
            <div class="stat">
                <div class="k">龙山用户（累计）</div>
                <div class="v"><?= $longshanUsers ?></div>
                <div class="sub">今日活跃 <?= $dauLongshan ?></div>
            </div>
            <div class="stat">
                <div class="k">今日活跃 (DAU)</div>
                <div class="v"><?= $dauToday ?></div>
                <div class="sub">本部 <?= $dauBenbu ?> · 龙山 <?= $dauLongshan ?></div>
            </div>
            <div class="stat">
                <div class="k">近 7 日活跃</div>
                <div class="v"><?= $wau7 ?></div>
                <div class="sub">本部 <?= $wau7Benbu ?> · 龙山 <?= $wau7Longshan ?></div>
            </div>
            <div class="stat">
                <div class="k">近 30 日活跃</div>
                <div class="v"><?= $mau30 ?></div>
                <div class="sub">本部 <?= $mau30Benbu ?> · 龙山 <?= $mau30Longshan ?></div>
            </div>
            <div class="stat">
                <div class="k">当前在用（近 14 天）</div>
                <div class="v" style="color:var(--ok)"><?= $active14Users ?></div>
                <div class="sub">本部 <?= $active14Benbu ?> · 龙山 <?= $active14Longshan ?></div>
            </div>
            <div class="stat <?= $churn30Users > 0 ? 'warn' : '' ?>">
                <div class="k">疑似卸载（&gt;30天未活跃）</div>
                <div class="v"><?= $churn30Users ?></div>
                <div class="sub">14~30天沉默 <?= $idle14Users ?> · <a href="?tab=users&activity=churn30" style="color:var(--brand);text-decoration:none">去查看</a></div>
            </div>
            <div class="stat <?= $openFeedbacks > 0 ? 'warn' : '' ?>"><div class="k">待处理反馈</div><div class="v"><?= $openFeedbacks ?></div></div>
            <div class="stat"><div class="k">改进计划已授权</div><div class="v"><?= $uxOptInUsers ?></div><div class="sub">仅计数 <?= max(0, $totalUsers - $uxOptInUsers) ?></div></div>
            <div class="stat"><div class="k">公开留言 / 封禁</div><div class="v"><?= $totalPosts ?></div><div class="sub">已封禁 <?= $bannedUsers ?></div></div>
        </div>

        <?php
        // Fetch daily active + daily new users over the selected window (+1 prior day for day-over-day delta).
        $rawActive = $pdo->query(
            "SELECT active_date,
                    COUNT(*) AS cnt,
                    SUM(CASE WHEN campus = 'benbu' THEN 1 ELSE 0 END) AS benbu_cnt,
                    SUM(CASE WHEN campus <> 'benbu' THEN 1 ELSE 0 END) AS longshan_cnt
             FROM daily_active
             WHERE active_date >= DATE_SUB(CURDATE(), INTERVAL {$trendDays} DAY)
             GROUP BY active_date
             ORDER BY active_date ASC"
        )->fetchAll();
        $activeByDate = [];
        foreach ($rawActive as $r) {
            $activeByDate[(string)$r['active_date']] = [
                'cnt' => (int)$r['cnt'],
                'benbu' => (int)$r['benbu_cnt'],
                'longshan' => (int)$r['longshan_cnt'],
            ];
        }

        $rawNew = $pdo->query(
            "SELECT DATE(first_seen_at) AS d,
                    COUNT(*) AS new_cnt,
                    SUM(CASE WHEN campus = 'benbu' THEN 1 ELSE 0 END) AS new_benbu,
                    SUM(CASE WHEN campus <> 'benbu' THEN 1 ELSE 0 END) AS new_longshan
             FROM app_users
             WHERE first_seen_at >= DATE_SUB(CURDATE(), INTERVAL {$trendDays} DAY)
             GROUP BY DATE(first_seen_at)"
        )->fetchAll();
        $newByDate = [];
        foreach ($rawNew as $r) {
            $newByDate[(string)$r['d']] = [
                'new_cnt' => (int)$r['new_cnt'],
                'new_benbu' => (int)$r['new_benbu'],
                'new_longshan' => (int)$r['new_longshan'],
            ];
        }

        $todayDate = new DateTimeImmutable(today_str());
        $windowStart = $todayDate->modify('-' . ($trendDays - 1) . ' days');
        $minKnownDateStr = $pdo->query('SELECT MIN(active_date) FROM daily_active')->fetchColumn();
        if ($minKnownDateStr) {
            $minKnown = new DateTimeImmutable((string)$minKnownDateStr);
            if ($minKnown > $windowStart && $minKnown <= $todayDate) {
                $windowStart = $minKnown;
            }
        }
        $prevBeforeStartStr = $windowStart->modify('-1 day')->format('Y-m-d');
        $cumStmt = $pdo->prepare('SELECT COUNT(*) FROM app_users WHERE DATE(first_seen_at) < ?');
        $cumStmt->execute([$windowStart->format('Y-m-d')]);
        $runningCum = (int)$cumStmt->fetchColumn();

        $series = [];
        $prevCnt = isset($activeByDate[$prevBeforeStartStr]) ? $activeByDate[$prevBeforeStartStr]['cnt'] : null;
        $cursor = $windowStart;
        while ($cursor <= $todayDate) {
            $dStr = $cursor->format('Y-m-d');
            $act = $activeByDate[$dStr] ?? ['cnt' => 0, 'benbu' => 0, 'longshan' => 0];
            $nw = $newByDate[$dStr] ?? ['new_cnt' => 0, 'new_benbu' => 0, 'new_longshan' => 0];
            $runningCum += $nw['new_cnt'];
            $delta = $prevCnt !== null ? ($act['cnt'] - $prevCnt) : null;
            $deltaPct = ($prevCnt !== null && $prevCnt > 0) ? round(($delta / $prevCnt) * 100, 1) : null;
            $series[] = [
                'date' => $dStr,
                'label' => substr($dStr, 5),
                'cnt' => $act['cnt'],
                'benbu' => $act['benbu'],
                'longshan' => $act['longshan'],
                'new_cnt' => $nw['new_cnt'],
                'cum_cnt' => $runningCum,
                'delta' => $delta,
                'delta_pct' => $deltaPct,
            ];
            $prevCnt = $act['cnt'];
            $cursor = $cursor->modify('+1 day');
        }
        $hasTrendData = !empty($rawActive) || !empty($rawNew);
        $trendDesc = array_reverse($series);
        $maxCnt = 1;
        foreach ($series as $pt) {
            $maxCnt = max($maxCnt, $pt['cnt']);
        }
        ?>

        <div class="card">
            <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px;margin-bottom:10px">
                <h2 style="margin:0">每日使用用户变化折线图（近 <?= $trendDays ?> 天）</h2>
                <div style="display:flex;gap:6px;flex-wrap:wrap;align-items:center">
                    <button type="button" class="btn btn-sm" id="modeActiveBtn" onclick="renderUsageChart('active')">每日活跃</button>
                    <button type="button" class="btn btn-ghost btn-sm" id="modeGrowthBtn" onclick="renderUsageChart('growth')">新增与累计</button>
                    <span style="color:var(--line)">|</span>
                    <a class="btn btn-sm <?= $trendDays === 7 ? '' : 'btn-ghost' ?>" href="?tab=overview&days=7">7 天</a>
                    <a class="btn btn-sm <?= $trendDays === 14 ? '' : 'btn-ghost' ?>" href="?tab=overview&days=14">14 天</a>
                    <a class="btn btn-sm <?= $trendDays === 30 ? '' : 'btn-ghost' ?>" href="?tab=overview&days=30">30 天</a>
                </div>
            </div>
            <?php if (!$hasTrendData): ?>
                <p style="color:var(--muted);font-size:13px">暂无活跃记录（App 启动上报后会自动绘制折线图）。</p>
            <?php else: ?>
                <div class="chart-legend" id="chartLegend"></div>
                <div class="chart-wrap">
                    <svg id="usageLineSvg" class="chart-svg" viewBox="0 0 900 260" preserveAspectRatio="xMidYMid meet"></svg>
                    <div id="chartTip" class="chart-tip"></div>
                </div>
                <script>
                (function() {
                    const DATA = <?= json_encode($series, JSON_UNESCAPED_UNICODE) ?>;
                    const svg = document.getElementById('usageLineSvg');
                    const tip = document.getElementById('chartTip');
                    const legend = document.getElementById('chartLegend');
                    const btnActive = document.getElementById('modeActiveBtn');
                    const btnGrowth = document.getElementById('modeGrowthBtn');
                    const NS = 'http://www.w3.org/2000/svg';

                    function el(tag, attrs, text) {
                        const n = document.createElementNS(NS, tag);
                        if (attrs) Object.keys(attrs).forEach(k => n.setAttribute(k, attrs[k]));
                        if (text !== undefined) n.textContent = text;
                        return n;
                    }
                    function fmtDelta(d) {
                        if (d.delta === null) return '首日';
                        const sign = d.delta > 0 ? '+' : '';
                        const pct = d.delta_pct !== null ? ` (${sign}${d.delta_pct}%)` : '';
                        return `${sign}${d.delta}${pct}`;
                    }

                    window.renderUsageChart = function(mode) {
                        btnActive.className = mode === 'active' ? 'btn btn-sm' : 'btn btn-ghost btn-sm';
                        btnGrowth.className = mode === 'growth' ? 'btn btn-sm' : 'btn btn-ghost btn-sm';

                        const lines = mode === 'active' ? [
                            { key: 'cnt', label: '总活跃', color: '#174b8e', fill: 'rgba(23,75,142,0.10)', width: 2.8, dash: '' },
                            { key: 'longshan', label: '龙山活跃', color: '#3b82f6', fill: '', width: 2.0, dash: '' },
                            { key: 'benbu', label: '本部活跃', color: '#1b7f4b', fill: '', width: 2.0, dash: '' }
                        ] : [
                            { key: 'cum_cnt', label: '累计总用户', color: '#174b8e', fill: 'rgba(23,75,142,0.10)', width: 2.8, dash: '' },
                            { key: 'new_cnt', label: '当日新增用户', color: '#d97706', fill: '', width: 2.2, dash: '' }
                        ];

                        legend.innerHTML = lines.map(l =>
                            `<span class="legend-item"><span class="legend-dot" style="background:${l.color}"></span>${l.label}</span>`
                        ).join('') + '<span style="margin-left:auto;font-size:11px">悬停数据点查看每日变化详情</span>';

                        while (svg.firstChild) svg.removeChild(svg.firstChild);
                        const W = 900, H = 260, padL = 46, padR = 24, padT = 22, padB = 34;
                        const plotW = W - padL - padR, plotH = H - padT - padB;

                        let maxV = 1;
                        DATA.forEach(d => lines.forEach(l => { if (d[l.key] > maxV) maxV = d[l.key]; }));
                        const step = Math.max(1, Math.ceil(maxV / 4));
                        const yTop = step * 4;
                        const xOf = i => DATA.length <= 1 ? (padL + plotW / 2) : (padL + (plotW * i) / (DATA.length - 1));
                        const yOf = v => padT + plotH - (v / yTop) * plotH;

                        // Horizontal gridlines & Y ticks
                        for (let g = 0; g <= 4; g++) {
                            const val = step * g;
                            const y = yOf(val);
                            svg.appendChild(el('line', { x1: padL, y1: y, x2: W - padR, y2: y, stroke: '#e5e7eb', 'stroke-width': 1 }));
                            svg.appendChild(el('text', { x: padL - 8, y: y + 4, 'text-anchor': 'end', fill: '#6e6e73', 'font-size': 11 }, String(val)));
                        }

                        // Area + Polylines
                        lines.forEach(l => {
                            const pts = DATA.map((d, i) => `${xOf(i).toFixed(1)},${yOf(d[l.key]).toFixed(1)}`);
                            if (l.fill && DATA.length > 1) {
                                const areaD = `M ${xOf(0).toFixed(1)} ${yOf(0).toFixed(1)} L ` + pts.join(' L ') + ` L ${xOf(DATA.length - 1).toFixed(1)} ${yOf(0).toFixed(1)} Z`;
                                svg.appendChild(el('path', { d: areaD, fill: l.fill }));
                            }
                            if (DATA.length > 1) {
                                svg.appendChild(el('polyline', {
                                    points: pts.join(' '), fill: 'none', stroke: l.color,
                                    'stroke-width': l.width, 'stroke-linecap': 'round', 'stroke-linejoin': 'round'
                                }));
                            }
                        });

                        // X ticks & interactive vertical hover hit zones + points
                        const xSkip = DATA.length > 15 ? Math.ceil(DATA.length / 10) : 1;
                        const showNums = DATA.length <= 15;
                        const hoverGuide = el('line', { x1: 0, y1: padT, x2: 0, y2: padT + plotH, stroke: '#cbd5e1', 'stroke-dasharray': '4 3', 'stroke-width': 1, style: 'display:none' });
                        svg.appendChild(hoverGuide);

                        DATA.forEach((d, i) => {
                            const x = xOf(i);
                            if (i % xSkip === 0 || i === DATA.length - 1) {
                                svg.appendChild(el('text', { x, y: H - 10, 'text-anchor': 'middle', fill: '#6e6e73', 'font-size': 11 }, d.label));
                            }
                            lines.forEach((l, li) => {
                                const y = yOf(d[l.key]);
                                svg.appendChild(el('circle', { cx: x, cy: y, r: li === 0 ? 4.2 : 3.2, fill: '#fff', stroke: l.color, 'stroke-width': 2.2 }));
                                if (showNums && li === 0) {
                                    svg.appendChild(el('text', { x, y: y - 9, 'text-anchor': 'middle', fill: l.color, 'font-size': 11, 'font-weight': 600 }, String(d[l.key])));
                                }
                            });

                            const bandW = DATA.length <= 1 ? plotW : Math.max(20, plotW / DATA.length);
                            const hit = el('rect', { x: x - bandW / 2, y: padT, width: bandW, height: plotH, fill: 'transparent', style: 'cursor:pointer' });
                            hit.addEventListener('mouseenter', e => {
                                hoverGuide.setAttribute('x1', x);
                                hoverGuide.setAttribute('x2', x);
                                hoverGuide.style.display = '';
                                tip.innerHTML =
                                    `<strong>${d.date}</strong><br>` +
                                    `总活跃：<strong>${d.cnt}</strong>（较前日 ${fmtDelta(d)}）<br>` +
                                    `龙山：${d.longshan} · 本部：${d.benbu}<br>` +
                                    `当日新增：+${d.new_cnt} · 累计用户：${d.cum_cnt}`;
                                tip.style.display = 'block';
                                const box = svg.parentElement.getBoundingClientRect();
                                const relX = e.clientX - box.left;
                                const relY = e.clientY - box.top;
                                tip.style.left = Math.min(Math.max(8, relX + 12), Math.max(8, box.width - tip.offsetWidth - 8)) + 'px';
                                tip.style.top = Math.max(8, relY - 24) + 'px';
                            });
                            hit.addEventListener('mouseleave', () => {
                                hoverGuide.style.display = 'none';
                                tip.style.display = 'none';
                            });
                            svg.appendChild(hit);
                        });
                    };

                    renderUsageChart('active');
                })();
                </script>
            <?php endif; ?>
        </div>

        <div class="card">
            <h2>近 <?= $trendDays ?> 天每日活跃与变化明细（按校区）</h2>
            <?php if (!$hasTrendData): ?>
                <p style="color:var(--muted);font-size:13px">暂无活跃记录（App 启动上报后会自动统计）。</p>
            <?php else: ?>
                <div style="overflow-x:auto">
                <table>
                    <thead><tr><th>日期</th><th>总活跃</th><th>较前日变化</th><th>当日新增</th><th>本部</th><th>龙山</th><th>累计用户</th><th style="width:32%">分布</th></tr></thead>
                    <tbody>
                    <?php foreach ($trendDesc as $t):
                        $c = (int)$t['cnt'];
                        $pct = (int)round(($c / $maxCnt) * 100);
                        $d = $t['delta'];
                        $dp = $t['delta_pct'];
                    ?>
                        <tr>
                            <td class="mono nowrap"><?= h((string)$t['date']) ?></td>
                            <td class="nowrap"><strong><?= $c ?></strong></td>
                            <td class="nowrap">
                                <?php if ($d === null): ?>
                                    <span class="delta-flat">—</span>
                                <?php elseif ($d > 0): ?>
                                    <span class="delta-up">+<?= $d ?><?= $dp !== null ? ' (+' . $dp . '%)' : '' ?></span>
                                <?php elseif ($d < 0): ?>
                                    <span class="delta-down"><?= $d ?><?= $dp !== null ? ' (' . $dp . '%)' : '' ?></span>
                                <?php else: ?>
                                    <span class="delta-flat">0 (0%)</span>
                                <?php endif; ?>
                            </td>
                            <td class="nowrap"><?= $t['new_cnt'] > 0 ? '<span class="tag green">+' . (int)$t['new_cnt'] . '</span>' : '<span class="delta-flat">0</span>' ?></td>
                            <td class="nowrap"><?= (int)$t['benbu'] ?></td>
                            <td class="nowrap"><?= (int)$t['longshan'] ?></td>
                            <td class="nowrap"><?= (int)$t['cum_cnt'] ?></td>
                            <td><div class="bar" style="width:<?= $c > 0 ? max(3, $pct) : 0 ?>%"></div></td>
                        </tr>
                    <?php endforeach; ?>
                    </tbody>
                </table>
                </div>
            <?php endif; ?>
        </div>

        <div class="card">
            <?php
            // Count each active user once under their latest version in app_users so upgrades do not double-count.
            $vers = $pdo->query(
                'SELECT IF(u.app_version = "", "未知", u.app_version) AS ver, COUNT(*) AS cnt
                 FROM app_users u
                 WHERE EXISTS (
                     SELECT 1 FROM daily_active d
                     WHERE d.user_id = u.user_id AND d.active_date >= DATE_SUB(CURDATE(), INTERVAL 29 DAY)
                 )
                 GROUP BY ver
                 ORDER BY cnt DESC, ver DESC'
            )->fetchAll();
            $verTotal = 0;
            foreach ($vers as $v) {
                $verTotal += (int)$v['cnt'];
            }
            ?>
            <h2>App 当前版本分布（近 30 天活跃 · 共 <?= $verTotal ?> 人）</h2>
            <?php if (!$vers): ?>
                <p style="color:var(--muted);font-size:13px">暂无数据。</p>
            <?php else: ?>
                <table>
                    <thead><tr><th>版本</th><th>用户数</th><th>占比</th><th style="width:45%">分布</th></tr></thead>
                    <tbody>
                    <?php foreach ($vers as $v):
                        $vc = (int)$v['cnt'];
                        $vpct = $verTotal > 0 ? round(($vc / $verTotal) * 100, 1) : 0.0;
                    ?>
                        <tr>
                            <td class="mono nowrap"><?= h((string)$v['ver']) ?></td>
                            <td class="nowrap"><strong><?= $vc ?></strong></td>
                            <td class="nowrap"><?= $vpct ?>%</td>
                            <td><div class="bar" style="width:<?= $vc > 0 ? max(3, (int)round($vpct)) : 0 ?>%"></div></td>
                        </tr>
                    <?php endforeach; ?>
                    </tbody>
                </table>
            <?php endif; ?>
        </div>

    <?php elseif ($tab === 'messages'): ?>
        <div class="card">
            <h2>发送定向消息 / 全员公告</h2>
            <form method="post">
                <input type="hidden" name="op" value="send_message">
                <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                <input type="text" name="target_user_id" value="<?= h($prefillTarget) ?>" placeholder="目标用户 ID（留空则向所有用户发送全员公告）">
                <input type="text" name="title" placeholder="消息标题（可选，默认「开发者消息」或「全员通知」）" maxlength="80">
                <textarea name="content" placeholder="输入消息正文…" required maxlength="2000"></textarea>
                <button type="submit">立即发送</button>
            </form>
        </div>

        <div class="card">
            <?php
            $msgTotal = (int)$pdo->query('SELECT COUNT(*) FROM direct_messages')->fetchColumn();
            $msgTotalPages = max(1, (int)ceil($msgTotal / $perPage));
            $msgPage = min($page, $msgTotalPages);
            $msgOffset = ($msgPage - 1) * $perPage;
            $msgs = $pdo->query(
                "SELECT m.*, u.admin_note AS target_note,
                        (SELECT COUNT(*) FROM message_reads r WHERE r.message_id = m.id) AS broadcast_reads
                 FROM direct_messages m
                 LEFT JOIN app_users u ON u.user_id = m.target_user_id
                 ORDER BY m.id DESC
                 LIMIT {$perPage} OFFSET {$msgOffset}"
            )->fetchAll();
            ?>
            <h2>已发送消息（共 <?= $msgTotal ?> 条）</h2>
            <?php if (!$msgs): ?>
                <p style="color:var(--muted);font-size:13px">暂无已发送消息。</p>
            <?php else: foreach ($msgs as $m): $isBc = $m['target_user_id'] === null; ?>
                <div class="item">
                    <div class="meta">
                        <span class="tag <?= $isBc ? '' : 'green' ?>"><?= $isBc ? '全员公告' : '定向消息' ?></span>
                        <strong><?= h((string)$m['title']) ?></strong>
                        <?php if (!$isBc): ?>
                            <span class="mono">→ <?= h((string)$m['target_user_id']) ?></span>
                            <?php if (!empty($m['target_note'])): ?><span class="tag amber"><?= h((string)$m['target_note']) ?></span><?php endif; ?>
                            <span class="tag <?= !empty($m['is_read']) ? 'gray' : 'red' ?>"><?= !empty($m['is_read']) ? '已读' : '未读' ?></span>
                        <?php else: ?>
                            <span class="tag gray"><?= (int)$m['broadcast_reads'] ?> 人已读</span>
                        <?php endif; ?>
                        <span><?= h((string)$m['created_at']) ?></span>
                    </div>
                    <div style="white-space:pre-wrap;font-size:14px"><?= h((string)$m['content']) ?></div>
                    <div class="actions">
                        <form method="post" class="inline-form" onsubmit="return confirm('确认删除这条消息？')">
                            <input type="hidden" name="op" value="delete_message">
                            <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                            <input type="hidden" name="id" value="<?= (int)$m['id'] ?>">
                            <button type="submit" class="btn-danger btn-sm">删除</button>
                        </form>
                    </div>
                </div>
            <?php endforeach; endif; ?>
            <?php render_pager($msgPage, $msgTotalPages, $msgTotal, ['tab' => 'messages', 'per_page' => $perPage]); ?>
        </div>

    <?php elseif ($tab === 'feedbacks'): ?>
        <div class="card">
            <?php
            if (in_array($fbFilter, ['open', 'replied', 'closed'], true)) {
                $cntStmt = $pdo->prepare('SELECT COUNT(*) FROM feedbacks WHERE status = ?');
                $cntStmt->execute([$fbFilter]);
                $fbTotal = (int)$cntStmt->fetchColumn();
            } else {
                $fbTotal = (int)$pdo->query('SELECT COUNT(*) FROM feedbacks')->fetchColumn();
            }
            $fbTotalPages = max(1, (int)ceil($fbTotal / $perPage));
            $fbPage = min($page, $fbTotalPages);
            $fbOffset = ($fbPage - 1) * $perPage;

            if (in_array($fbFilter, ['open', 'replied', 'closed'], true)) {
                $stmt = $pdo->prepare(
                    "SELECT f.*, u.admin_note AS user_note
                     FROM feedbacks f
                     LEFT JOIN app_users u ON u.user_id = f.user_id
                     WHERE f.status = ?
                     ORDER BY f.id DESC
                     LIMIT {$perPage} OFFSET {$fbOffset}"
                );
                $stmt->execute([$fbFilter]);
                $fbs = $stmt->fetchAll();
            } else {
                $fbs = $pdo->query(
                    "SELECT f.*, u.admin_note AS user_note
                     FROM feedbacks f
                     LEFT JOIN app_users u ON u.user_id = f.user_id
                     ORDER BY f.id DESC
                     LIMIT {$perPage} OFFSET {$fbOffset}"
                )->fetchAll();
            }
            $catMap = ['bug' => '问题反馈', 'suggestion' => '功能建议', 'other' => '其他'];
            ?>
            <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px;margin-bottom:12px">
                <h2 style="margin:0">用户反馈列表（共 <?= $fbTotal ?> 条）</h2>
                <div style="display:flex;gap:6px">
                    <a class="btn btn-sm <?= $fbFilter === 'all' ? '' : 'btn-ghost' ?>" href="?tab=feedbacks&fb_status=all">全部</a>
                    <a class="btn btn-sm <?= $fbFilter === 'open' ? '' : 'btn-ghost' ?>" href="?tab=feedbacks&fb_status=open">待处理</a>
                    <a class="btn btn-sm <?= $fbFilter === 'replied' ? '' : 'btn-ghost' ?>" href="?tab=feedbacks&fb_status=replied">已回复</a>
                </div>
            </div>
            <?php if (!$fbs): ?>
                <p style="color:var(--muted);font-size:13px">暂无反馈。</p>
            <?php else: foreach ($fbs as $f): ?>
                <div class="item">
                    <div class="meta">
                        <span class="tag">#<?= (int)$f['id'] ?></span>
                        <span class="tag <?= ((string)($f['campus'] ?? '')) === 'benbu' ? 'green' : '' ?>">
                            <?= ((string)($f['campus'] ?? '')) === 'benbu' ? '本部校区' : '龙山校区' ?>
                        </span>
                        <span class="tag"><?= h($catMap[$f['category']] ?? (string)$f['category']) ?></span>
                        <span class="tag <?= $f['status'] === 'open' ? 'red' : ($f['status'] === 'replied' ? 'green' : 'gray') ?>">
                            <?= $f['status'] === 'open' ? '待处理' : ($f['status'] === 'replied' ? '已回复' : '已关闭') ?>
                        </span>
                        <span class="mono"><?= h((string)$f['user_id']) ?></span>
                        <?php if (!empty($f['user_note'])): ?><span class="tag amber"><?= h((string)$f['user_note']) ?></span><?php endif; ?>
                        <?php if ($f['app_version'] !== ''): ?><span>v<?= h((string)$f['app_version']) ?></span><?php endif; ?>
                        <?php if ($f['device_info'] !== ''): ?><span><?= h((string)$f['device_info']) ?></span><?php endif; ?>
                        <span><?= h((string)$f['created_at']) ?></span>
                    </div>
                    <div style="white-space:pre-wrap;font-size:14px;margin:6px 0"><?= h((string)$f['content']) ?></div>
                    <?php if ($f['contact'] !== ''): ?>
                        <div style="font-size:12px;color:var(--muted)">联系方式：<?= h((string)$f['contact']) ?></div>
                    <?php endif; ?>
                    <?php if (!empty($f['admin_reply'])): ?>
                        <div style="margin-top:8px;padding:8px 10px;border-radius:8px;background:var(--brand-soft);font-size:13px">
                            <strong>我的回复（<?= h((string)$f['replied_at']) ?>）：</strong>
                            <div style="white-space:pre-wrap;margin-top:4px"><?= h((string)$f['admin_reply']) ?></div>
                        </div>
                    <?php endif; ?>
                    <form method="post" style="margin-top:10px">
                        <input type="hidden" name="op" value="reply_feedback">
                        <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                        <input type="hidden" name="id" value="<?= (int)$f['id'] ?>">
                        <textarea name="reply" placeholder="输入回复内容…" style="min-height:60px" required><?= h((string)($f['admin_reply'] ?? '')) ?></textarea>
                        <div class="actions">
                            <label style="font-size:13px"><input type="checkbox" name="also_dm" value="1" checked> 同时发送定向消息到该用户 App</label>
                            <button type="submit" class="btn-sm">保存回复</button>
                            <a class="btn btn-ghost btn-sm" href="?tab=messages&target=<?= urlencode((string)$f['user_id']) ?>">单独发定向消息</a>
                        </div>
                    </form>
                    <?php if ($f['status'] !== 'closed'): ?>
                        <form method="post" style="margin-top:6px" class="inline-form">
                            <input type="hidden" name="op" value="close_feedback">
                            <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                            <input type="hidden" name="id" value="<?= (int)$f['id'] ?>">
                            <button type="submit" class="btn-ghost btn-sm">标记关闭</button>
                        </form>
                    <?php endif; ?>
                </div>
            <?php endforeach; endif; ?>
            <?php render_pager($fbPage, $fbTotalPages, $fbTotal, ['tab' => 'feedbacks', 'fb_status' => $fbFilter, 'per_page' => $perPage]); ?>
        </div>

    <?php elseif ($tab === 'guestbook'): ?>
        <div class="card">
            <h2>发布官方留言</h2>
            <form method="post">
                <input type="hidden" name="op" value="admin_post_guestbook">
                <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                <input type="text" name="nickname" value="开发者" placeholder="显示昵称" maxlength="20">
                <textarea name="content" placeholder="发布欢迎语、使用说明或官方留言…" required maxlength="500"></textarea>
                <div class="actions">
                    <label style="font-size:13px"><input type="checkbox" name="is_pinned" value="1"> 置顶显示</label>
                    <button type="submit">发布</button>
                </div>
            </form>
        </div>

        <div class="card">
            <h2>屏蔽词与网址拦截</h2>
            <p style="font-size:13px;color:var(--muted);margin-top:0">
                系统已内置常见不雅词库及网站链接/域名/IP 拦截规则（支持拦截空格、星号、全角符号绕过）。可在此随时追加自定义屏蔽词：
            </p>
            <form method="post" style="display:flex;gap:8px;flex-wrap:wrap;align-items:center;margin-bottom:10px">
                <input type="hidden" name="op" value="add_blocked_words">
                <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                <input type="text" name="words" placeholder="输入自定义屏蔽词（多个词用逗号分隔）" style="flex:1;min-width:220px;margin-bottom:0" required>
                <button type="submit">添加屏蔽词</button>
            </form>
            <?php $customWords = $pdo->query('SELECT id, word FROM blocked_words ORDER BY id DESC')->fetchAll(); ?>
            <?php if (!$customWords): ?>
                <div style="font-size:12px;color:var(--muted)">暂无额外自定义屏蔽词（内置词库与网址拦截已生效）。</div>
            <?php else: ?>
                <div style="display:flex;gap:6px;flex-wrap:wrap">
                <?php foreach ($customWords as $cw): ?>
                    <form method="post" class="inline-form">
                        <input type="hidden" name="op" value="delete_blocked_word">
                        <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                        <input type="hidden" name="id" value="<?= (int)$cw['id'] ?>">
                        <button type="submit" class="btn-ghost btn-sm" title="点击删除"><?= h((string)$cw['word']) ?> ×</button>
                    </form>
                <?php endforeach; ?>
                </div>
            <?php endif; ?>
        </div>

        <div class="card">
            <?php
            $where = $showDeleted ? '1=1' : 'g.is_deleted = 0';
            $gbTotal = (int)$pdo->query("SELECT COUNT(*) FROM guestbook_posts g WHERE {$where}")->fetchColumn();
            $gbTotalPages = max(1, (int)ceil($gbTotal / $perPage));
            $gbPage = min($page, $gbTotalPages);
            $gbOffset = ($gbPage - 1) * $perPage;
            $posts = $pdo->query(
                "SELECT g.*, COALESCE(u.is_banned, 0) AS user_banned, COALESCE(u.admin_note, '') AS user_note
                 FROM guestbook_posts g
                 LEFT JOIN app_users u ON u.user_id = g.user_id
                 WHERE {$where}
                 ORDER BY g.is_pinned DESC, g.id DESC
                 LIMIT {$perPage} OFFSET {$gbOffset}"
            )->fetchAll();
            ?>
            <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px;margin-bottom:12px">
                <h2 style="margin:0">留言管理（共 <?= $gbTotal ?> 条）</h2>
                <a class="btn btn-ghost btn-sm" href="?tab=guestbook&show_deleted=<?= $showDeleted ? '0' : '1' ?>">
                    <?= $showDeleted ? '隐藏已删除' : '显示已删除' ?>
                </a>
            </div>
            <?php if (!$posts): ?>
                <p style="color:var(--muted);font-size:13px">暂无留言。</p>
            <?php else: foreach ($posts as $p): ?>
                <div class="item <?= !empty($p['is_deleted']) ? 'deleted' : '' ?>">
                    <div class="meta">
                        <strong><?= h((string)$p['nickname']) ?></strong>
                        <?php if (!empty($p['is_admin'])): ?><span class="tag green">官方</span><?php endif; ?>
                        <?php if (!empty($p['is_pinned'])): ?><span class="tag">置顶</span><?php endif; ?>
                        <?php if (!empty($p['is_deleted'])): ?><span class="tag red">已删除</span><?php endif; ?>
                        <?php if (!empty($p['user_banned'])): ?><span class="tag red">用户已封禁</span><?php endif; ?>
                        <span class="mono"><?= h((string)$p['user_id']) ?></span>
                        <?php if (!empty($p['user_note'])): ?><span class="tag amber"><?= h((string)$p['user_note']) ?></span><?php endif; ?>
                        <?php if ($p['client_ip'] !== ''): ?><span class="mono"><?= h((string)$p['client_ip']) ?></span><?php endif; ?>
                        <span><?= h((string)$p['created_at']) ?></span>
                    </div>
                    <div style="white-space:pre-wrap;font-size:14px"><?= h((string)$p['content']) ?></div>
                    <div class="actions">
                        <form method="post" class="inline-form">
                            <input type="hidden" name="op" value="toggle_pin">
                            <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                            <input type="hidden" name="id" value="<?= (int)$p['id'] ?>">
                            <button type="submit" class="btn-ghost btn-sm"><?= !empty($p['is_pinned']) ? '取消置顶' : '置顶' ?></button>
                        </form>
                        <form method="post" class="inline-form">
                            <input type="hidden" name="op" value="toggle_delete_post">
                            <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                            <input type="hidden" name="id" value="<?= (int)$p['id'] ?>">
                            <button type="submit" class="<?= !empty($p['is_deleted']) ? 'btn-ghost' : 'btn-danger' ?> btn-sm">
                                <?= !empty($p['is_deleted']) ? '恢复' : '删帖' ?>
                            </button>
                        </form>
                        <?php if (empty($p['is_admin'])): ?>
                            <a class="btn btn-ghost btn-sm" href="?tab=messages&target=<?= urlencode((string)$p['user_id']) ?>">发定向消息</a>
                            <form method="post" class="inline-form">
                                <input type="hidden" name="op" value="toggle_ban">
                                <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                                <input type="hidden" name="user_id" value="<?= h((string)$p['user_id']) ?>">
                                <input type="hidden" name="ban_reason" value="留言区违规发言">
                                <button type="submit" class="<?= !empty($p['user_banned']) ? 'btn-ghost' : 'btn-danger' ?> btn-sm">
                                    <?= !empty($p['user_banned']) ? '解封用户' : '封禁用户' ?>
                                </button>
                            </form>
                        <?php endif; ?>
                    </div>
                </div>
            <?php endforeach; endif; ?>
            <?php render_pager($gbPage, $gbTotalPages, $gbTotal, ['tab' => 'guestbook', 'show_deleted' => $showDeleted ? 1 : 0, 'per_page' => $perPage]); ?>
        </div>

    <?php elseif ($tab === 'users'): ?>
        <div class="card">
            <?php
            $conds = [];
            $binds = [];
            if ($campusFilter === 'benbu') {
                $conds[] = 'campus = "benbu"';
            } elseif ($campusFilter === 'longshan') {
                $conds[] = 'campus <> "benbu"';
            }
            if ($activityFilter === 'active14') {
                $conds[] = 'last_seen_at >= DATE_SUB(NOW(), INTERVAL 14 DAY)';
            } elseif ($activityFilter === 'idle14') {
                $conds[] = 'last_seen_at < DATE_SUB(NOW(), INTERVAL 14 DAY) AND last_seen_at >= DATE_SUB(NOW(), INTERVAL 30 DAY)';
            } elseif ($activityFilter === 'churn30') {
                $conds[] = 'last_seen_at < DATE_SUB(NOW(), INTERVAL 30 DAY)';
            }
            if ($userQuery !== '') {
                $conds[] = '(user_id LIKE ? OR nickname LIKE ? OR admin_note LIKE ?)';
                $like = '%' . $userQuery . '%';
                $binds[] = $like;
                $binds[] = $like;
                $binds[] = $like;
            }
            $uWhere = $conds ? ('WHERE ' . implode(' AND ', $conds)) : '';
            $uCntStmt = $pdo->prepare("SELECT COUNT(*) FROM app_users {$uWhere}");
            $uCntStmt->execute($binds);
            $uTotal = (int)$uCntStmt->fetchColumn();
            $uTotalPages = max(1, (int)ceil($uTotal / $perPage));
            $uPage = min($page, $uTotalPages);
            $uOffset = ($uPage - 1) * $perPage;

            $uStmt = $pdo->prepare(
                "SELECT *, TIMESTAMPDIFF(DAY, last_seen_at, NOW()) AS inactive_days
                 FROM app_users {$uWhere}
                 ORDER BY is_pinned DESC, last_seen_at DESC
                 LIMIT {$perPage} OFFSET {$uOffset}"
            );
            $uStmt->execute($binds);
            $users = $uStmt->fetchAll();
            $purgeable30 = (int)$pdo->query('SELECT COUNT(*) FROM app_users WHERE last_seen_at < DATE_SUB(NOW(), INTERVAL 30 DAY) AND is_pinned = 0')->fetchColumn();
            ?>
            <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px;margin-bottom:10px">
                <h2 style="margin:0">用户列表（共 <?= $uTotal ?> 位）</h2>
                <div style="display:flex;gap:6px;flex-wrap:wrap;align-items:center">
                    <form method="get" style="display:inline-flex;gap:6px;align-items:center">
                        <input type="hidden" name="tab" value="users">
                        <input type="hidden" name="campus" value="<?= h($campusFilter) ?>">
                        <input type="hidden" name="activity" value="<?= h($activityFilter) ?>">
                        <input type="hidden" name="per_page" value="<?= $perPage ?>">
                        <input type="text" name="q" value="<?= h($userQuery) ?>" placeholder="搜 ID / 昵称 / 备注" style="width:170px;margin:0;padding:5px 9px;font-size:12px">
                        <button type="submit" class="btn-ghost btn-sm">搜索</button>
                    </form>
                    <a class="btn btn-sm <?= $campusFilter === 'all' ? '' : 'btn-ghost' ?>" href="?tab=users&campus=all&activity=<?= h($activityFilter) ?>&per_page=<?= $perPage ?>">全部 (<?= $totalUsers ?>)</a>
                    <a class="btn btn-sm <?= $campusFilter === 'benbu' ? '' : 'btn-ghost' ?>" href="?tab=users&campus=benbu&activity=<?= h($activityFilter) ?>&per_page=<?= $perPage ?>">本部 (<?= $benbuUsers ?>)</a>
                    <a class="btn btn-sm <?= $campusFilter === 'longshan' ? '' : 'btn-ghost' ?>" href="?tab=users&campus=longshan&activity=<?= h($activityFilter) ?>&per_page=<?= $perPage ?>">龙山 (<?= $longshanUsers ?>)</a>
                </div>
            </div>
            <div style="display:flex;gap:6px;flex-wrap:wrap;align-items:center;margin-bottom:12px">
                <span style="font-size:12px;color:var(--muted)">活跃筛选：</span>
                <a class="btn btn-sm <?= $activityFilter === 'all' ? '' : 'btn-ghost' ?>" href="?tab=users&campus=<?= h($campusFilter) ?>&activity=all&per_page=<?= $perPage ?>">全部状态</a>
                <a class="btn btn-sm <?= $activityFilter === 'active14' ? '' : 'btn-ghost' ?>" href="?tab=users&campus=<?= h($campusFilter) ?>&activity=active14&per_page=<?= $perPage ?>">近 14 天在用 (<?= $active14Users ?>)</a>
                <a class="btn btn-sm <?= $activityFilter === 'idle14' ? '' : 'btn-ghost' ?>" href="?tab=users&campus=<?= h($campusFilter) ?>&activity=idle14&per_page=<?= $perPage ?>">14~30 天沉默 (<?= $idle14Users ?>)</a>
                <a class="btn btn-sm <?= $activityFilter === 'churn30' ? '' : 'btn-ghost' ?>" href="?tab=users&campus=<?= h($campusFilter) ?>&activity=churn30&per_page=<?= $perPage ?>">&gt;30 天疑似卸载 (<?= $churn30Users ?>)</a>
            </div>
            <?php if (!$users): ?>
                <p style="color:var(--muted);font-size:13px">暂无用户记录。</p>
            <?php else: ?>
                <div style="overflow-x:auto">
                <table>
                    <thead><tr><th>用户 / 昵称</th><th>备注</th><th>校区 / 状态</th><th>版本 / 机型 / 设置</th><th>首次 / 最近活跃</th><th>操作</th></tr></thead>
                    <tbody>
                    <?php foreach ($users as $u):
                        $isBenbu = ((string)($u['campus'] ?? '')) === 'benbu';
                        $opted = !empty($u['ux_opt_in']);
                        $pinned = !empty($u['is_pinned']);
                        $note = (string)($u['admin_note'] ?? '');
                        $nick = trim((string)($u['nickname'] ?? ''));
                    ?>
                        <tr class="<?= $pinned ? 'row-pinned' : '' ?>">
                            <td class="nowrap">
                                <div class="mono nowrap"><?= h((string)$u['user_id']) ?></div>
                                <div class="tags-row" style="margin-top:4px">
                                    <?php if ($nick !== ''): ?><span style="font-size:12px;color:var(--ink);font-weight:500"><?= h($nick) ?></span><?php endif; ?>
                                    <?php if ($pinned): ?><span class="tag amber">置顶</span><?php endif; ?>
                                </div>
                            </td>
                            <td class="nowrap">
                                <form method="post" class="note-form">
                                    <input type="hidden" name="op" value="save_user_note">
                                    <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                                    <input type="hidden" name="user_id" value="<?= h((string)$u['user_id']) ?>">
                                    <input type="text" name="admin_note" value="<?= h($note) ?>" placeholder="备注…" maxlength="120" title="填写备注保存后自动置顶">
                                    <button type="submit" class="btn-ghost btn-sm">保存</button>
                                </form>
                            </td>
                            <td class="nowrap">
                                <div class="tags-row">
                                    <span class="tag <?= $isBenbu ? 'green' : '' ?>"><?= $isBenbu ? '本部' : '龙山' ?></span>
                                    <span class="tag <?= $opted ? 'green' : 'gray' ?>"><?= $opted ? '已授权' : '仅计数' ?></span>
                                    <?= !empty($u['is_banned']) ? '<span class="tag red">已封禁</span>' : '<span class="tag green">正常</span>' ?>
                                    <?php $inact = (int)($u['inactive_days'] ?? 0); if ($inact >= 30): ?>
                                        <span class="tag red">疑似卸载(<?= $inact ?>天)</span>
                                    <?php elseif ($inact >= 14): ?>
                                        <span class="tag amber">沉默<?= $inact ?>天</span>
                                    <?php endif; ?>
                                </div>
                            </td>
                            <td style="min-width:220px">
                                <div>
                                    <strong><?= h((string)($u['app_version'] ?: '—')) ?></strong>
                                    <?php if ($opted && !empty($u['device_model'])): ?> · <span style="color:var(--muted)"><?= h((string)$u['device_model']) ?></span><?php endif; ?>
                                </div>
                                <?php if ($opted): ?>
                                    <?php if (!empty($u['ux_settings'])): ?><div style="color:var(--muted);font-size:11px;margin-top:2px"><?= h((string)$u['ux_settings']) ?></div><?php endif; ?>
                                <?php else: ?>
                                    <div style="color:var(--muted);font-size:11px;margin-top:2px">机型与设置未授权收集</div>
                                <?php endif; ?>
                            </td>
                            <td class="mono nowrap" style="font-size:11px;color:var(--muted)">
                                <div>首：<?= h((string)$u['first_seen_at']) ?></div>
                                <div>近：<?= h((string)$u['last_seen_at']) ?></div>
                            </td>
                            <td class="nowrap">
                                <div class="tags-row" style="flex-wrap:nowrap">
                                    <a class="btn btn-ghost btn-sm" href="?tab=messages&target=<?= urlencode((string)$u['user_id']) ?>">发消息</a>
                                    <form method="post" class="inline-form">
                                        <input type="hidden" name="op" value="toggle_pin_user">
                                        <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                                        <input type="hidden" name="user_id" value="<?= h((string)$u['user_id']) ?>">
                                        <button type="submit" class="btn-ghost btn-sm"><?= $pinned ? '取消置顶' : '置顶' ?></button>
                                    </form>
                                    <form method="post" class="inline-form">
                                        <input type="hidden" name="op" value="toggle_ban">
                                        <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                                        <input type="hidden" name="user_id" value="<?= h((string)$u['user_id']) ?>">
                                        <button type="submit" class="<?= !empty($u['is_banned']) ? 'btn-ghost' : 'btn-danger' ?> btn-sm">
                                            <?= !empty($u['is_banned']) ? '解封' : '封禁' ?>
                                        </button>
                                    </form>
                                </div>
                            </td>
                        </tr>
                    <?php endforeach; ?>
                    </tbody>
                </table>
                </div>
            <?php endif; ?>
            <?php
            $uParams = ['tab' => 'users', 'campus' => $campusFilter, 'activity' => $activityFilter, 'per_page' => $perPage];
            if ($userQuery !== '') {
                $uParams['q'] = $userQuery;
            }
            render_pager($uPage, $uTotalPages, $uTotal, $uParams);
            ?>
        </div>

        <div class="card">
            <h2>清理长期未活跃（疑似已卸载）用户</h2>
            <p style="font-size:13px;color:var(--muted);margin-top:0">
                Android 系统无法在卸载瞬间回调服务器；可按长期未活跃天数手动清理疑似卸载用户（仅从用户列表中移除以还原真实在用人数，保留历史每日活跃折线图；若该用户后续重新打开 App 会自动恢复记录）。当前超过 30 天未活跃且未置顶：<strong><?= $purgeable30 ?></strong> 位。
            </p>
            <form method="post" style="display:flex;gap:10px;flex-wrap:wrap;align-items:center" onsubmit="return confirm('确认清理所选天数以上未活跃的用户记录？')">
                <input type="hidden" name="op" value="purge_inactive_users">
                <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
                <label style="font-size:13px">超过
                    <select name="inactive_days" style="padding:5px 8px;border:1px solid #cfd5de;border-radius:6px;font:inherit;font-size:13px;margin:0 4px">
                        <option value="14">14 天</option>
                        <option value="30" selected>30 天</option>
                        <option value="60">60 天</option>
                        <option value="90">90 天</option>
                    </select>未活跃
                </label>
                <label style="font-size:13px"><input type="checkbox" name="keep_pinned" value="1" checked> 保留已置顶/有备注用户</label>
                <button type="submit" class="btn-danger btn-sm">一键清理疑似卸载用户</button>
            </form>
        </div>
    <?php endif; ?>
</div>
</body>
</html>
