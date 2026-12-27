package top.kiespro.stdu.ui.xuexitong

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Android WebView CookieManager 与 OkHttp CookieJar 的双向桥接。 */
object XuexitongWebCookies {

    const val LOGIN_ENTRY_URL =
        "https://passport2.chaoxing.com/login?fid=&refer=https%3A%2F%2Fi.chaoxing.com"

    private val COOKIE_HOSTS = listOf(
        "passport2.chaoxing.com",
        "i.chaoxing.com",
        "mooc1.chaoxing.com",
        "mooc2-ans.chaoxing.com",
        "notice.chaoxing.com",
    )

    /** 从 WebView CookieManager 按超星子域分别读取当前 Cookie。 */
    fun harvestFromWebView(extraUrl: String? = null): Map<String, String> {
        val manager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return emptyMap()
        try {
            manager.flush()
        } catch (_: Exception) {
        }
        val hosts = LinkedHashSet(COOKIE_HOSTS)
        extraUrl?.toHttpUrlOrNull()?.host?.takeIf { it.isNotBlank() }?.let { hosts += it }

        val out = LinkedHashMap<String, String>()
        for (host in hosts) {
            val raw = runCatching { manager.getCookie("https://$host") }.getOrNull().orEmpty().trim()
            if (raw.isNotEmpty()) {
                out[host] = raw
            }
        }
        return out
    }

    /**
     * 将已保存的超星 Cookie 注入 WebView。
     *
     * hostOnly Cookie（例如各子域各自的 JSESSIONID）只写入对应主机，不带 Domain 属性，
     * 避免子域之间互相覆盖会话；`.chaoxing.com` 通用登录票据则以父域写入。
     */
    fun injectToWebView(targetUrl: String, cookies: List<Cookie>): Int {
        if (cookies.isEmpty()) return 0
        val manager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return 0
        val targetHost = targetUrl.toHttpUrlOrNull()?.host?.lowercase().orEmpty()
        try {
            manager.setAcceptCookie(true)
        } catch (_: Exception) {
        }

        var written = 0
        for (cookie in cookies) {
            val domain = cookie.domain.trimStart('.').lowercase()
            if (domain.isBlank()) continue
            val relevant = domain == "chaoxing.com" ||
                domain.endsWith(".chaoxing.com") ||
                (targetHost.isNotEmpty() && (targetHost == domain || targetHost.endsWith(".$domain")))
            if (!relevant) continue

            val origin = "https://$domain"
            val header = buildString {
                append(cookie.name).append('=').append(cookie.value)
                append("; Path=").append(cookie.path.ifBlank { "/" })
                if (!cookie.hostOnly) {
                    append("; Domain=.").append(domain)
                }
                if (cookie.secure) append("; Secure")
            }
            if (runCatching { manager.setCookie(origin, header) }.isSuccess) {
                written++
            }
        }
        try {
            manager.flush()
        } catch (_: Exception) {
        }
        return written
    }

    private val CLEAR_HOSTS = listOf("chaoxing.com") + COOKIE_HOSTS

    private const val EXPIRED_COOKIE_ATTRS =
        "Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/"

    /** 退出学习通时仅过期超星域下的 WebView Cookie，避免误清其他模块的 WebView 会话。 */
    fun clearWebViewCookies() {
        try {
            val manager = CookieManager.getInstance()
            clearChaoxingCookies(
                getCookie = { url -> manager.getCookie(url) },
                setCookie = { url, header -> manager.setCookie(url, header) },
            )
            manager.flush()
        } catch (_: Exception) {
        }
    }

    internal fun clearChaoxingCookies(
        getCookie: (String) -> String?,
        setCookie: (String, String) -> Unit,
    ) {
        val domainNames = LinkedHashSet<String>()
        for (host in CLEAR_HOSTS) {
            val origin = "https://$host"
            val raw = getCookie(origin).orEmpty()
            if (raw.isBlank()) continue
            val names = raw.split(';')
                .map { it.substringBefore('=').trim() }
                .filter { it.isNotBlank() }
                .distinct()
            for (name in names) {
                setCookie(origin, "$name=; $EXPIRED_COOKIE_ATTRS")
                if (host != "chaoxing.com") {
                    setCookie(origin, "$name=; Domain=.$host; $EXPIRED_COOKIE_ATTRS")
                }
                domainNames += name
            }
        }
        for (name in domainNames) {
            setCookie("https://chaoxing.com", "$name=; Domain=.chaoxing.com; $EXPIRED_COOKIE_ATTRS")
        }
    }
}
