<?php
declare(strict_types=1);

define('STDU_API_BOOT', true);
require_once __DIR__ . '/common.php';
require_once __DIR__ . '/retention.php';

$action = trim((string)($_GET['action'] ?? ''));
$method = strtoupper((string)($_SERVER['REQUEST_METHOD'] ?? 'GET'));

if ($action === '') {
    json_ok(['service' => 'stdu-community-api', 'status' => 'ready']);
}

try {
    $pdo = db();

    switch ($action) {
        case 'ping':
            if ($method !== 'POST') {
                json_err('仅支持 POST', 405, 'method_not_allowed');
            }
            $body = read_json_body();
            $uid = trim((string)($body['user_id'] ?? ''));
            if (!valid_user_id($uid)) {
                json_err('无效的用户标识');
            }
            $uxOptIn = array_key_exists('ux_opt_in', $body) ? (bool)$body['ux_opt_in'] : null;
            $ver = (string)($body['app_version'] ?? '');
            $dev = $uxOptIn === false ? '' : (string)($body['device_model'] ?? '');
            $uxSettings = $uxOptIn === true ? (string)($body['ux_settings'] ?? '') : '';
            $campus = (string)($body['campus'] ?? '');
            $legacyUid = trim((string)($body['legacy_user_id'] ?? ''));
            $legacyMerged = false;
            if ($legacyUid !== '' && $legacyUid !== $uid && valid_user_id($legacyUid)) {
                $legacyMerged = merge_legacy_user($pdo, $legacyUid, $uid);
            }
            $user = ensure_user($pdo, $uid, $ver, $dev, null, $campus, $uxOptIn, $uxSettings, request_platform($body));
            if ($uxOptIn === false) {
                $pdo->prepare("UPDATE feedbacks SET device_info='' WHERE user_id=? AND device_info<>''")->execute([$uid]);
            }
            record_daily_active($pdo, $uid, $ver, $campus, $uxOptIn, $user['platform']);

            $platform = message_platform($user['platform']);
            $unread = unread_message_count($pdo, $uid, $platform);
            $latestStmt = $pdo->prepare(
                'SELECT m.id, m.target_user_id, m.title, m.content, m.created_at
                 FROM direct_messages m
                 LEFT JOIN message_reads r ON r.message_id = m.id AND r.user_id = ?
                 WHERE ' . UNREAD_MESSAGE . '
                 ORDER BY m.id DESC
                 LIMIT 1'
            );
            $latestStmt->execute([$uid, $uid, $platform]);
            $latestRow = $latestStmt->fetch();
            $latest = $latestRow ? [
                'id' => (int)$latestRow['id'],
                'title' => (string)$latestRow['title'],
                'content' => (string)$latestRow['content'],
                'is_broadcast' => $latestRow['target_user_id'] === null,
                'is_read' => false,
                'created_at' => (string)$latestRow['created_at'],
            ] : null;

            if (app_config()['retention_auto'] ?? true) {
                register_shutdown_function('retention_after_ping');
            }
            // Intentionally never expose user counts / DAU to client app.
            json_ok([
                'unread_count' => $unread,
                'latest_unread' => $latest,
                'legacy_merged' => $legacyMerged,
            ]);

        case 'messages':
            $uid = trim((string)($_GET['user_id'] ?? ''));
            if (!valid_user_id($uid)) {
                json_err('无效的用户标识');
            }
            $limit = max(1, min(100, (int)($_GET['limit'] ?? 50)));
            $user = ensure_user($pdo, $uid, platform: request_platform());
            $platform = message_platform($user['platform']);

            $stmt = $pdo->prepare(
                "SELECT m.id, m.target_user_id, m.feedback_id, m.title, m.content, m.created_at,
                        CASE
                            WHEN m.target_user_id IS NULL THEN IF(r.message_id IS NULL, 0, 1)
                            ELSE m.is_read
                        END AS computed_read
                 FROM direct_messages m
                 LEFT JOIN message_reads r ON r.message_id = m.id AND r.user_id = ?
                 WHERE " . VISIBLE_MESSAGE . "
                 ORDER BY m.id DESC
                 LIMIT ?"
            );
            $stmt->execute([$uid, $uid, $platform, $limit]);
            $rows = $stmt->fetchAll();
            $items = [];
            foreach ($rows as $r) {
                $items[] = [
                    'id' => (int)$r['id'],
                    'title' => (string)$r['title'],
                    'content' => (string)$r['content'],
                    'is_broadcast' => $r['target_user_id'] === null,
                    'is_read' => ((int)$r['computed_read']) === 1,
                    'created_at' => (string)$r['created_at'],
                ];
            }
            json_ok([
                'items' => $items,
                'unread_count' => unread_message_count($pdo, $uid, $platform),
            ]);

        case 'messages_read':
            if ($method !== 'POST') {
                json_err('仅支持 POST', 405, 'method_not_allowed');
            }
            $body = read_json_body();
            $uid = trim((string)($body['user_id'] ?? ''));
            if (!valid_user_id($uid)) {
                json_err('无效的用户标识');
            }
            $msgId = (int)($body['message_id'] ?? 0);
            $user = ensure_user($pdo, $uid, platform: request_platform($body));
            $platform = message_platform($user['platform']);
            $now = now_str();

            // One message and "read all" differ only by the optional ID restriction.
            $idClause = $msgId > 0 ? ' AND m.id = ?' : '';
            $ids = $msgId > 0 ? [$msgId] : [];
            $pdo->prepare(
                'UPDATE direct_messages m SET is_read = 1, read_at = ?
                 WHERE m.target_user_id = BINARY ? AND m.is_read = 0' . $idClause
            )->execute([$now, $uid, ...$ids]);
            $pdo->prepare(
                'INSERT IGNORE INTO message_reads (message_id, user_id, read_at)
                 SELECT m.id, ?, ? FROM direct_messages m
                 LEFT JOIN message_reads r ON r.message_id = m.id AND r.user_id = ?
                 WHERE r.message_id IS NULL AND ' . VISIBLE_BROADCAST . $idClause
            )->execute([$uid, $now, $uid, $platform, ...$ids]);

            json_ok(['unread_count' => unread_message_count($pdo, $uid, $platform)]);

        case 'feedback_submit':
            if ($method !== 'POST') {
                json_err('仅支持 POST', 405, 'method_not_allowed');
            }
            $body = read_json_body();
            $uid = trim((string)($body['user_id'] ?? ''));
            if (!valid_user_id($uid)) {
                json_err('无效的用户标识');
            }
            $ver = (string)($body['app_version'] ?? '');
            $dev = (string)($body['device_info'] ?? '');
            $campusNorm = normalize_campus((string)($body['campus'] ?? ''));
            $campus = $campusNorm !== '' ? $campusNorm : 'longshan';
            $user = ensure_user($pdo, $uid, $ver, $dev, null, $campusNorm, platform: request_platform($body));
            require_not_banned($user);

            $category = trim((string)($body['category'] ?? 'suggestion'));
            if (!in_array($category, ['bug', 'suggestion', 'other'], true)) {
                $category = 'suggestion';
            }
            $content = clip_text((string)($body['content'] ?? ''), 1000);
            $contact = clip_text((string)($body['contact'] ?? ''), 80);
            if (text_len($content) < 3) {
                json_err('请至少输入 3 个字的反馈内容');
            }

            if ($err = check_rate_limit($pdo, 'fb:u:' . $uid, 30, 8, 3600)) {
                json_err($err, 429, 'rate_limited');
            }
            if ($err = check_rate_limit($pdo, 'fb:ip:' . client_ip(), 15, 20, 3600)) {
                json_err($err, 429, 'rate_limited');
            }

            $stmt = $pdo->prepare(
                'INSERT INTO feedbacks (user_id, campus, category, content, contact, app_version, device_info, status, created_at)
                 VALUES (?, ?, ?, ?, ?, ?, ?, "open", ?)'
            );
            $stmt->execute([$uid, $campus, $category, $content, $contact, clip_text($ver, 32), (int)$user['ux_opt_in'] === 1 ? clip_text($dev, 100) : '', now_str()]);

            json_ok(['id' => (int)$pdo->lastInsertId()]);

        case 'feedback_list':
            $uid = trim((string)($_GET['user_id'] ?? ''));
            if (!valid_user_id($uid)) {
                json_err('无效的用户标识');
            }
            $stmt = $pdo->prepare(
                'SELECT id, campus, category, content, contact, status, admin_reply, replied_at, created_at
                 FROM feedbacks
                 WHERE user_id = BINARY ?
                 ORDER BY id DESC
                 LIMIT 30'
            );
            $stmt->execute([$uid]);
            $items = [];
            foreach ($stmt->fetchAll() as $r) {
                $items[] = [
                    'id' => (int)$r['id'],
                    'campus' => (string)($r['campus'] ?: 'longshan'),
                    'category' => (string)$r['category'],
                    'content' => (string)$r['content'],
                    'contact' => (string)$r['contact'],
                    'status' => (string)$r['status'],
                    'admin_reply' => $r['admin_reply'] !== null ? (string)$r['admin_reply'] : null,
                    'replied_at' => $r['replied_at'] !== null ? (string)$r['replied_at'] : null,
                    'created_at' => (string)$r['created_at'],
                ];
            }
            json_ok(['items' => $items]);

        case 'guestbook_list':
            $uid = trim((string)($_GET['user_id'] ?? ''));
            $page = max(1, (int)($_GET['page'] ?? 1));
            $limit = max(1, min(50, (int)($_GET['limit'] ?? 30)));
            $offset = ($page - 1) * $limit;

            $total = (int)$pdo->query('SELECT COUNT(*) FROM guestbook_posts WHERE is_deleted = 0')->fetchColumn();
            $stmt = $pdo->query(
                "SELECT id, user_id, nickname, content, is_pinned, is_admin, created_at
                 FROM guestbook_posts
                 WHERE is_deleted = 0
                 ORDER BY is_pinned DESC, id DESC
                 LIMIT {$limit} OFFSET {$offset}"
            );
            $items = [];
            foreach ($stmt->fetchAll() as $r) {
                $isAdmin = ((int)$r['is_admin']) === 1;
                $items[] = [
                    'id' => (int)$r['id'],
                    'nickname' => (string)$r['nickname'],
                    'content' => (string)$r['content'],
                    'is_pinned' => ((int)$r['is_pinned']) === 1,
                    'is_admin' => $isAdmin,
                    'is_mine' => !$isAdmin && $uid !== '' && hash_equals((string)$r['user_id'], $uid),
                    'author_key' => $isAdmin ? '' : guestbook_author_key((string)$r['user_id']),
                    'created_at' => (string)$r['created_at'],
                ];
            }
            json_ok([
                'items' => $items,
                'page' => $page,
                'total' => $total,
                'has_more' => ($offset + count($items)) < $total,
            ]);

        case 'guestbook_post':
            if ($method !== 'POST') {
                json_err('仅支持 POST', 405, 'method_not_allowed');
            }
            $body = read_json_body();
            $uid = trim((string)($body['user_id'] ?? ''));
            if (!valid_user_id($uid)) {
                json_err('无效的用户标识');
            }
            $ver = (string)($body['app_version'] ?? '');
            $dev = (string)($body['device_model'] ?? '');
            $rawNick = clip_text((string)($body['nickname'] ?? ''), 20);
            $nickname = $rawNick !== '' ? $rawNick : '匿名同学';
            $content = clip_text((string)($body['content'] ?? ''), 500);
            if (text_len($content) < 1) {
                json_err('留言内容不能为空');
            }

            $user = ensure_user($pdo, $uid, $ver, $dev, $rawNick !== '' ? $rawNick : null, platform: request_platform($body));
            require_not_banned($user);

            if ($blockErr = check_guestbook_content($pdo, $nickname, $content)) {
                json_err($blockErr, 400, 'content_blocked');
            }

            if ($err = check_rate_limit($pdo, 'gb:u:' . $uid, 10, 20, 3600)) {
                json_err($err, 429, 'rate_limited');
            }
            if ($err = check_rate_limit($pdo, 'gb:ip:' . client_ip(), 5, 40, 3600)) {
                json_err($err, 429, 'rate_limited');
            }

            $now = now_str();
            $stmt = $pdo->prepare(
                'INSERT INTO guestbook_posts (user_id, nickname, content, is_pinned, is_admin, is_deleted, client_ip, created_at)
                 VALUES (?, ?, ?, 0, 0, 0, ?, ?)'
            );
            $stmt->execute([$uid, $nickname, $content, client_ip(), $now]);
            $newId = (int)$pdo->lastInsertId();

            json_ok([
                'item' => [
                    'id' => $newId,
                    'nickname' => $nickname,
                    'content' => $content,
                    'is_pinned' => false,
                    'is_admin' => false,
                    'is_mine' => true,
                    'author_key' => guestbook_author_key($uid),
                    'created_at' => $now,
                ],
            ]);

        case 'guestbook_delete_mine':
            if ($method !== 'POST') {
                json_err('仅支持 POST', 405, 'method_not_allowed');
            }
            $body = read_json_body();
            $uid = trim((string)($body['user_id'] ?? ''));
            $postId = (int)($body['post_id'] ?? 0);
            if (!valid_user_id($uid) || $postId <= 0) {
                json_err('参数无效');
            }
            $stmt = $pdo->prepare(
                'DELETE FROM guestbook_posts WHERE id = ? AND user_id = BINARY ? AND is_admin = 0'
            );
            $stmt->execute([$postId, $uid]);
            json_ok(['deleted' => $stmt->rowCount() > 0]);

        case 'delete_my_data':
            if ($method !== 'POST') {
                json_err('仅支持 POST', 405, 'method_not_allowed');
            }
            $body = read_json_body();
            $uid = trim((string)($body['user_id'] ?? ''));
            if (!valid_user_id($uid)) {
                json_err('无效的用户标识');
            }
            if ($err = check_rate_limit($pdo, 'del:ip:' . client_ip(), 3, 15, 3600)) {
                json_err($err, 429, 'rate_limited');
            }

            $pdo->beginTransaction();
            try {
                $delPosts = $pdo->prepare('DELETE FROM guestbook_posts WHERE user_id = BINARY ? AND is_admin = 0');
                $delPosts->execute([$uid]);
                $postsCount = $delPosts->rowCount();

                $delFb = $pdo->prepare('DELETE FROM feedbacks WHERE user_id = BINARY ?');
                $delFb->execute([$uid]);
                $fbCount = $delFb->rowCount();

                $delReads = $pdo->prepare('DELETE FROM message_reads WHERE user_id = BINARY ?');
                $delReads->execute([$uid]);
                $readsCount = $delReads->rowCount();

                $delDm = $pdo->prepare('DELETE FROM direct_messages WHERE target_user_id = BINARY ?');
                $delDm->execute([$uid]);
                $dmCount = $delDm->rowCount();

                $delDaily = $pdo->prepare('DELETE FROM daily_active WHERE user_id = BINARY ?');
                $delDaily->execute([$uid]);
                $dailyCount = $delDaily->rowCount();

                $qUser = $pdo->prepare('SELECT is_banned FROM app_users WHERE user_id = BINARY ? FOR UPDATE');
                $qUser->execute([$uid]);
                $uRow = $qUser->fetch();
                $profileDeleted = false;
                $banRetained = false;
                if ($uRow) {
                    if (!empty($uRow['is_banned'])) {
                        $pdo->prepare(
                            'UPDATE app_users SET nickname = "", app_version = "", device_model = "", ux_opt_in = 0, ux_settings = "" WHERE user_id = BINARY ?'
                        )->execute([$uid]);
                        $banRetained = true;
                    } else {
                        $pdo->prepare('DELETE FROM app_users WHERE user_id = BINARY ?')->execute([$uid]);
                        $profileDeleted = true;
                    }
                }
                $pdo->commit();
            } catch (Throwable $e) {
                if ($pdo->inTransaction()) {
                    $pdo->rollBack();
                }
                throw $e;
            }

            json_ok([
                'deleted' => [
                    'posts' => $postsCount,
                    'feedbacks' => $fbCount,
                    'messages' => $dmCount,
                    'reads' => $readsCount,
                    'daily' => $dailyCount,
                    'profile' => $profileDeleted,
                    'ban_retained' => $banRetained,
                ],
            ]);

        default:
            json_err('未知接口', 404, 'unknown_action');
    }
} catch (Throwable $e) {
    error_log('[stdu-api] ' . get_class($e) . ' ' . $e->getCode() . ' at line ' . $e->getLine());
    json_err('服务暂时不可用，请稍后重试', 500, 'server_error');
}
