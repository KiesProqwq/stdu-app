package top.kiespro.stdu.data.academic

import android.content.Context
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 成绩本地缓存（应用私有目录 JSON），支持离线查看已拉取成绩 */
class GradesCache(directory: File) {
    constructor(context: Context) : this(context.filesDir)

    private val file = File(directory, "grades_cache.json")
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun save(grades: CachedGrades) {
        writeAcademicCache(file, json.encodeToString(CachedGrades.serializer(), grades))
    }

    @Synchronized
    fun load(account: String? = null): CachedGrades? = runCatching {
        if (!file.exists()) return null
        val decoded = json.decodeFromString(CachedGrades.serializer(), file.readText())
        if (account != null && account.isNotBlank() && decoded.account.isNotBlank() && decoded.account != account) {
            null
        } else {
            decoded
        }
    }.getOrNull()

    @Synchronized
    fun clear() {
        try {
            file.delete()
        } catch (_: Exception) {
        }
    }
}

internal fun writeAcademicCache(file: File, text: String) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, "${file.name}.tmp")
    tmp.writeText(text)
    try {
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
