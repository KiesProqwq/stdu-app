package top.kiespro.stdu.ui.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Release 正文的 Markdown 清洗与版本号比较。 */
class UpdateNotesTest {

    @Test
    fun `cleans markdown markers`() {
        val raw = """
            # 铁大通 1.0.0
            这一版新增了通知中心。

            ## 新增：学习通通知中心
            - **待办**：作业考试自动列入
            * `POST_NOTIFICATIONS` 权限
            - 参考 [Xuexitong-mcp](https://github.com/DanMo661/Xuexitong-mcp) 的实现
        """.trimIndent()
        val out = cleanNotes(raw)
        assertFalse(out.contains("**"))
        assertFalse(out.contains("#"))
        assertFalse(out.contains("]("))
        assertFalse(out.contains("`"))
        assertEquals(
            listOf(
                "铁大通 1.0.0",
                "这一版新增了通知中心。",
                "新增：学习通通知中心",
                "· 待办：作业考试自动列入",
                "· POST_NOTIFICATIONS 权限",
                "· 参考 Xuexitong-mcp 的实现",
            ),
            out.lines(),
        )
    }

    @Test
    fun `version compare`() {
        assert(top.kiespro.stdu.data.update.UpdateChecker.isNewer("1.3", "1.2.9"))
        assert(top.kiespro.stdu.data.update.UpdateChecker.isNewer("1.2.1", "1.2.0"))
        assert(!top.kiespro.stdu.data.update.UpdateChecker.isNewer("1.2.0", "1.2.0"))
        assertEquals("1.2.0", top.kiespro.stdu.data.update.UpdateChecker.normalizeVersion("v1.2.0"))
    }

    @Test
    fun `converts Chinese domain to punycode`() {
        val ascii = top.kiespro.stdu.data.update.UpdateChecker.toAsciiUrl("https://奶龙铁道大学.icu/update/app.apk")
        assert(ascii.startsWith("https://xn--"))
        assert(ascii.endsWith(".icu/update/app.apk"))
    }

    @Test
    fun `parses github release with dual download routes`() {
        val json = """
            {
              "tag_name": "v1.0.1",
              "name": "铁大通 1.0.1",
              "body": "- 修复打水",
              "html_url": "https://github.com/KiesProqwq/stdu-app/releases/tag/v1.0.1",
              "assets": [
                {
                  "name": "stdu-app-1.0.1.apk",
                  "browser_download_url": "https://github.com/KiesProqwq/stdu-app/releases/download/v1.0.1/stdu-app-1.0.1.apk"
                }
              ]
            }
        """.trimIndent()
        val info = top.kiespro.stdu.data.update.UpdateChecker.parseGitHubRelease(
            body = json,
            currentVersion = "1.0.0",
        )
        assert(info.newer)
        assertEquals("1.0.1", info.version)
        assertEquals(
            "https://github.com/KiesProqwq/stdu-app/releases/download/v1.0.1/stdu-app-1.0.1.apk",
            info.githubDownloadUrl,
        )
        assert(info.mirrorUrl?.startsWith("https://xn--") == true)
        assert(info.mirrorUrl?.endsWith(".icu/update/") == true)
    }

    @Test
    fun `parses mirror manifest fallback`() {
        val json = """
            {
              "versionCode": 2,
              "versionName": "1.0.1",
              "notes": "修复问题",
              "apkUrl": "stdu-app-1.0.1.apk"
            }
        """.trimIndent()
        val info = top.kiespro.stdu.data.update.UpdateChecker.parseMirrorManifest(
            body = json,
            currentVersion = "1.0.0",
            currentVersionCode = 1,
        )
        assert(info.newer)
        assertEquals("1.0.1", info.version)
        assert(info.mirrorUrl?.endsWith(".icu/update/stdu-app-1.0.1.apk") == true)
        assertEquals(
            "https://github.com/KiesProqwq/stdu-app/releases/tag/v1.0.1",
            info.githubDownloadUrl,
        )
    }

    @Test
    fun `prefers main app apk over companion tmcampus apk`() {
        val json = """
            {
              "tag_name": "v1.0.2",
              "name": "铁大通 1.0.2",
              "body": "- 优化更新",
              "html_url": "https://github.com/KiesProqwq/stdu-app/releases/tag/v1.0.2",
              "assets": [
                {
                  "name": "tmcampus-5.8.6-lspatched (1).apk",
                  "browser_download_url": "https://github.com/KiesProqwq/stdu-app/releases/download/v1.0.2/tmcampus-5.8.6-lspatched.1.apk"
                },
                {
                  "name": "tiedatong-v1.0.2-arm64.apk",
                  "browser_download_url": "https://github.com/KiesProqwq/stdu-app/releases/download/v1.0.2/tiedatong-v1.0.2-arm64.apk"
                }
              ]
            }
        """.trimIndent()
        val info = top.kiespro.stdu.data.update.UpdateChecker.parseGitHubRelease(
            body = json,
            currentVersion = "1.0.1",
        )
        assertEquals(
            "https://github.com/KiesProqwq/stdu-app/releases/download/v1.0.2/tiedatong-v1.0.2-arm64.apk",
            info.githubDownloadUrl,
        )
    }
}
