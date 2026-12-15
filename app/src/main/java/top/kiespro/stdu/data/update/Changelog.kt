package top.kiespro.stdu.data.update

import android.content.Context
import org.json.JSONArray

/** 单条历史版本更新日志（内置于 assets/changelog.json，发布脚本自动维护）。 */
data class ChangelogEntry(
    val version: String,
    val versionCode: Int,
    val date: String,
    val notes: String,
) {
    val sections: List<ChangelogSection> by lazy { ChangelogParser.parseSections(notes) }
}

data class ChangelogSection(
    val heading: String,
    val items: List<ChangelogBullet>,
)

data class ChangelogBullet(
    val lead: String,
    val body: String,
)

object ChangelogParser {
    const val ASSET_PATH = "changelog.json"

    private val mdLink = Regex("""\[([^\]]*)]\(([^)]*)\)""")
    private val bulletPrefix = Regex("""^\s*[-*+]\s+""")
    private val headingPrefix = Regex("""^\s*#{1,6}\s+""")
    private val boldLead = Regex("""^\*\*(.+?)\*\*\s*[：:]\s*(.*)$""")
    private val inlineMarks = Regex("""(\*\*|__|\*|`|~~)""")

    fun loadFromAssets(context: Context): List<ChangelogEntry> {
        val raw = context.assets.open(ASSET_PATH).bufferedReader().use { it.readText() }
        return parseJson(raw)
    }

    /** 解析 JSON 数组并按 versionCode 降序排列；忽略缺版本号或空正文的异常条目。 */
    fun parseJson(raw: String): List<ChangelogEntry> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val array = JSONArray(trimmed)
        val result = ArrayList<ChangelogEntry>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val version = UpdateChecker.normalizeVersion(obj.optString("version"))
                .ifBlank { obj.optString("version").trim() }
            val notes = obj.optString("notes").trim()
            if (version.isBlank() || notes.isBlank()) continue
            result += ChangelogEntry(
                version = version,
                versionCode = obj.optInt("versionCode", 0),
                date = obj.optString("date").trim(),
                notes = notes,
            )
        }
        return result.sortedWith(
            compareByDescending<ChangelogEntry> { it.versionCode }
                .thenByDescending { it.date },
        )
    }

    /** 将 Markdown 风格的更新日志拆分为分节与带加粗导语的条目，兼容纯文本段落。 */
    fun parseSections(rawNotes: String): List<ChangelogSection> {
        val sections = mutableListOf<ChangelogSection>()
        var currentHeading = ""
        var currentItems = mutableListOf<ChangelogBullet>()

        fun flush() {
            if (currentItems.isNotEmpty()) {
                sections += ChangelogSection(currentHeading, currentItems.toList())
                currentItems = mutableListOf()
            }
        }

        rawNotes.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) return@forEach
            if (headingPrefix.containsMatchIn(trimmed)) {
                flush()
                currentHeading = stripInlineMarkdown(trimmed.replace(headingPrefix, ""))
                return@forEach
            }
            val withoutBullet = trimmed.replace(bulletPrefix, "")
            val leadMatch = boldLead.matchEntire(withoutBullet)
            val bullet = if (leadMatch != null) {
                ChangelogBullet(
                    lead = stripInlineMarkdown(leadMatch.groupValues[1]),
                    body = stripInlineMarkdown(leadMatch.groupValues[2]),
                )
            } else {
                ChangelogBullet(
                    lead = "",
                    body = stripInlineMarkdown(withoutBullet),
                )
            }
            if (bullet.lead.isNotBlank() || bullet.body.isNotBlank()) {
                currentItems += bullet
            }
        }
        flush()
        return sections
    }

    /** 生成「我的」页面更新日志提示条的 1–2 行亮点摘要。 */
    fun summarize(entry: ChangelogEntry, maxLeads: Int = 2): String {
        val bullets = entry.sections.flatMap { it.items }
        if (bullets.isEmpty()) return "点击查看本次及历次版本具体更新内容"
        val labels = bullets.mapNotNull { bullet ->
            bullet.lead.ifBlank { bullet.body.take(18) }.takeIf { it.isNotBlank() }
        }
        if (labels.isEmpty()) return "点击查看本次及历次版本具体更新内容"
        val preview = labels.take(maxLeads).joinToString(" · ")
        return if (bullets.size > maxLeads) "$preview 等 ${bullets.size} 项更新" else preview
    }

    /** 版本递增后在「我的」页展示更新日志提示，直至用户查看或关闭。 */
    fun shouldShowUpdateBanner(currentVersionCode: Int, lastSeenVersionCode: Int): Boolean =
        currentVersionCode > 0 && lastSeenVersionCode < currentVersionCode

    /**
     * 判断某条版本记录在更新日志页是否应标为「本次更新」：
     * - 已知上次已读版本（seenBefore > 0）：高于 seenBefore 的所有新版本均高亮（覆盖跨版本升级）；
     * - 首次引入该机制的旧版本升级（seenBefore == 0）：仅高亮当前已装版本（或最新条目）。
     */
    fun isEntryNewlyUpdated(
        entry: ChangelogEntry,
        entries: List<ChangelogEntry>,
        currentVersionCode: Int,
        seenBeforeVersionCode: Int,
    ): Boolean {
        if (seenBeforeVersionCode >= currentVersionCode && currentVersionCode > 0) return false
        if (seenBeforeVersionCode > 0) {
            return entry.versionCode > seenBeforeVersionCode && entry.versionCode <= currentVersionCode
        }
        val currentMatch = entries.firstOrNull { it.versionCode == currentVersionCode }
            ?: entries.firstOrNull()
        return entry == currentMatch
    }

    private fun stripInlineMarkdown(text: String): String =
        mdLink.replace(text, "$1")
            .replace(inlineMarks, "")
            .trim()
}
