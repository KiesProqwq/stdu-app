package top.kiespro.stdu.data.academic

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class CachedExams(val account: String, val fetchedAt: Long, val items: List<ExamItem>)

/** 每学期独立保存，包括教务已确认的空列表。切换账号时不复用上一人的考试安排。 */
class ExamCache(directory: File) {
    private val terms = File(directory, "exam_terms")
    private val json = Json { ignoreUnknownKeys = true }

    private fun file(term: TermSpec) = File(terms, "${term.xnm}_${term.term}.json")

    @Synchronized
    fun load(account: String, term: TermSpec): CachedExams? {
        val file = file(term)
        if (account.isBlank() || !file.exists()) return null
        return runCatching { json.decodeFromString(CachedExams.serializer(), file.readText()) }
            .getOrNull()?.takeIf { it.account == account }
    }

    @Synchronized
    fun save(term: TermSpec, exams: CachedExams) {
        require(exams.account.isNotBlank())
        writeAcademicCache(file(term), json.encodeToString(CachedExams.serializer(), exams))
    }

    @Synchronized
    fun clear() {
        terms.deleteRecursively()
    }
}
