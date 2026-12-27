package top.kiespro.stdu.data.campusnet

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import top.kiespro.stdu.data.local.Crypto
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 校园网本地持久化存储：
 * - `campus_net_config.json`：配置、防锁定状态以及 Android Keystore 加密后的自定义密码与 UCenter 令牌；
 * - `campus_net_snapshot.json`：最近一次成功采集的状态、流量统计、在线设备与认证记录快照（不含密码与令牌）。
 */
class CampusNetStore(
    directory: File,
    private val encryptSecret: ((String) -> String)? = null,
    private val decryptSecret: ((String) -> String)? = null,
) {
    constructor(context: Context) : this(
        directory = context.filesDir,
        encryptSecret = Crypto::encrypt,
        decryptSecret = Crypto::decrypt,
    )

    @Serializable
    private data class StoredConfig(
        val customAccount: String = "",
        val customPasswordEnc: String = "",
        val gatewayBaseUrl: String = DEFAULT_GATEWAY_URL,
        val preferredProxyId: String = "",
        val lockedUntilMillis: Long = 0L,
        val needsCredentialConfirm: Boolean = false,
        val lockoutReason: String = "",
        val ucenterTokenEnc: String = "",
    )

    private val configFile = File(directory, "campus_net_config.json")
    private val snapshotFile = File(directory, "campus_net_snapshot.json")
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var memoryUcenterToken: String = ""

    @Synchronized
    fun loadConfig(): CampusNetConfig {
        val stored = readStoredConfigOrDefault()
        return CampusNetConfig(
            customAccount = stored.customAccount,
            hasCustomPassword = stored.customPasswordEnc.isNotBlank(),
            gatewayBaseUrl = normalizeGatewayUrl(stored.gatewayBaseUrl),
            preferredProxyId = stored.preferredProxyId,
            lockedUntilMillis = stored.lockedUntilMillis,
            needsCredentialConfirm = stored.needsCredentialConfirm,
            lockoutReason = stored.lockoutReason,
        )
    }

    @Synchronized
    fun saveConfig(config: CampusNetConfig) {
        val existing = readStoredConfigForWrite()
        val updated = existing.copy(
            customAccount = config.customAccount,
            gatewayBaseUrl = normalizeGatewayUrl(config.gatewayBaseUrl),
            preferredProxyId = config.preferredProxyId,
            lockedUntilMillis = config.lockedUntilMillis,
            needsCredentialConfirm = config.needsCredentialConfirm,
            lockoutReason = config.lockoutReason,
        )
        saveStoredConfig(updated)
    }

    @Synchronized
    fun loadCustomPassword(): String? {
        val enc = readStoredConfigOrDefault().customPasswordEnc
        if (enc.isBlank()) return null
        return decrypt(enc)?.takeIf { it.isNotBlank() }
    }

    @Synchronized
    fun saveCustomPassword(password: String) {
        val existing = readStoredConfigForWrite()
        val enc = if (password.isBlank()) "" else encrypt(password)
        saveStoredConfig(existing.copy(customPasswordEnc = enc))
    }

    @Synchronized
    fun clearCustomPassword() {
        val existing = readStoredConfigForWrite()
        if (existing.customPasswordEnc.isNotEmpty()) {
            saveStoredConfig(existing.copy(customPasswordEnc = ""))
        }
    }

    @Synchronized
    fun loadUcenterToken(): String {
        if (memoryUcenterToken.isNotBlank()) return memoryUcenterToken
        val enc = readStoredConfigOrDefault().ucenterTokenEnc
        if (enc.isBlank()) return ""
        val decoded = decrypt(enc).orEmpty()
        memoryUcenterToken = decoded
        return decoded
    }

    @Synchronized
    fun saveUcenterToken(token: String) {
        val clean = token.trim()
        val existing = readStoredConfigForWrite()
        val enc = if (clean.isEmpty()) "" else encrypt(clean)
        saveStoredConfig(existing.copy(ucenterTokenEnc = enc))
        memoryUcenterToken = clean
    }

    @Synchronized
    fun clearUcenterToken() {
        memoryUcenterToken = ""
        val existing = readStoredConfigForWrite()
        if (existing.ucenterTokenEnc.isNotEmpty()) {
            saveStoredConfig(existing.copy(ucenterTokenEnc = ""))
        }
    }

    @Synchronized
    fun loadSnapshot(): CampusNetSnapshot? = runCatching {
        if (!snapshotFile.exists()) return null
        json.decodeFromString(CampusNetSnapshot.serializer(), snapshotFile.readText())
    }.getOrNull()

    @Synchronized
    fun saveSnapshot(snapshot: CampusNetSnapshot) {
        writeAtomically(snapshotFile, json.encodeToString(CampusNetSnapshot.serializer(), snapshot))
    }

    @Synchronized
    fun clearSnapshot() {
        try {
            snapshotFile.delete()
        } catch (_: Exception) {
        }
        try {
            File(snapshotFile.parentFile, "${snapshotFile.name}.tmp").delete()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun clearAll() {
        memoryUcenterToken = ""
        try {
            configFile.delete()
        } catch (_: Exception) {
        }
        try {
            File(configFile.parentFile, "${configFile.name}.tmp").delete()
        } catch (_: Exception) {
        }
        clearSnapshot()
    }

    private fun readStoredConfigOrDefault(): StoredConfig = runCatching {
        if (!configFile.exists()) return StoredConfig()
        json.decodeFromString(StoredConfig.serializer(), configFile.readText())
    }.getOrDefault(StoredConfig())

    private fun readStoredConfigForWrite(): StoredConfig {
        if (!configFile.exists()) return StoredConfig()
        return try {
            json.decodeFromString(StoredConfig.serializer(), configFile.readText())
        } catch (e: Exception) {
            throw IllegalStateException("校园网配置文件读取失败，已保留原文件未覆盖", e)
        }
    }

    private fun saveStoredConfig(stored: StoredConfig) {
        writeAtomically(configFile, json.encodeToString(StoredConfig.serializer(), stored))
    }

    private fun encrypt(plain: String): String {
        val enc = encryptSecret ?: return plain
        val ciphertext = try {
            enc(plain)
        } catch (e: Exception) {
            throw IllegalStateException("校园网凭据加密失败，已保留原有配置", e)
        }
        check(ciphertext.isNotBlank()) { "校园网凭据加密结果为空，已保留原有配置" }
        return ENCRYPTED_PREFIX + ciphertext
    }

    private fun decrypt(encoded: String): String? {
        if (encoded.startsWith(ENCRYPTED_PREFIX)) {
            val dec = decryptSecret ?: return null
            return runCatching { dec(encoded.removePrefix(ENCRYPTED_PREFIX)) }.getOrNull()
        }
        return if (decryptSecret == null) encoded else null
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
