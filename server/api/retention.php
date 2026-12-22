<?php
declare(strict_types=1);

// The only direct entry point is PHP CLI. HTTP clients cannot choose a cutoff or run a purge.
$standalone = !defined('STDU_API_BOOT');
if ($standalone) {
    if (PHP_SAPI !== 'cli') {
        http_response_code(403);
        exit;
    }
    define('STDU_API_BOOT', true);
    require_once __DIR__ . '/common.php';
}

const INACTIVE_USER = "user_id <> 'admin_official' AND last_seen_at < NOW() - INTERVAL 365 DAY
    AND is_pinned=0 AND is_banned=0 AND admin_note='' AND ban_reason=''
    AND NOT EXISTS (SELECT 1 FROM guestbook_posts g WHERE g.user_id=app_users.user_id)
    AND NOT EXISTS (SELECT 1 FROM feedbacks f WHERE f.user_id=app_users.user_id)
    AND NOT EXISTS (SELECT 1 FROM direct_messages m WHERE m.target_user_id=app_users.user_id)
    AND NOT EXISTS (SELECT 1 FROM message_reads r WHERE r.user_id=app_users.user_id)
    AND NOT EXISTS (SELECT 1 FROM daily_active a WHERE a.user_id=app_users.user_id)";
const EXPIRED_MESSAGE = "target_user_id IS NOT NULL AND target_user_id <> '' AND created_at <= NOW() - INTERVAL 180 DAY";
const EXPIRED_FEEDBACK = "status='closed' AND closed_at <= NOW() - INTERVAL 180 DAY";
const EXPIRED_CONTACT = "status='closed' AND closed_at <= NOW() - INTERVAL 30 DAY AND contact <> ''";
const EXPIRED_DAY = "active_date <= CURDATE() - INTERVAL 90 DAY";

function purge_inactive_users(PDO $pdo): int
{
    return $pdo->exec("DELETE FROM app_users WHERE " . INACTIVE_USER . " LIMIT 500");
}

function retention_preview(PDO $pdo): array
{
    $rules = [
        'contacts' => 'feedbacks WHERE ' . EXPIRED_CONTACT,
        'feedbacks' => 'feedbacks WHERE ' . EXPIRED_FEEDBACK,
        'messages' => 'direct_messages WHERE ' . EXPIRED_MESSAGE,
        'reads' => 'message_reads WHERE message_id IN (SELECT id FROM direct_messages WHERE ' . EXPIRED_MESSAGE . ')',
        'daily' => 'daily_active WHERE ' . EXPIRED_DAY,
        'inactive_now' => 'app_users WHERE ' . INACTIVE_USER,
    ];
    $counts = [];
    foreach ($rules as $name => $from) {
        $counts[$name] = (int)$pdo->query("SELECT COUNT(*) FROM " . $from)->fetchColumn();
    }
    return $counts;
}

// One transaction per batch, including receipts. Broadcast announcements are not direct messages.
function retention_batch(PDO $pdo): array
{
    $pdo->beginTransaction();
    try {
        $counts = [];
        $counts['contacts'] = $pdo->exec("UPDATE feedbacks SET contact='' WHERE " . EXPIRED_CONTACT . " LIMIT 500");
        $counts['feedbacks'] = $pdo->exec("DELETE FROM feedbacks WHERE " . EXPIRED_FEEDBACK . " LIMIT 500");
        $ids = $pdo->query("SELECT id FROM direct_messages WHERE " . EXPIRED_MESSAGE . " LIMIT 500 FOR UPDATE")
                   ->fetchAll(PDO::FETCH_COLUMN);
        $counts['reads'] = $counts['messages'] = 0;
        if ($ids) {
            $marks = implode(',', array_fill(0, count($ids), '?'));
            foreach (['reads' => 'message_reads WHERE message_id', 'messages' => 'direct_messages WHERE id'] as $key => $target) {
                $delete = $pdo->prepare("DELETE FROM $target IN ($marks)");
                $delete->execute($ids);
                $counts[$key] = $delete->rowCount();
            }
        }
        $counts['daily'] = $pdo->exec("DELETE FROM daily_active WHERE " . EXPIRED_DAY . " LIMIT 500");
        $counts['inactive'] = purge_inactive_users($pdo);
        $pdo->commit();
        return $counts;
    } catch (Throwable $e) {
        if ($pdo->inTransaction()) {
            $pdo->rollBack();
        }
        throw $e;
    }
}

function run_retention(PDO $pdo, bool $automatic): array
{
    $due = "id=1 AND (last_success IS NULL OR last_success < CURDATE())
                  AND (retry_after IS NULL OR retry_after <= NOW())";
    if ($automatic && !$pdo->query("SELECT id FROM retention_state WHERE $due")->fetchColumn()) {
        return ['skipped' => true];
    }
    $lock = 'stdu.retention.' . sha1((string)$pdo->query('SELECT DATABASE()')->fetchColumn());
    $query = $pdo->prepare('SELECT GET_LOCK(?, 0)');
    $query->execute([$lock]);
    if (!(int)$query->fetchColumn()) {
        return ['busy' => true];
    }
    try {
        if ($automatic && !$pdo->exec("UPDATE retention_state SET retry_after=NOW()+INTERVAL 1 MINUTE WHERE $due")) {
            return ['skipped' => true];
        }
        $totals = [];
        $remaining = $automatic ? 1 : 100;
        do {
            $batch = retention_batch($pdo);
            foreach ($batch as $key => $n) {
                $totals[$key] = ($totals[$key] ?? 0) + $n;
            }
            $more = max($batch) >= 500;
        } while ($more && --$remaining > 0);
        if (!$more) {
            $pdo->exec('UPDATE retention_state SET last_success=CURDATE(), retry_after=NULL WHERE id=1');
        }
        return ['more' => $more, 'removed' => $totals];
    } finally {
        $pdo->prepare('SELECT RELEASE_LOCK(?)')->execute([$lock]);
    }
}

function retention_after_ping(): void
{
    try {
        if (function_exists('fastcgi_finish_request')) {
            fastcgi_finish_request();
        }
        run_retention(db(), true);
    } catch (Throwable $e) {
        error_log('[stdu] retention failed, check schema and CLI preview');
    }
}

if ($standalone) {
    if ($argc > 2 || !in_array($argv[1] ?? '--dry-run', ['--dry-run', '--apply'], true)) {
        fwrite(STDERR, "Usage: php retention.php [--dry-run|--apply]\n");
        exit(2);
    }
    $result = ($argv[1] ?? '') === '--apply' ? run_retention(db(), false) : retention_preview(db());
    echo json_encode($result, JSON_THROW_ON_ERROR) . PHP_EOL;
    exit(!empty($result['more']) || !empty($result['busy']) ? 1 : 0);
}
