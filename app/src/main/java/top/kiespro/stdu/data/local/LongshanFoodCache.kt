package top.kiespro.stdu.data.local

import android.content.Context
import kotlinx.serialization.json.Json
import top.kiespro.stdu.data.food.CachedLongshanFood
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 龙山校区随机吃什么商户本地缓存（实时抓取失败时回退展示上次缓存） */
class LongshanFoodCache(directory: File) {
    constructor(context: Context) : this(context.filesDir)

    private val file = File(directory, "longshan_food_cache.json")
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun save(cached: CachedLongshanFood) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(CachedLongshanFood.serializer(), cached))
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Synchronized
    fun load(): CachedLongshanFood? = runCatching {
        if (!file.exists()) return null
        json.decodeFromString(CachedLongshanFood.serializer(), file.readText())
    }.getOrNull()

    @Synchronized
    fun clear() {
        runCatching { file.delete() }
    }
}
