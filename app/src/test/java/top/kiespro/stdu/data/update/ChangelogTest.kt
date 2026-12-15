package top.kiespro.stdu.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChangelogTest {

    @Test
    fun `parses json and sorts newest versionCode first`() {
        val raw = """
            [
              {
                "version": "v1.0.1",
                "versionCode": 2,
                "date": "2026-12-03",
                "notes": "## 优化与修复\n- 修复问题"
              },
              {
                "version": "1.1.1",
                "versionCode": 7,
                "date": "2026-12-14",
                "notes": "## 新增\n- **转盘**：新增龙山转盘"
              },
              {
                "version": "",
                "versionCode": 9,
                "date": "2026-12-15",
                "notes": "空版本号应跳过"
              }
            ]
        """.trimIndent()

        val entries = ChangelogParser.parseJson(raw)
        assertEquals(2, entries.size)
        assertEquals("1.1.1", entries[0].version)
        assertEquals(7, entries[0].versionCode)
        assertEquals("1.0.1", entries[1].version)
        assertEquals(2, entries[1].versionCode)
    }

    @Test
    fun `parses markdown sections, bold leads, and strips inline syntax`() {
        val notes = """
            ## 新增
            - **龙山转盘**：支持 [点餐](https://example.com) 与 `缓存` 回退
            - 纯文本条目

            ## 优化与修复
            - **性能修复**: 减少启动耗时
        """.trimIndent()

        val sections = ChangelogParser.parseSections(notes)
        assertEquals(2, sections.size)
        assertEquals("新增", sections[0].heading)
        assertEquals(2, sections[0].items.size)
        assertEquals("龙山转盘", sections[0].items[0].lead)
        assertEquals("支持 点餐 与 缓存 回退", sections[0].items[0].body)
        assertEquals("", sections[0].items[1].lead)
        assertEquals("纯文本条目", sections[0].items[1].body)

        assertEquals("优化与修复", sections[1].heading)
        assertEquals("性能修复", sections[1].items[0].lead)
        assertEquals("减少启动耗时", sections[1].items[0].body)
    }

    @Test
    fun `summarizes entry highlights for profile banner`() {
        val entry = ChangelogEntry(
            version = "1.1.1",
            versionCode = 7,
            date = "2026-12-14",
            notes = """
                ## 新增
                - **龙山随机吃什么转盘**：内容 A
                - **个性主题调色板**：内容 B
                ## 优化与修复
                - **全局弹性按压**：内容 C
            """.trimIndent(),
        )
        assertEquals("龙山随机吃什么转盘 · 个性主题调色板 等 3 项更新", ChangelogParser.summarize(entry, maxLeads = 2))
        assertEquals("龙山随机吃什么转盘 · 个性主题调色板 · 全局弹性按压", ChangelogParser.summarize(entry, maxLeads = 3))
    }

    @Test
    fun `evaluates update banner visibility and newly updated highlights`() {
        assertTrue(ChangelogParser.shouldShowUpdateBanner(currentVersionCode = 7, lastSeenVersionCode = 0))
        assertTrue(ChangelogParser.shouldShowUpdateBanner(currentVersionCode = 8, lastSeenVersionCode = 7))
        assertFalse(ChangelogParser.shouldShowUpdateBanner(currentVersionCode = 8, lastSeenVersionCode = 8))
        assertFalse(ChangelogParser.shouldShowUpdateBanner(currentVersionCode = 7, lastSeenVersionCode = 9))
        assertFalse(ChangelogParser.shouldShowUpdateBanner(currentVersionCode = 0, lastSeenVersionCode = 0))

        val entries = listOf(
            ChangelogEntry("1.1.2", 8, "2026-12-16", "- **新功能**：A"),
            ChangelogEntry("1.1.1", 7, "2026-12-14", "- **转盘**：B"),
            ChangelogEntry("1.1.0", 6, "2026-12-11", "- **洗衣**：C"),
            ChangelogEntry("1.0.4", 5, "2026-12-09", "- **修复**：D"),
        )

        // Multi-version jump (5 -> 8): highlights 8, 7, 6 only
        assertTrue(ChangelogParser.isEntryNewlyUpdated(entries[0], entries, currentVersionCode = 8, seenBeforeVersionCode = 5))
        assertTrue(ChangelogParser.isEntryNewlyUpdated(entries[1], entries, currentVersionCode = 8, seenBeforeVersionCode = 5))
        assertTrue(ChangelogParser.isEntryNewlyUpdated(entries[2], entries, currentVersionCode = 8, seenBeforeVersionCode = 5))
        assertFalse(ChangelogParser.isEntryNewlyUpdated(entries[3], entries, currentVersionCode = 8, seenBeforeVersionCode = 5))

        // Upgrade from pre-feature version (0 -> 8): highlights only current version 8
        assertTrue(ChangelogParser.isEntryNewlyUpdated(entries[0], entries, currentVersionCode = 8, seenBeforeVersionCode = 0))
        assertFalse(ChangelogParser.isEntryNewlyUpdated(entries[1], entries, currentVersionCode = 8, seenBeforeVersionCode = 0))

        // Browsing from About after already seen (8 -> 8): highlights none
        assertFalse(ChangelogParser.isEntryNewlyUpdated(entries[0], entries, currentVersionCode = 8, seenBeforeVersionCode = 8))
    }

    @Test
    fun `bundled changelog asset is valid and complete`() {
        val assetFile = listOf(
            File("src/main/assets/changelog.json"),
            File("app/src/main/assets/changelog.json"),
        ).firstOrNull { it.isFile }
        assertTrue("Expected bundled assets/changelog.json to exist", assetFile != null)

        val entries = ChangelogParser.parseJson(assetFile!!.readText(Charsets.UTF_8))
        assertTrue("Expected at least 6 historical releases", entries.size >= 6)
        assertTrue("Newest bundled changelog versionCode should be >= 7", entries.first().versionCode >= 7)
        assertTrue("Expected 1.1.1 in bundled changelog", entries.any { it.version == "1.1.1" })
        assertEquals("1.0.1", entries.last().version)
        entries.zipWithNext { newer, older ->
            assertTrue("versionCode must be strictly descending", newer.versionCode > older.versionCode)
        }
        entries.forEach { entry ->
            assertTrue("Version ${entry.version} should have parsed sections", entry.sections.isNotEmpty())
            assertTrue("Version ${entry.version} should have parsed items", entry.sections.any { it.items.isNotEmpty() })
        }
    }
}
