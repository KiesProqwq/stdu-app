"""Run against a disposable local MySQL instance. Requires php (pdo_mysql, mbstring)
and mysql on PATH. Set STDU_TEST_PORT, MYSQL_PWD and optionally STDU_TEST_USER.
This never reads .env.deploy. Only its own randomly named test database is removed.
"""
import http.cookiejar
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

from deploy_api import API_DIR, build_config_php, build_migration, run_migration


IOS = "stdu_ios_" + "a1" * 16
ANDROID = "stdu_0123456789ab"
UNKNOWN = "old_random_id"


def exercise(base, root, sql):
    client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def fetch(path, data=None, expected=200):
        try:
            response = client.open(base + "/" + path, data=data, timeout=5)
        except urllib.error.HTTPError as error:
            response = error
        body = response.read().decode()
        assert response.status == expected, (path, response.status, body[:400])
        assert not re.search(r"(Fatal error|Parse error|Warning|Notice|Deprecated)</b>", body), path
        return body

    def api(action, uid, post=False, query="", expected=200, **args):
        args["user_id"] = uid
        path = "index.php?action=" + action + query
        if not post:
            path += "&" + urllib.parse.urlencode(args)
        result = json.loads(fetch(path, json.dumps(args).encode() if post else None, expected))
        assert result["ok"] is (expected == 200), result
        return result

    def admin(tab, op=None, **args):
        form = urllib.parse.urlencode({"op": op, "csrf": csrf, **args}).encode() if op else None
        return fetch("admin.php?tab=" + tab, form)

    def send(mode, title, uid=""):
        return admin("messages", "send_message", audience=mode, title=title, content=title, target_user_id=uid)

    def titles(uid, **args):
        return [m["title"] for m in api("messages", uid, **args)["items"]]

    # Simulate the previous schema with case-sensitive format edge cases and >1 batch.
    schema = (API_DIR / "schema.sql").read_text(encoding="utf-8")
    sql("".join(line for line in schema.splitlines(True) if not any(col in line for col in ("platform", "closed_at", "idx_message_age"))))
    sql("INSERT INTO app_users (user_id,first_seen_at,last_seen_at) VALUES " +
        ",".join(f"('stdu_{i:012x}',NOW(),NOW())" for i in range(501)) +
        ",('stdu_ABCDEF123456',NOW(),NOW()),('admin_official',NOW(),NOW())")
    sql("INSERT INTO daily_active (active_date,user_id,created_at) SELECT CURDATE(),user_id,NOW() FROM app_users")
    sql("INSERT INTO direct_messages (title,content,created_at) VALUES ('old','old',NOW())")
    sql("INSERT INTO feedbacks(user_id,content,status,created_at) VALUES ('legacy','old','closed',NOW()-INTERVAL 300 DAY)")
    token = secrets.token_hex(16)
    (root / "migrate.php").write_bytes(build_migration(token))
    fetch("migrate.php?phase=schema", expected=403)
    for first in (True, False):
        result = run_migration(base, "migrate.php", token, "schema")
        assert len(result["backups"]) == (3 if first else 0)
        assert len(result["migrated"]) == (8 if first else 0)
        result = run_migration(base, "migrate.php", token, "backfill")["backfill"]
        for table in ("app_users", "daily_active"):
            assert result[table]["changed"] == (501 if first else 0)
            assert result[table]["totals"] == {"android": 501, "unknown": 1}
    assert sql("SELECT closed_at >= NOW()-INTERVAL 5 MINUTE FROM feedbacks WHERE user_id='legacy'") == "1"
    sql("DELETE FROM feedbacks WHERE user_id='legacy'")
    assert sql("SELECT target_platform FROM direct_messages") == "all"
    print("PASS migration, repeat migration and historical broadcasts")

    csrf = ""
    page = admin("overview", "login", token="test-token")
    csrf = re.search(r'name="csrf" value="(\w+)"', page)[1]
    for tab in ("users", "guestbook", "messages", "feedbacks", "overview"):
        for scope in ("all", "ios", "android", "unknown"):
            html = admin(tab + "&platform=" + scope)
            assert f'value="{scope}" selected' in html
    assert "共 501 条" in admin("users&platform=android&per_page=20&page=2&campus=longshan&activity=active14&q=stdu_")
    assert "第 2 / 26 页" in admin("users&platform=android&per_page=20&page=2")
    assert "共 1 条" in admin("users&platform=unknown")
    assert "暂无用户记录" in admin("users&platform=ios")
    print("PASS admin navigation, search, pagination and combined filters")

    assert "单人消息需要填写" in send("user", "missing")
    assert "请选择有效" in send("", "missing")
    assert "请勿指定用户" in send("all", "invalid", IOS)
    for mode, title, uid in [("all", "both", ""), ("android", "droid", ""), ("ios", "apple", ""),
                             ("user", "private", IOS)]:
        assert "消息已发送" in send(mode, title, uid)
    assert titles(IOS, platform="android") == ["private", "apple", "both", "old"]
    assert titles(ANDROID) == ["droid", "both", "old"]
    assert titles(UNKNOWN, platform="IOS") == ["both", "old"]
    assert api("messages", IOS, limit=1)["unread_count"] == 4
    assert api("ping", IOS, True, platform="ios", ux_opt_in=True, device_model="model", ux_settings="ux",
               campus="benbu")["latest_unread"]["title"] == "private"
    assert sql(f"SELECT device_model FROM app_users WHERE user_id='{IOS}'") == "model"
    assert api("messages_read", ANDROID, True, message_id=4)["unread_count"] == 3
    assert api("messages_read", ANDROID, True, message_id=5)["unread_count"] == 3
    assert sql("SELECT COUNT(*) FROM message_reads") == "0"
    assert api("messages_read", IOS, True, message_id=5)["unread_count"] == 3
    assert api("ping", IOS, True, platform="android", ux_opt_in=False)["latest_unread"]["title"] == "apple"
    assert sql(f"SELECT CONCAT(platform,device_model,ux_settings,ux_opt_in) FROM app_users WHERE user_id='{IOS}'") == "ios0"
    assert sql(f"SELECT COUNT(*) FROM daily_active WHERE user_id='{IOS}' AND platform='ios'") == "1"
    assert api("messages_read", IOS, True, message_id=4)["unread_count"] == 2
    assert api("messages_read", IOS, True, message_id=0)["unread_count"] == 0
    assert api("ping", IOS, True)["latest_unread"] is None
    assert api("ping", ANDROID, True)["unread_count"] == 3
    assert sql(f"SELECT GROUP_CONCAT(message_id ORDER BY message_id) FROM message_reads WHERE user_id='{IOS}'") == "1,2,4"
    assert api("messages_read", UNKNOWN, True)["unread_count"] == 0
    assert sql(f"SELECT COUNT(*) FROM message_reads WHERE user_id='{UNKNOWN}'") == "2"
    assert "共 4 条" in admin("messages&platform=ios")
    pause = root / ".pause-platform-broadcasts"
    pause.touch()
    assert titles(ANDROID) == ["both", "old"]
    assert "请选择有效" in send("ios", "disabled")
    api("messages_read", ANDROID, True)
    pause.unlink()
    assert api("ping", ANDROID, True)["unread_count"] == 1
    assert api("ping", "old_claimed", True, query="&platform=ios")["unread_count"] == 3
    assert titles("old_claimed", platform="android") == ["apple", "both", "old"]
    assert titles("old_declared", platform="android") == ["droid", "both", "old"]
    # Snapshots can outlive app_users. Count returning identities once per window.
    sql("""INSERT INTO daily_active (active_date,user_id,platform,campus,created_at) VALUES
        (CURDATE()-INTERVAL 1 DAY,'returning_user','ios','benbu',NOW()),
        (CURDATE()-INTERVAL 6 DAY,'returning_user','ios','longshan',NOW()),
        (CURDATE()-INTERVAL 7 DAY,'week_ago_user','ios','longshan',NOW()),
        (CURDATE()-INTERVAL 29 DAY,'week_ago_user','ios','benbu',NOW()),
        (CURDATE()-INTERVAL 30 DAY,'month_ago_user','ios','longshan',NOW())""")
    overview = admin("overview&platform=ios&days=30")
    for metric, count in [("今日活跃 (DAU)", 2), ("近 7 日活跃", 3), ("近 30 日活跃", 4)]:
        assert re.search(rf'{re.escape(metric)}</div>\s*<div class="v">{count}</div>', overview), metric
    series = json.loads(re.search(r"const DATA = (.+);", overview)[1])
    assert len(series) == 30 and sum(row["cnt"] for row in series) == 6
    assert series[-1]["cnt"] == 2 and series[-2]["benbu"] == 1
    print("PASS scoped delivery, previews, counts, receipts, opt-out and pause switch")

    fid = api("feedback_submit", IOS, True, content="联调反馈内容")["id"]
    admin("feedbacks", "reply_feedback", id=fid, reply="回复一")
    assert api("feedback_list", IOS)["items"][0]["admin_reply"] == "回复一"
    assert len(titles(IOS)) == 4
    admin("feedbacks", "reply_feedback", id=fid, reply="回复二", also_dm=1)
    assert api("feedback_list", IOS)["items"][0]["admin_reply"] == "回复二"
    assert titles(IOS)[0] == "反馈回复"
    assert api("feedback_list", ANDROID)["items"] == [] and len(titles(ANDROID)) == 3
    assert "共 1 条" in admin("feedbacks&platform=ios&fb_status=replied")
    assert "共 0 条" in admin("feedbacks&platform=android")

    admin("guestbook", "admin_post_guestbook", content="官方", is_pinned=1)
    post = api("guestbook_post", IOS, True, content="同学甲")["item"]
    assert post["is_mine"]
    api("guestbook_post", IOS, True, content="太快", expected=429)
    api("guestbook_post", ANDROID, True, content="https://example.com", expected=400)
    for blocked in ("开盒挂人", "专业代课联系", "求代写论文", "校园贷秒放款", "c n m", "s*b", "操、你、妈", "找人代跑校园跑"):
        api("guestbook_post", ANDROID, True, content=blocked, expected=400)
    sql("DELETE FROM rate_limits WHERE bucket_key LIKE 'gb:ip:%'")
    api("guestbook_post", ANDROID, True, nickname="大傻", content="逼近考试了，代课老师让看现代写作，打开盒饭找人代跑腿，this book 10 MB")
    posts = api("guestbook_list", ANDROID)["items"]
    assert posts[0]["is_admin"] and posts[0]["is_pinned"] and posts[0]["author_key"] == "" and posts[1]["is_mine"]
    assert re.fullmatch(r"[0-9a-f]{16}", posts[1]["author_key"]) and posts[1]["author_key"] != ANDROID
    assert posts[2]["content"] == "同学甲" and "user_id" not in posts[2]
    assert posts[2]["author_key"] == post["author_key"] and posts[2]["author_key"] != posts[1]["author_key"]
    for scope in ("ios", "android", "admin"):
        assert "共 1 条" in admin("guestbook&platform=" + scope)
    assert not api("guestbook_delete_mine", ANDROID, True, post_id=post["id"])["deleted"]
    assert api("guestbook_delete_mine", IOS, True, post_id=post["id"])["deleted"]
    admin("users", "toggle_ban", user_id=ANDROID)
    api("guestbook_post", ANDROID, True, content="禁言", expected=403)
    assert not api("ping", ANDROID, True, legacy_user_id=IOS)["legacy_merged"]
    assert not api("ping", IOS, True, legacy_user_id=ANDROID)["legacy_merged"]
    assert api("ping", "stdu_112233445566", True, legacy_user_id=ANDROID)["legacy_merged"]
    assert api("ping", "stdu_000000000001", True, legacy_user_id="stdu_112233445566")["legacy_merged"]
    sql(f"DELETE FROM app_users WHERE user_id='{IOS}'")
    assert "共 1 条" in admin("feedbacks&platform=ios")
    assert sql(f"SELECT COUNT(*) FROM guestbook_posts WHERE id={post['id']}") == "0"
    assert "共 5 条" in admin("messages&platform=ios")
    assert "今日活跃 (DAU)" in admin("overview&platform=ios&days=30")
    sql("DELETE FROM rate_limits WHERE bucket_key LIKE 'gb:ip:%' OR bucket_key LIKE 'fb:ip:%'")
    api("guestbook_post", "first_guest", True, platform="android", content="首次留言")
    api("feedback_submit", "first_feedback", True, query="&platform=android", platform="ios", content="首次反馈")
    assert sql("SELECT platform FROM app_users WHERE user_id='first_guest'") == "android"
    assert sql("SELECT platform FROM app_users WHERE user_id='first_feedback'") == "ios"
    assert api("ping", "first_feedback", True)["latest_unread"]["title"] == "apple"
    print("PASS feedback privacy, shared guestbook, moderation, ownership, legacy merges and orphan fallback")

    fetch("retention.php", expected=403)
    def cleanup(*args):
        return json.loads(subprocess.check_output(["php", str(root / "retention.php"), *args]))
    sql("UPDATE feedbacks SET device_info='phone' WHERE user_id='first_feedback'")
    api("ping", "first_feedback", True, ux_opt_in=False)
    assert sql("SELECT COUNT(*) FROM feedbacks WHERE user_id='first_feedback' AND device_info<>''") == "0"
    admin("feedbacks", "close_feedback", id=fid)
    assert sql(f"SELECT closed_at IS NOT NULL FROM feedbacks WHERE id={fid}") == "1"
    sql(f"UPDATE feedbacks SET closed_at=NOW()-INTERVAL 31 DAY, contact='private' WHERE id={fid}")
    admin("feedbacks", "close_feedback", id=fid)
    assert cleanup()["contacts"] == 1
    assert sql(f"SELECT contact FROM feedbacks WHERE id={fid}") == "private"
    admin("feedbacks", "reply_feedback", id=fid, reply="重新处理")
    assert sql(f"SELECT closed_at IS NULL FROM feedbacks WHERE id={fid}") == "1"
    sql("""INSERT INTO feedbacks(user_id,content,contact,status,created_at,closed_at) VALUES
        ('old','expired','a','closed',NOW()-INTERVAL 220 DAY,NOW()-INTERVAL 181 DAY),
        ('keep','contact only','b','closed',NOW()-INTERVAL 220 DAY,NOW()-INTERVAL 31 DAY),
        ('keep','recent','c','closed',NOW()-INTERVAL 220 DAY,NOW()-INTERVAL 29 DAY),
        ('keep','open case','d','open',NOW()-INTERVAL 220 DAY,NULL);
        INSERT INTO direct_messages(target_user_id,title,content,created_at) VALUES
        (NULL,'broadcast','keep',NOW()-INTERVAL 181 DAY),
        ('keep','recent','keep',NOW()-INTERVAL 179 DAY),
        ('old','expired','remove',NOW()-INTERVAL 181 DAY);
        INSERT INTO message_reads SELECT id,'old',NOW() FROM direct_messages WHERE title='expired';
        INSERT INTO daily_active(active_date,user_id,created_at)
            SELECT CURDATE()-INTERVAL 90 DAY,user_id,NOW() FROM app_users;
        INSERT INTO daily_active(active_date,user_id,created_at) VALUES(CURDATE()-INTERVAL 89 DAY,'keep',NOW());
        INSERT INTO app_users(user_id,first_seen_at,last_seen_at) VALUES
        ('old',NOW()-INTERVAL 370 DAY,NOW()-INTERVAL 366 DAY),
        ('keep',NOW()-INTERVAL 370 DAY,NOW()-INTERVAL 366 DAY),
        ('pinned',NOW()-INTERVAL 370 DAY,NOW()-INTERVAL 366 DAY),
        ('recent',NOW()-INTERVAL 370 DAY,NOW()-INTERVAL 364 DAY);
        UPDATE app_users SET is_pinned=1 WHERE user_id='pinned';
        UPDATE retention_state SET last_success=NULL,retry_after=NULL""")
    sql("""INSERT INTO app_users (user_id,first_seen_at,last_seen_at)
        SELECT 'linked', NOW()-INTERVAL 400 DAY, NOW()-INTERVAL 390 DAY;
        INSERT INTO guestbook_posts (user_id,content,created_at) VALUES('linked','retained',NOW()-INTERVAL 400 DAY)""")
    admin("users", "purge_inactive_users", inactive_days=7)
    assert sql("SELECT COUNT(*) FROM app_users WHERE user_id IN ('linked','recent','old')") == "3"
    preview = cleanup("--dry-run")
    assert preview["messages"] == preview["feedbacks"] == preview["reads"] == 1
    assert preview["daily"] > 500 and preview["contacts"] == 2
    api("ping", ANDROID, True, ux_opt_in=False)
    # Wait for the shutdown callback, including when using FastCGI.
    fetch("index.php")
    assert cleanup()["daily"] == preview["daily"] - 500
    assert sql("SELECT COUNT(*) FROM feedbacks WHERE content='contact only' AND contact=''") == "1"
    assert sql("SELECT COUNT(*) FROM feedbacks WHERE content IN ('recent','open case') AND contact<>''") == "2"
    assert sql("SELECT COUNT(*) FROM direct_messages WHERE title IN ('recent','broadcast')") == "2"
    assert sql("SELECT COUNT(*) FROM message_reads WHERE user_id='old'") == "0"
    assert sql("SELECT COUNT(*) FROM app_users WHERE user_id IN ('keep','pinned','recent')") == "3"
    assert not cleanup("--apply")["more"]
    assert sql("SELECT COUNT(*) FROM app_users WHERE user_id='old'") == "0"
    assert sql("SELECT COUNT(*) FROM daily_active WHERE user_id='keep'") == "1"
    assert sql("SELECT COUNT(*) FROM app_users WHERE user_id='linked'") == "1"
    assert not any(cleanup("--apply")["removed"].values())
    assert sql("SELECT COUNT(*) FROM retention_state WHERE last_success=CURDATE()") == "1"
    print("PASS retention preview, closure, reopening, daily batches, protected users and idempotence")

    # Self-service community data deletion (normal user full wipe + banned user PII wipe).
    erase_uid = "stdu_ios_" + "b2" * 16
    sql("DELETE FROM rate_limits WHERE bucket_key LIKE 'gb:ip:%' OR bucket_key LIKE 'fb:ip:%' OR bucket_key LIKE 'del:ip:%'")
    api("ping", erase_uid, True, platform="ios", ux_opt_in=True, device_model="iPhone", ux_settings="dark", campus="benbu")
    api("guestbook_post", erase_uid, True, nickname="待删同学", content="即将注销")
    api("feedback_submit", erase_uid, True, content="注销前反馈测试", contact="123456")
    send("user", "待删定向消息", erase_uid)
    api("messages_read", erase_uid, True)
    api("delete_my_data", "admin_official", True, expected=400)
    res_erase = api("delete_my_data", erase_uid, True)["deleted"]
    assert res_erase["posts"] == 1 and res_erase["feedbacks"] == 1 and res_erase["messages"] == 1
    assert res_erase["reads"] >= 1 and res_erase["daily"] >= 1 and res_erase["profile"] is True and res_erase["ban_retained"] is False
    for tbl, col in [("guestbook_posts", "user_id"), ("feedbacks", "user_id"), ("direct_messages", "target_user_id"),
                     ("message_reads", "user_id"), ("daily_active", "user_id"), ("app_users", "user_id")]:
        assert sql(f"SELECT COUNT(*) FROM {tbl} WHERE {col}='{erase_uid}'") == "0", tbl

    banned_uid = "stdu_ios_" + "c3" * 16
    sql("DELETE FROM rate_limits WHERE bucket_key LIKE 'gb:ip:%' OR bucket_key LIKE 'del:ip:%'")
    api("ping", banned_uid, True, platform="ios", ux_opt_in=True, device_model="iPhoneBan", ux_settings="light")
    api("guestbook_post", banned_uid, True, nickname="违规者", content="测试内容")
    admin("users", "toggle_ban", user_id=banned_uid)
    res_ban = api("delete_my_data", banned_uid, True)["deleted"]
    assert res_ban["posts"] == 1 and res_ban["profile"] is False and res_ban["ban_retained"] is True
    assert sql(f"SELECT CONCAT(is_banned,nickname,device_model,ux_settings,ux_opt_in) FROM app_users WHERE user_id='{banned_uid}'") == "10"
    print("PASS self-service delete_my_data for normal and banned users")


def main():
    if not __debug__:
        raise RuntimeError("Run without -O to enable assertions")
    db = "stdu_test_" + secrets.token_hex(8)
    port = int(os.environ["STDU_TEST_PORT"])
    user = os.environ.get("STDU_TEST_USER", "root")
    mysql = ["mysql", "--no-defaults", "--host=127.0.0.1", f"--port={port}", f"--user={user}",
             "--default-character-set=utf8mb4", "--batch", "--skip-column-names"]

    def sql(statement, use_db=True):
        return subprocess.check_output(mysql + ([db] if use_db else []), input=statement, encoding="utf-8").strip()

    sql(f"CREATE DATABASE {db} CHARACTER SET utf8mb4", False)
    try:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            for name in ("common.php", "index.php", "admin.php", "retention.php"):
                shutil.copyfile(API_DIR / name, root / name)
            (root / "config.php").write_bytes(build_config_php({
                "DB_HOST": "127.0.0.1", "DB_PORT": str(port), "DB_USER": user,
                "DB_NAME": db, "DB_PASS": os.environ.get("MYSQL_PWD", ""), "ADMIN_TOKEN": "test-token",
            }))
            with socket.socket() as sock:
                sock.bind(("127.0.0.1", 0))
                address = f"127.0.0.1:{sock.getsockname()[1]}"
            with (root / "server.log").open("wb") as log:
                server = subprocess.Popen(["php", "-d", "display_errors=1", "-S", address, "-t", temp],
                                          stdout=log, stderr=log)
                try:
                    for _ in range(100):
                        try:
                            with socket.create_connection(("127.0.0.1", int(address.split(":")[1])), timeout=0.1):
                                break
                        except OSError:
                            time.sleep(0.05)
                    assert server.poll() is None
                    exercise("http://" + address, root, sql)
                finally:
                    server.terminate()
                    server.wait()
    finally:
        sql(f"DROP DATABASE {db}", False)


if __name__ == "__main__":
    main()
