package top.kiespro.stdu.data.water

import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Pulls cookies from the patched Tmall Campus process over loopback socket. */
object CookiePuller {
    private const val PORT = 42741
    private const val TOKEN = "fktm-cookie-pull-v1"

    fun pull(): Map<String, String>? = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 2000)
            s.soTimeout = 2000
            val out = s.getOutputStream()
            out.write((TOKEN + "\n").toByteArray())
            out.flush()
            val line = s.getInputStream().bufferedReader().readLine()?.trim().orEmpty()
            if (!line.startsWith("{")) return@runCatching null
            val cookies = WaterSessionImport.parseCookieJson(line) ?: return@runCatching null
            if (cookies["cookie2"].isNullOrBlank()) null else cookies
        }
    }.getOrNull()
}

/** Parses and formats Tmall Campus `.confong.cn` session cookies (loopback sync or manual paste). */
object WaterSessionImport {

    fun accountId(jar: Map<String, String>): String =
        jar["munb"]?.takeIf { it.isNotBlank() }
            ?: jar["unb"]?.takeIf { it.isNotBlank() }
            ?: jar["cookie2"]?.takeIf { it.isNotBlank() }?.let { "tmxy_${it.take(8)}" }
            ?: ""

    fun maskAccount(id: String): String = when {
        id.isBlank() -> ""
        id.length <= 6 -> id
        else -> id.take(4) + "***" + id.takeLast(3)
    }

    /** Parse both `{"cookies":{...}}` envelope and flat `{"cookie2":"..."}` JSON. */
    fun parseCookieJson(raw: String): Map<String, String>? {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val cookieObj = obj.optJSONObject("cookies") ?: obj
        val cookies = LinkedHashMap<String, String>()
        cookieObj.keys().forEach { k ->
            val v = runCatching { cookieObj.optString(k) }.getOrNull().orEmpty()
            if (k.isNotBlank() && v.isNotBlank() && !v.startsWith("[") && !v.startsWith("{")) {
                cookies[k] = v
            }
        }
        return cookies.takeIf { it.isNotEmpty() }
    }

    /**
     * Parse manually pasted session text:
     * 1. JSON (`{"cookies":{...}}` or `{"cookie2":"..."}`)
     * 2. Cookie header (`cookie2=xxx; unb=yyy`)
     * 3. Bare `cookie2` token string
     */
    fun parseManualCookies(raw: String): Map<String, String>? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        if (text.startsWith("{")) {
            val jar = parseCookieJson(text) ?: return null
            return jar.takeIf { !it["cookie2"].isNullOrBlank() }
        }
        if (text.contains('=')) {
            val jar = LinkedHashMap<String, String>()
            text.removePrefix("Cookie:").removePrefix("cookie:").split(';').forEach { part ->
                val p = part.trim()
                val eq = p.indexOf('=')
                if (eq > 0) {
                    val k = p.substring(0, eq).trim()
                    val v = p.substring(eq + 1).trim()
                    if (k.isNotBlank() && v.isNotBlank()) jar[k] = v
                }
            }
            return jar.takeIf { !it["cookie2"].isNullOrBlank() }
        }
        return if (text.length >= 16 && !text.any(Char::isWhitespace)) {
            linkedMapOf("cookie2" to text)
        } else null
    }
}
