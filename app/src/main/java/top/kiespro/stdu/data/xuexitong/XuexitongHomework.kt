package top.kiespro.stdu.data.xuexitong

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.*

/** 学习通拒绝访问（缺签名参数或无权限查看该课程）。 */
class XuexitongDeniedException(message: String) : IOException(message)

/** 一门课在学习通「我的课程」中的身份。 */
@Serializable
data class XuexitongCourse(
    val courseId: String,
    val clazzId: String,
    val cpi: String = "",
    val name: String = "",
    val pageUrl: String = "",
) {
    val isUsable: Boolean get() = courseId.isNotBlank() && clazzId.isNotBlank()
}

/** 课程老版页面中的隐藏域，用于拼接作业列表签名 URL。 */
data class CourseContext(
    val courseId: String,
    val clazzId: String,
    val cpi: String,
    val t: String,
    /** 课程页 #enc，拼成 &stuenc=（不是 #oldenc）。 */
    val enc: String,
    /** 课程页 #workEnc，拼成作业列表的 &enc=。 */
    val workEnc: String = "",
    /** 课程页 #openc，后续扩展考试/章节链路可用。 */
    val openc: String = "",
) {
    val isUsable: Boolean get() = courseId.isNotBlank() && clazzId.isNotBlank()
}

/** 作业提交/批阅状态（从学习通作业列表原文归一）。 */
@Serializable
enum class HomeworkStatus(val label: String) {
    NOT_SUBMITTED("未交"),
    SUBMITTED("已交"),
    GRADING("待批阅"),
    GRADED("已批阅"),
    EXPIRED("已过期"),
    UNKNOWN("未知");

    /** 只有明确为「未交/未提交/未完成」才算待办。 */
    val isPending: Boolean get() = this == NOT_SUBMITTED

    /** 已交、待批阅、已批阅均视为已完成。 */
    val isCompleted: Boolean get() = this == SUBMITTED || this == GRADING || this == GRADED
}

/** 课程作业列表中的一条作业。 */
@Serializable
data class XuexitongHomeworkItem(
    val id: String,
    val courseId: String,
    val clazzId: String,
    val courseName: String,
    val title: String,
    val status: HomeworkStatus,
    val statusText: String = "",
    val url: String = "",
    val deadline: String = "",
    val deadlineMillis: Long? = null,
) {
    val isPending: Boolean get() = status.isPending
}

/** 一次全量课程作业抓取结果。 */
data class HomeworkFetchResult(
    val courses: List<XuexitongCourse> = emptyList(),
    val items: List<XuexitongHomeworkItem> = emptyList(),
    val failures: List<String> = emptyList(),
) {
    val pendingCount: Int get() = items.count { it.isPending }
}

/**
 * 超星 HTML 字节解码与结构解析。
 *
 * 1. 超星页面响应头/meta 常把 UTF-8 错标成 GBK（或反之），因此先严格 UTF-8 解码，
 *    失败后再回退到 GB18030/GBK，最后才宽松 UTF-8。
 * 2. 解析按语义特征与容错退化进行，避免脆弱的固定 DOM 路径。
 */
object XuexitongHtmlParser {

    private val ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
    private val DENIAL_MARKERS = listOf("无权限的操作", "无效的用户")
    private val LOGIN_MARKERS = listOf("passport2.chaoxing.com/fanyalogin", "fanyalogin", "<title>用户登录</title>")

    private val COURSE_ANCHOR_RE = Regex(
        """<a\b[^>]*stucoursemiddle[^>]*>[\s\S]{0,600}?</a>""",
        RegexOption.IGNORE_CASE,
    )
    private val HREF_RE = Regex("""href\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
    private val TITLE_ATTR_RE = Regex("""title\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
    private val INPUT_TAG_RE = Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val INPUT_KEY_RE = Regex("""(?:id|name)\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
    private val INPUT_VAL_RE = Regex("""value\s*=\s*['"]([^'"]*)['"]""", RegexOption.IGNORE_CASE)

    private val NULL_DATA_RE = Regex(
        """class\s*=\s*['"][^'"]*null-data[^'"]*['"][^>]*>([\s\S]{0,200}?)</div>""",
        RegexOption.IGNORE_CASE,
    )
    private val LI_BLOCK_RE = Regex("""<li\b[\s\S]*?(?=<li\b|</ul>|$)""", RegexOption.IGNORE_CASE)
    private val TR_BLOCK_RE = Regex("""<tr\b[\s\S]*?</tr>""", RegexOption.IGNORE_CASE)
    private val DATA_URL_RE = Regex("""\bdata\s*=\s*['"]((?:https?:)?//[^'"]+|/[^'"]+)['"]""", RegexOption.IGNORE_CASE)
    private val ANCHOR_HREF_RE = Regex("""<a\b[^>]*href\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
    private val TITLED_ELEMENT_RE = Regex(
        """<[a-z0-9]+\b[^>]*class\s*=\s*['"][^'"]*(?:overhidden|overHidden|title)[^'"]*['"][^>]*>([\s\S]*?)</""",
        RegexOption.IGNORE_CASE,
    )
    private val ANCHOR_TEXT_RE = Regex("""<a\b[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
    private val STATUS_P_RE = Regex(
        """<p\b[^>]*class\s*=\s*['"][^'"]*\bstatus\b[^'"]*['"][^>]*>([\s\S]{0,60}?)</""",
        RegexOption.IGNORE_CASE,
    )
    private val STATUS_BG_RE = Regex(
        """class\s*=\s*['"][^'"]*statusbg[^'"]*['"][^>]*>([\s\S]{0,60}?)</""",
        RegexOption.IGNORE_CASE,
    )
    private val DEADLINE_RE = Regex("""\d{4}-\d{1,2}-\d{1,2}(?:\s+\d{1,2}:\d{1,2}(?::\d{1,2})?)?""")
    private val TAG_RE = Regex("""<[^>]*>""")
    private val WHITESPACE_RE = Regex("""\s+""")

    private val STATUS_WORDS = listOf(
        "未提交",
        "待提交",
        "未交",
        "未完成",
        "待批阅",
        "待评分",
        "批阅中",
        "已提交",
        "已交",
        "已完成",
        "已批阅",
        "已评分",
        "已通过",
        "已过期",
        "已逾期",
        "已截止",
        "已结束",
    )

    private val GBK_ALIASES = setOf("gbk", "gb2312", "gb18030", "cp936", "x-gbk")

    /** 嗅探解码：先严格 UTF-8，再回退 GB18030/GBK，最后宽松 UTF-8。 */
    fun decodeHtmlBytes(bytes: ByteArray, declaredCharset: String? = null): String {
        if (bytes.isEmpty()) return ""
        try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            // 非合法 UTF-8，尝试 GB18030/GBK
        }
        val declared = declaredCharset?.trim()?.lowercase().orEmpty()
        if (declared.isEmpty() || declared in GBK_ALIASES) {
            try {
                return String(bytes, Charset.forName("GB18030"))
            } catch (_: Exception) {
            }
        } else {
            try {
                return String(bytes, Charset.forName(declared))
            } catch (_: Exception) {
            }
        }
        return String(bytes, StandardCharsets.UTF_8)
    }

    /** 检测是否被学习通打回了登录页。 */
    fun looksLikeLoginPage(html: String, finalHost: String = ""): Boolean {
        if (finalHost.contains("passport2", ignoreCase = true)) return true
        return LOGIN_MARKERS.any { html.contains(it, ignoreCase = true) }
    }

    /** 解析「我的课程」页面（courselistdata 或 stuendcourselist）。 */
    fun parseCourseList(html: String, baseOrigin: String = "https://mooc1.chaoxing.com"): List<XuexitongCourse> {
        val byKey = LinkedHashMap<String, XuexitongCourse>()
        for (match in COURSE_ANCHOR_RE.findAll(html)) {
            val block = match.value
            val rawHref = HREF_RE.find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (rawHref.isEmpty()) continue
            val resolvedHref = resolveUrl(rawHref, baseOrigin)
            val parsedUrl = resolvedHref.toHttpUrlOrNull() ?: continue

            val courseId = parsedUrl.queryParameter("courseid")
                ?: parsedUrl.queryParameter("courseId")
                ?: ""
            val clazzId = parsedUrl.queryParameter("clazzid")
                ?: parsedUrl.queryParameter("clazzId")
                ?: ""
            val cpi = parsedUrl.queryParameter("cpi") ?: ""
            if (courseId.isBlank()) continue

            val name = TITLE_ATTR_RE.find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                .ifBlank { stripTags(block) }

            val key = "$courseId/$clazzId"
            val existing = byKey[key]
            if (existing != null && existing.name.isNotBlank()) continue
            byKey[key] = XuexitongCourse(
                courseId = courseId,
                clazzId = clazzId,
                cpi = cpi,
                name = name,
                pageUrl = resolvedHref,
            )
        }
        return byKey.values.toList()
    }

    /** 去掉 ismooc2=1，让学习通返回包含隐藏域的老版课程页。 */
    fun normalizeCoursePageUrl(pageUrl: String): String {
        val parsed = pageUrl.toHttpUrlOrNull() ?: return pageUrl
        if (parsed.queryParameter("ismooc2") == null) return pageUrl
        return parsed.newBuilder()
            .removeAllQueryParameters("ismooc2")
            .build()
            .toString()
    }

    /** 收集页面中所有 <input> 的 id/name -> value（键统一小写）。 */
    fun parseInputValues(html: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (match in INPUT_TAG_RE.findAll(html)) {
            val tag = match.value
            val key = INPUT_KEY_RE.find(tag)?.groupValues?.getOrNull(1)?.lowercase() ?: continue
            val value = INPUT_VAL_RE.find(tag)?.groupValues?.getOrNull(1) ?: ""
            out.putIfAbsent(key, value)
        }
        return out
    }

    /** 从课程页隐藏域或内联脚本中提取作业签名上下文。 */
    fun parseCourseContext(html: String): CourseContext? {
        val values = parseInputValues(html)
        fun fromScript(id: String): String {
            val re = Regex("""$id["']?\s*[:=]\s*["']?([A-Za-z0-9_-]{3,})""", RegexOption.IGNORE_CASE)
            return re.find(html)?.groupValues?.getOrNull(1).orEmpty()
        }

        fun read(id: String): String {
            val fromInput = values[id.lowercase()].orEmpty()
            return fromInput.ifBlank { fromScript(id) }
        }

        val ctx = CourseContext(
            courseId = read("courseid"),
            clazzId = read("clazzid"),
            cpi = read("cpi"),
            t = read("t"),
            enc = read("enc"),
            workEnc = read("workenc"),
            openc = read("openc"),
        )
        return ctx.takeIf { it.isUsable }
    }

    /**
     * 拼装单课作业列表 URL。
     * 关键：enc 取 #workEnc，stuenc 取 #enc（不是 #oldenc）。
     */
    fun buildWorkListUrl(
        ctx: CourseContext,
        baseUrl: String = "https://mooc1.chaoxing.com/mooc2/work/list",
        useStuenc: Boolean = true,
    ): String {
        val builder = baseUrl.toHttpUrlOrNull()?.newBuilder()
            ?: error("无效的作业列表地址：$baseUrl")
        builder.addQueryParameter("courseId", ctx.courseId)
        builder.addQueryParameter("classId", ctx.clazzId)
        builder.addQueryParameter("cpi", ctx.cpi)
        builder.addQueryParameter("ut", "s")
        if (ctx.workEnc.isNotBlank()) builder.addQueryParameter("enc", ctx.workEnc)
        if (ctx.t.isNotBlank()) builder.addQueryParameter("t", ctx.t)
        if (useStuenc && ctx.enc.isNotBlank()) builder.addQueryParameter("stuenc", ctx.enc)
        return builder.build().toString()
    }

    /** 解析单门课的作业列表 HTML。 */
    fun parseWorkList(
        html: String,
        course: XuexitongCourse,
        baseOrigin: String = "https://mooc1.chaoxing.com",
    ): List<XuexitongHomeworkItem> {
        if (looksLikeLoginPage(html)) {
            throw XuexitongSessionExpired("学习通登录已失效，请重新登录")
        }
        for (marker in DENIAL_MARKERS) {
            if (html.contains(marker)) {
                throw XuexitongDeniedException("${course.name.ifBlank { course.courseId }}：$marker")
            }
        }
        if (html.isBlank()) return emptyList()

        if (isNullDataPage(html) && !html.contains("/work/task", ignoreCase = true)) {
            return emptyList()
        }

        val blocks = splitWorkBlocks(html)
        val items = mutableListOf<XuexitongHomeworkItem>()
        val seen = HashSet<String>()

        for (block in blocks) {
            val rawUrl = pickWorkUrl(block)
            if (rawUrl.isBlank()) continue
            val resolvedUrl = resolveUrl(rawUrl, baseOrigin)

            val title = pickWorkTitle(block)
            if (title.isBlank() || title.length > 200) continue
            if (!seen.add("$title|$resolvedUrl")) continue

            val plainText = stripTags(block)
            val statusText = pickStatusText(pickStatusBadge(block), plainText)
            val deadline = pickDeadline(plainText)
            val id = stableHomeworkId(course, title, resolvedUrl)

            items += XuexitongHomeworkItem(
                id = id,
                courseId = course.courseId,
                clazzId = course.clazzId,
                courseName = course.name,
                title = title,
                status = parseHomeworkStatus(statusText),
                statusText = statusText,
                url = resolvedUrl,
                deadline = deadline,
                deadlineMillis = parseDeadlineMillis(deadline),
            )
        }
        return items
    }

    /** 将学习通中文状态归一成枚举；先判「未交」再判「已交」。 */
    fun parseHomeworkStatus(text: String): HomeworkStatus {
        val t = text.trim()
        if (t.isEmpty()) return HomeworkStatus.UNKNOWN
        if (t.contains("未交") || t.contains("待提交") || t.contains("未提交") || t.contains("未完成")) {
            return HomeworkStatus.NOT_SUBMITTED
        }
        if (t.contains("待批阅") || t.contains("待评分") || t.contains("批阅中")) {
            return HomeworkStatus.GRADING
        }
        if (t.contains("已交") || t.contains("已提交") || t.contains("已完成")) {
            return HomeworkStatus.SUBMITTED
        }
        if (t.contains("已批阅") || t.contains("已评分") || t.contains("已通过")) {
            return HomeworkStatus.GRADED
        }
        if (t.contains("过期") || t.contains("逾期") || t.contains("截止") || t.contains("已结束")) {
            return HomeworkStatus.EXPIRED
        }
        return HomeworkStatus.UNKNOWN
    }

    internal fun parseDeadlineMillis(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val patterns = listOf(
            "yyyy-M-d H:mm:ss",
            "yyyy-M-d H:mm",
        )
        for (p in patterns) {
            runCatching {
                LocalDateTime.parse(text, DateTimeFormatter.ofPattern(p, Locale.CHINA))
                    .atZone(ZONE).toInstant().toEpochMilli()
            }.getOrNull()?.let { return it }
        }
        return runCatching {
            LocalDate.parse(text, DateTimeFormatter.ofPattern("yyyy-M-d", Locale.CHINA))
                .atTime(23, 59)
                .atZone(ZONE).toInstant().toEpochMilli()
        }.getOrNull()
    }

    private fun isNullDataPage(html: String): Boolean {
        val m = NULL_DATA_RE.find(html) ?: return false
        val text = stripTags(m.groupValues[1])
        return text.contains("暂无") || text.isEmpty()
    }

    private fun splitWorkBlocks(html: String): List<String> {
        val idx = html.indexOf("task-list")
        val scope = if (idx < 0) html else html.substring(idx)

        val byLi = LI_BLOCK_RE.findAll(scope).map { it.value }.toList()
        if (byLi.any { pickWorkUrl(it).isNotBlank() }) return byLi

        val byTr = TR_BLOCK_RE.findAll(scope).map { it.value }.toList()
        if (byTr.any { pickWorkUrl(it).isNotBlank() }) return byTr

        return listOf(scope)
    }

    private fun pickWorkUrl(block: String): String {
        val dataUrl = DATA_URL_RE.find(block)?.groupValues?.getOrNull(1).orEmpty()
        if (dataUrl.isNotBlank()) {
            val lower = dataUrl.lowercase()
            if (lower.contains("/work/") || lower.contains("work?")) return dataUrl
        }
        var first = ""
        for (m in ANCHOR_HREF_RE.findAll(block)) {
            val href = m.groupValues[1].trim()
            if (href.isEmpty() || href.startsWith("javascript", ignoreCase = true) || href.startsWith("#")) {
                continue
            }
            val lower = href.lowercase()
            if (lower.contains("work") || lower.contains("homework")) return href
            if (first.isEmpty()) first = href
        }
        return first
    }

    private fun pickWorkTitle(block: String): String {
        val titled = TITLED_ELEMENT_RE.find(block)?.groupValues?.getOrNull(1)?.let(::stripTags).orEmpty()
        if (titled.isNotBlank() && titled.length <= 200) return titled
        val anchor = ANCHOR_TEXT_RE.find(block)?.groupValues?.getOrNull(1)?.let(::stripTags).orEmpty()
        if (anchor.isNotBlank() && anchor.length <= 200) return anchor
        return ""
    }

    private fun pickStatusBadge(block: String): String {
        val p = STATUS_P_RE.find(block)?.groupValues?.getOrNull(1)?.let(::stripTags).orEmpty()
        if (p.isNotBlank()) return p
        return STATUS_BG_RE.find(block)?.groupValues?.getOrNull(1)?.let(::stripTags).orEmpty()
    }

    private fun pickStatusText(badge: String, text: String): String {
        for (word in STATUS_WORDS) {
            if (badge.contains(word)) return word
        }
        for (word in STATUS_WORDS) {
            if (text.contains(word)) return word
        }
        return ""
    }

    private fun pickDeadline(text: String): String =
        DEADLINE_RE.find(text)?.value.orEmpty()

    private fun stableHomeworkId(course: XuexitongCourse, title: String, url: String): String {
        val parsed = url.toHttpUrlOrNull()
        val ref = parsed?.queryParameter("taskrefId")
            ?: parsed?.queryParameter("workId")
            ?: parsed?.queryParameter("workid")
            ?: parsed?.queryParameter("courseWorkId")
        if (!ref.isNullOrBlank()) return "${course.courseId}:$ref"
        return "${course.courseId}:${course.clazzId}:${title.trim()}"
    }

    private fun resolveUrl(raw: String, baseOrigin: String): String {
        val clean = raw.replace("&amp;", "&").trim()
        return when {
            clean.startsWith("http://", ignoreCase = true) ||
                clean.startsWith("https://", ignoreCase = true) -> clean
            clean.startsWith("//") -> "https:$clean"
            clean.startsWith("/") -> baseOrigin.trimEnd('/') + clean
            else -> baseOrigin.trimEnd('/') + "/" + clean
        }
    }

    private fun stripTags(html: String): String = html
        .replace(TAG_RE, " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace(WHITESPACE_RE, " ")
        .trim()
}
