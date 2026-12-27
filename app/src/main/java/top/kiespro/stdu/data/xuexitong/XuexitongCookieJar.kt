package top.kiespro.stdu.data.xuexitong

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject

/**
 * 跨子域持久化 CookieJar。
 *
 * 学习通登录发生在 passport2.chaoxing.com，通知接口在 notice.chaoxing.com，
 * OkHttp 默认不保存 Cookie，因此必须保留 domain/path/expiry 并在请求时匹配。
 */
class XuexitongCookieJar(
    initialJson: String = "",
    private val onPersist: (String) -> Unit = {},
) : CookieJar {

    private val cookies = mutableListOf<Cookie>()

    init {
        load(initialJson)
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        cookies.removeAll { it.expiresAt < now }
        return cookies.filter { it.matches(url) }
    }

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        cookies.forEach { incoming ->
            this.cookies.removeAll {
                it.name == incoming.name && it.domain == incoming.domain && it.path == incoming.path
            }
            this.cookies.add(incoming)
        }
        onPersist(dump())
    }

    @Synchronized
    fun dump(): String {
        val array = JSONArray()
        cookies.forEach { cookie ->
            array.put(
                JSONObject()
                    .put("name", cookie.name)
                    .put("value", cookie.value)
                    .put("domain", cookie.domain)
                    .put("path", cookie.path)
                    .put("expiresAt", cookie.expiresAt)
                    .put("secure", cookie.secure)
                    .put("httpOnly", cookie.httpOnly)
                    .put("hostOnly", cookie.hostOnly)
            )
        }
        return array.toString()
    }

    @Synchronized
    fun load(json: String) {
        cookies.clear()
        if (json.isBlank()) return
        try {
            val array = JSONArray(json)
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val name = item.optString("name")
                val value = item.optString("value")
                val domain = item.optString("domain")
                if (name.isBlank() || domain.isBlank()) continue
                val builder = Cookie.Builder()
                    .name(name)
                    .value(value)
                    .path(item.optString("path").ifBlank { "/" })
                    .expiresAt(item.optLong("expiresAt", Long.MAX_VALUE))
                if (item.optBoolean("hostOnly", true)) builder.hostOnlyDomain(domain)
                else builder.domain(domain)
                if (item.optBoolean("secure", false)) builder.secure()
                if (item.optBoolean("httpOnly", false)) builder.httpOnly()
                cookies.add(builder.build())
            }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun allCookies(): List<Cookie> {
        val now = System.currentTimeMillis()
        cookies.removeAll { it.expiresAt < now }
        return cookies.toList()
    }

    @Synchronized
    fun hasAnyCookies(): Boolean {
        val now = System.currentTimeMillis()
        cookies.removeAll { it.expiresAt < now }
        return cookies.isNotEmpty()
    }

    /**
     * 为指定 URL 组装 Cookie 请求头，更精确的域（hostOnly / 更长域名）优先，避免同名覆盖。
     */
    @Synchronized
    fun cookieHeaderFor(url: HttpUrl): String {
        val matched = loadForRequest(url)
            .sortedWith(
                compareByDescending<Cookie> { it.hostOnly }
                    .thenByDescending { it.domain.length }
            )
        val seen = LinkedHashSet<String>()
        val parts = mutableListOf<String>()
        for (c in matched) {
            if (c.name.isBlank() || !seen.add(c.name)) continue
            parts += "${c.name}=${c.value}"
        }
        return parts.joinToString("; ")
    }

    /**
     * 从 WebView 按域采集到的 Cookie 字符串（`k1=v1; k2=v2`）导入并持久化。
     *
     * 超星每个子域（passport2 / i / mooc1 / mooc2-ans）各有独立的 JSESSIONID/route，
     * 必须作为 hostOnly 隔离保存；而跨子域登录票据（_uid / uf / _d / vc3 等）
     * 挂在 `.chaoxing.com` 上，确保未访问过的 `notice.chaoxing.com` 也能直接生效。
     */
    @Synchronized
    fun importWebCookies(perHostRaw: Map<String, String>) {
        val parsed = LinkedHashMap<String, List<Pair<String, String>>>()
        val valuesByName = HashMap<String, MutableSet<String>>()

        perHostRaw.forEach { (rawHost, header) ->
            val host = rawHost.trim().lowercase()
            if (host.isEmpty() || header.isBlank()) return@forEach
            val pairs = parseCookieHeader(header)
            if (pairs.isEmpty()) return@forEach
            parsed[host] = pairs
            pairs.forEach { (name, value) ->
                valuesByName.getOrPut(name.lowercase()) { mutableSetOf() }.add(value)
            }
        }
        if (parsed.isEmpty()) return

        val expiry = System.currentTimeMillis() + 30L * 24 * 3_600_000L
        parsed.forEach { (host, pairs) ->
            val isChaoxing = host == "chaoxing.com" || host.endsWith(".chaoxing.com")
            pairs.forEach { (name, value) ->
                val lower = name.lowercase()
                val hostSpecific = lower in HOST_ONLY_COOKIE_NAMES ||
                    (valuesByName[lower]?.size ?: 0) > 1 ||
                    !isChaoxing
                val builder = Cookie.Builder()
                    .name(name)
                    .value(value)
                    .path("/")
                    .expiresAt(expiry)
                if (hostSpecific) builder.hostOnlyDomain(host) else builder.domain("chaoxing.com")
                val incoming = builder.build()
                this.cookies.removeAll {
                    it.name == incoming.name && it.domain == incoming.domain && it.path == incoming.path
                }
                this.cookies.add(incoming)
            }
        }
        onPersist(dump())
    }

    @Synchronized
    fun clear() {
        cookies.clear()
        onPersist("[]")
    }

    private companion object {
        val HOST_ONLY_COOKIE_NAMES = setOf(
            "jsessionid",
            "jsessionid_mooc",
            "route",
            "serverid",
            "session",
            "acw_tc",
        )

        fun parseCookieHeader(header: String): List<Pair<String, String>> =
            header.split(";").mapNotNull { part ->
                val eq = part.indexOf('=')
                if (eq <= 0) return@mapNotNull null
                val name = part.substring(0, eq).trim()
                val value = part.substring(eq + 1).trim()
                if (name.isEmpty()) null else name to value
            }
    }
}
