package top.kiespro.stdu.data.community

import java.security.MessageDigest
import java.util.UUID

/**
 * 生成稳定匿名社区标识：
 * - 优先对 Android 8+ 按应用签名隔离的 ANDROID_ID 加盐做单向 SHA-256 哈希取前 12 位 hex（stdu_xxxxxxxxxxxx），
 *   同一台手机卸载重装后保持一致，避免重复计数且绝不上传原始设备 ID；
 * - 无法获取有效 ANDROID_ID 时自动退回随机 UUID。
 */
object CommunityIdGenerator {
    private const val SALT = "stdu-campus-community-v1:"
    private val INVALID_ANDROID_IDS = setOf("9774d56d682e549c", "0000000000000000")
    private val VALID_USER_ID = Regex("^[a-zA-Z0-9_-]{8,64}$")

    fun isValidUserId(id: String): Boolean = VALID_USER_ID.matches(id)

    fun fromAndroidId(rawAndroidId: String?): String? {
        val clean = rawAndroidId?.trim()?.lowercase().orEmpty()
        if (clean.length < 8 || clean in INVALID_ANDROID_IDS) return null
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((SALT + clean).toByteArray(Charsets.UTF_8))
        val hex = buildString(12) {
            for (i in 0 until 6) {
                val b = digest[i].toInt() and 0xFF
                append("0123456789abcdef"[b ushr 4])
                append("0123456789abcdef"[b and 0x0F])
            }
        }
        return "stdu_$hex"
    }

    fun randomFallback(): String =
        "stdu_" + UUID.randomUUID().toString().replace("-", "").take(12)
}
