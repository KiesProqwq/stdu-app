package top.kiespro.stdu.data.card

import android.content.Context
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import top.kiespro.stdu.data.local.Crypto
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 校园卡本地持久化：
 * 1. `campus_card_cache.json`：余额、消费趋势与最近流水缓存（外网人机校验或离线时回退展示）；
 * 2. `campus_card_identity.json`：按学号索引保存的门禁身份码固定模板（AES-GCM 加密落盘，退出登录清空）。
 */
class CampusCardStore(
    directory: File,
    private val encryptIdentity: ((String) -> String)? = null,
    private val decryptIdentity: ((String) -> String)? = null,
) {
    constructor(context: Context) : this(
        directory = context.filesDir,
        encryptIdentity = Crypto::encrypt,
        decryptIdentity = Crypto::decrypt,
    )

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
        try {
            cacheFile.delete()
        } catch (_: Exception) {
        }
        try {
            File(cacheFile.parentFile, "${cacheFile.name}.tmp").delete()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun saveIdentity(account: String, profile: CampusCardIdentityProfile) {
        val key = account.trim().ifBlank { profile.studentId.trim() }
        if (key.isBlank()) return
        val current = loadIdentityMap().toMutableMap()
        current[key] = profile
        writeAtomically(identityFile, encodeIdentityMap(current))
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
            deleteIdentityFiles()
            return
        }
        val current = loadIdentityMap().toMutableMap()
        current.remove(key)
        if (current.isEmpty()) {
            deleteIdentityFiles()
        } else {
            writeAtomically(identityFile, encodeIdentityMap(current))
        }
    }

    private fun deleteIdentityFiles() {
        try {
            identityFile.delete()
        } catch (_: Exception) {
        }
        try {
            File(identityFile.parentFile, "${identityFile.name}.tmp").delete()
        } catch (_: Exception) {
        }
    }

    private fun encodeIdentityMap(map: Map<String, CampusCardIdentityProfile>): String {
        val plain = json.encodeToString(identityMapSerializer, map)
        val encrypt = encryptIdentity ?: return plain
        return ENCRYPTED_PREFIX + encrypt(plain)
    }

    private fun loadIdentityMap(): Map<String, CampusCardIdentityProfile> {
        if (!identityFile.exists()) return emptyMap()
        val raw = runCatching { identityFile.readText() }.getOrNull()?.trim().orEmpty()
        if (raw.isEmpty()) return emptyMap()
        if (raw.startsWith(ENCRYPTED_PREFIX)) {
            val decrypt = decryptIdentity ?: return emptyMap()
            val plain = runCatching { decrypt(raw.removePrefix(ENCRYPTED_PREFIX)) }.getOrNull()
                ?: return emptyMap()
            return runCatching { json.decodeFromString(identityMapSerializer, plain) }
                .getOrDefault(emptyMap())
        }
        // 兼容旧版明文 JSON：读取后立即原地加密回写，老用户升级无需重新导入
        val legacy = runCatching { json.decodeFromString(identityMapSerializer, raw) }
            .getOrNull() ?: return emptyMap()
        if (encryptIdentity != null && legacy.isNotEmpty()) {
            try {
                writeAtomically(identityFile, encodeIdentityMap(legacy))
            } catch (_: Exception) {
            }
        }
        return legacy
    }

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

    companion object {
        internal const val ENCRYPTED_PREFIX = "ENC1:"
    }
}
