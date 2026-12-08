package top.kiespro.stdu.data.local

import android.content.Context
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import top.kiespro.stdu.data.model.CachedCampusCard
import top.kiespro.stdu.data.model.CampusCardIdentityProfile
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 校园卡本地持久化：
 * 1. `campus_card_cache.json`：余额、消费趋势与最近流水缓存（外网人机校验或离线时回退展示）；
 * 2. `campus_card_identity.json`：按学号索引保存的门禁身份码固定模板（一次导入，永久离线出码）。
 */
class CampusCardStore(directory: File) {
    constructor(context: Context) : this(context.filesDir)

    private val cacheFile = File(directory, "campus_card_cache.json")
    private val identityFile = File(directory, "campus_card_identity.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val identityMapSerializer = MapSerializer(String.serializer(), CampusCardIdentityProfile.serializer())

    @Synchronized
    fun saveCache(cached: CachedCampusCard) {
        writeAtomically(cacheFile, json.encodeToString(CachedCampusCard.serializer(), cached))
    }

    @Synchronized
    fun loadCache(account: String? = null): CachedCampusCard? = runCatching {
        if (!cacheFile.exists()) return null
        val decoded = json.decodeFromString(CachedCampusCard.serializer(), cacheFile.readText())
        if (account != null && account.isNotBlank() && decoded.account.isNotBlank() && decoded.account != account) {
            null
        } else {
            decoded
        }
    }.getOrNull()

    @Synchronized
    fun clearCache() {
        runCatching { cacheFile.delete() }
    }

    @Synchronized
    fun saveIdentity(account: String, profile: CampusCardIdentityProfile) {
        val key = account.trim().ifBlank { profile.studentId.trim() }
        if (key.isBlank()) return
        val current = loadIdentityMap().toMutableMap()
        current[key] = profile
        writeAtomically(identityFile, json.encodeToString(identityMapSerializer, current))
    }

    @Synchronized
    fun loadIdentity(account: String? = null): CampusCardIdentityProfile? {
        val map = loadIdentityMap()
        if (map.isEmpty()) return null
        val key = account?.trim().orEmpty()
        if (key.isNotBlank()) {
            return map[key] ?: map.values.firstOrNull { it.studentId == key }
        }
        return map.values.maxByOrNull { it.importedAt }
    }

    @Synchronized
    fun clearIdentity(account: String? = null) {
        val key = account?.trim().orEmpty()
        if (key.isBlank()) {
            runCatching { identityFile.delete() }
            return
        }
        val current = loadIdentityMap().toMutableMap()
        current.remove(key)
        if (current.isEmpty()) {
            runCatching { identityFile.delete() }
        } else {
            writeAtomically(identityFile, json.encodeToString(identityMapSerializer, current))
        }
    }

    private fun loadIdentityMap(): Map<String, CampusCardIdentityProfile> = runCatching {
        if (!identityFile.exists()) return emptyMap()
        json.decodeFromString(identityMapSerializer, identityFile.readText())
    }.getOrDefault(emptyMap())

    private fun writeAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
