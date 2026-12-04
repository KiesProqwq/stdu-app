package top.kiespro.stdu.data.local

import android.content.Context
import kotlinx.serialization.json.Json
import top.kiespro.stdu.data.model.CachedLibraryStats
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 门户图书馆借阅统计本地缓存（支持外网人机校验拦截时回退展示上次数据） */
class LibraryStatsCache(directory: File) {
    constructor(context: Context) : this(context.filesDir)

    private val file = File(directory, "library_stats_cache.json")
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun save(cached: CachedLibraryStats) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(CachedLibraryStats.serializer(), cached))
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Synchronized
    fun load(account: String? = null): CachedLibraryStats? = runCatching {
        if (!file.exists()) return null
        val decoded = json.decodeFromString(CachedLibraryStats.serializer(), file.readText())
        if (account != null && account.isNotBlank() && decoded.account.isNotBlank() && decoded.account != account) {
            null
        } else {
            decoded
        }
    }.getOrNull()

    @Synchronized
    fun clear() {
        runCatching { file.delete() }
    }
}
