package top.kiespro.stdu.data

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import top.kiespro.stdu.data.model.CampusCardIdentityProfile
import java.nio.charset.Charset
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 随行校园门禁二维码编解码器。
 *
 * 编码规则（由实测样本验证）：
 * 1. 明文：`zz8|<学号>|<yyyyMMddHHmmss>|<卡账号>|<flag1>|<物理卡号>|<flag2>|<姓名>|`
 * 2. GBK 编码为字节数组
 * 3. 每字节与 0x16 异或后转为两位大写十六进制
 * 4. 拼接前缀 `zj`
 */
object CampusCardQrCodec {
    private const val PREFIX_WIRE = "zj"
    private const val XOR_KEY = 0x16
    private val GBK: Charset = Charset.forName("GBK")
    private val TS_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    data class DecodedIdentityQr(
        val prefix: String,
        val studentId: String,
        val timestamp: String,
        val cardAccount: String,
        val flag1: String,
        val cardPhyId: String,
        val flag2: String,
        val name: String,
    ) {
        fun toProfile(
            schoolName: String = "铁道大学",
            clockOffsetSeconds: Long = 0L,
            importedAt: Long = System.currentTimeMillis(),
        ): CampusCardIdentityProfile = CampusCardIdentityProfile(
            studentId = studentId,
            name = name,
            cardAccount = cardAccount,
            cardPhyId = cardPhyId,
            flag1 = flag1,
            flag2 = flag2,
            prefix = prefix,
            schoolName = schoolName,
            clockOffsetSeconds = clockOffsetSeconds,
            importedAt = importedAt,
        )
    }

    /** 将门禁身份码原始扫码文本解码为结构化字段；非随行校园门禁码返回 null。 */
    fun decode(raw: String): DecodedIdentityQr? {
        val trimmed = raw.trim()
        if (trimmed.length < PREFIX_WIRE.length + 16) return null
        if (!trimmed.startsWith(PREFIX_WIRE, ignoreCase = true)) return null
        val hex = trimmed.substring(PREFIX_WIRE.length)
        if (hex.length % 2 != 0) return null

        val bytes = ByteArray(hex.length / 2)
        for (i in bytes.indices) {
            val hi = hexDigit(hex[i * 2])
            val lo = hexDigit(hex[i * 2 + 1])
            if (hi < 0 || lo < 0) return null
            val b = (hi shl 4) or lo
            bytes[i] = (b xor XOR_KEY).toByte()
        }

        val plain = runCatching { String(bytes, GBK) }.getOrNull() ?: return null
        val parts = plain.split("|")
        if (parts.size < 8) return null
        val prefix = parts[0].trim()
        val studentId = parts[1].trim()
        val timestamp = parts[2].trim()
        val cardAccount = parts[3].trim()
        val flag1 = parts[4].trim()
        val cardPhyId = parts[5].trim()
        val flag2 = parts[6].trim()
        val name = parts[7].trim()

        if (prefix.isBlank() || studentId.isBlank() || cardAccount.isBlank() || cardPhyId.isBlank() || name.isBlank()) {
            return null
        }
        return DecodedIdentityQr(
            prefix = prefix,
            studentId = studentId,
            timestamp = timestamp,
            cardAccount = cardAccount,
            flag1 = flag1.ifBlank { "1" },
            cardPhyId = cardPhyId,
            flag2 = flag2.ifBlank { "0" },
            name = name,
        )
    }

    /** 按指定时间（默认当前时间 + 偏移量）离线编码出随行校园门禁二维码文本。 */
    fun encode(
        profile: CampusCardIdentityProfile,
        now: LocalDateTime = LocalDateTime.now(),
    ): String {
        val effectiveTime = if (profile.clockOffsetSeconds != 0L) {
            now.plusSeconds(profile.clockOffsetSeconds)
        } else {
            now
        }
        val ts = effectiveTime.format(TS_FORMATTER)
        val plain = buildString {
            append(profile.prefix.ifBlank { "zz8" }).append('|')
            append(profile.studentId.trim()).append('|')
            append(ts).append('|')
            append(profile.cardAccount.trim()).append('|')
            append(profile.flag1.ifBlank { "1" }).append('|')
            append(profile.cardPhyId.trim()).append('|')
            append(profile.flag2.ifBlank { "0" }).append('|')
            append(profile.name.trim()).append('|')
        }
        val gbkBytes = plain.toByteArray(GBK)
        val out = StringBuilder(PREFIX_WIRE.length + gbkBytes.size * 2)
        out.append(PREFIX_WIRE)
        for (b in gbkBytes) {
            val v = (b.toInt() and 0xFF) xor XOR_KEY
            out.append(HEX_UPPER[(v ushr 4) and 0x0F])
            out.append(HEX_UPPER[v and 0x0F])
        }
        return out.toString()
    }

    /** 将门禁二维码字符串渲染为高对比度黑白位图。 */
    fun renderQrBitmap(text: String, sizePx: Int = 720): Bitmap {
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "ISO-8859-1",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                pixels[rowOffset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private val HEX_UPPER = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'A', 'B', 'C', 'D', 'E', 'F',
    )
}
