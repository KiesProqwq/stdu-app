package top.kiespro.stdu.data.campusnet

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Panabit RAAS 校园网认证与 UCenter 加密工具：
 * - 密钥固定为 UTF-8 16 字节 `Panabit@1024_key`（AES-128）；
 * - 填充规则与 CryptoJS `pad.ZeroPadding` 保持字节一致（长度为 16 的整数倍时不额外追加块）；
 * - `encryptV1`：Portal 登录接口，AES/ECB/NoPadding，输出小写 Hex；
 * - `encryptV2`：UCenter 登录接口，AES/CBC/NoPadding，输出 `v2:<ivHex>:<cipherHex>`。
 */
object PanabitCrypto {

    const val KEY: String = "Panabit@1024_key"
    private const val BLOCK_SIZE = 16
    private const val HEX_CHARS = "0123456789abcdef"

    private val keySpec = SecretKeySpec(KEY.toByteArray(Charsets.UTF_8), "AES")
    private val secureRandom = SecureRandom()

    fun randomIv(): ByteArray = ByteArray(BLOCK_SIZE).also { secureRandom.nextBytes(it) }

    internal fun zeroPad(input: ByteArray): ByteArray {
        val remainder = input.size % BLOCK_SIZE
        if (remainder == 0) return input
        val padded = ByteArray(input.size + (BLOCK_SIZE - remainder))
        System.arraycopy(input, 0, padded, 0, input.size)
        return padded
    }

    fun encryptV1(plain: String): String {
        val padded = zeroPad(plain.toByteArray(Charsets.UTF_8))
        if (padded.isEmpty()) return ""
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec)
        return toLowerHex(cipher.doFinal(padded))
    }

    fun encryptV2(plain: String, iv: ByteArray = randomIv()): String {
        require(iv.size == BLOCK_SIZE) { "AES-CBC IV must be $BLOCK_SIZE bytes" }
        val ivHex = toLowerHex(iv)
        val padded = zeroPad(plain.toByteArray(Charsets.UTF_8))
        if (padded.isEmpty()) return "v2:$ivHex:"
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(iv))
        val cipherHex = toLowerHex(cipher.doFinal(padded))
        return "v2:$ivHex:$cipherHex"
    }

    fun decryptV1(hex: String): String {
        val clean = hex.trim()
        if (clean.isEmpty()) return ""
        val bytes = fromHex(clean)
        require(bytes.size % BLOCK_SIZE == 0) { "Ciphertext length must be a multiple of $BLOCK_SIZE bytes" }
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec)
        return stripTrailingZeroBytes(cipher.doFinal(bytes))
    }

    fun decryptV2(payload: String): String {
        val parts = payload.trim().split(":")
        require(parts.size == 3 && parts[0] == "v2") { "Invalid v2 payload format" }
        val iv = fromHex(parts[1])
        require(iv.size == BLOCK_SIZE) { "AES-CBC IV must be $BLOCK_SIZE bytes" }
        if (parts[2].isEmpty()) return ""
        val bytes = fromHex(parts[2])
        require(bytes.size % BLOCK_SIZE == 0) { "Ciphertext length must be a multiple of $BLOCK_SIZE bytes" }
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec, IvParameterSpec(iv))
        return stripTrailingZeroBytes(cipher.doFinal(bytes))
    }

    private fun stripTrailingZeroBytes(decrypted: ByteArray): String {
        var end = decrypted.size
        while (end > 0 && decrypted[end - 1] == 0.toByte()) {
            end--
        }
        return String(decrypted, 0, end, Charsets.UTF_8)
    }

    internal fun toLowerHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    internal fun fromHex(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Hex string must have even length" }
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = hexNibble(hex[i * 2])
            val lo = hexNibble(hex[i * 2 + 1])
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun hexNibble(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'f' -> ch - 'a' + 10
        in 'A'..'F' -> ch - 'A' + 10
        else -> throw IllegalArgumentException("Invalid hex character: $ch")
    }
}
