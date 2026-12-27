package top.kiespro.stdu.ui.xuexitong

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XuexitongWebCookiesTest {

    @Test
    fun clearChaoxingCookiesExpiresOnlyChaoxingHostsAndPreservesOtherDomains() {
        val existing = mapOf(
            "https://chaoxing.com" to "_uid=12345; uf=abc",
            "https://passport2.chaoxing.com" to "JSESSIONID=p1; _uid=12345",
            "https://mooc1.chaoxing.com" to "JSESSIONID_MOOC=m1; route=r1",
            "https://notice.chaoxing.com" to "vc3=tok",
            "https://h5.ele.me" to "SID=eleme-session; USERID=99",
            "https://cas.stdu.edu.cn" to "TGC=cas-ticket",
            "https://xgxt.stdu.edu.cn" to "JSESSIONID=xgxt-session",
        )
        val queried = mutableListOf<String>()
        val written = mutableListOf<Pair<String, String>>()

        XuexitongWebCookies.clearChaoxingCookies(
            getCookie = { url ->
                queried += url
                existing[url]
            },
            setCookie = { url, header ->
                written += url to header
            },
        )

        assertTrue(queried.all { it.endsWith("chaoxing.com") })
        assertTrue(written.all { (url, _) -> url.endsWith("chaoxing.com") })
        assertFalse(queried.any { it.contains("ele.me") || it.contains("stdu.edu.cn") })
        assertFalse(written.any { (url, header) ->
            url.contains("ele.me") || url.contains("stdu.edu.cn") ||
                header.contains("ele.me") || header.contains("stdu.edu.cn")
        })

        // All expected Chaoxing hosts are checked
        assertEquals(
            setOf(
                "https://chaoxing.com",
                "https://passport2.chaoxing.com",
                "https://i.chaoxing.com",
                "https://mooc1.chaoxing.com",
                "https://mooc2-ans.chaoxing.com",
                "https://notice.chaoxing.com",
            ),
            queried.toSet(),
        )

        // Host-only, subdomain, and parent .chaoxing.com cookies are expired
        fun hasExpired(url: String, prefix: String): Boolean = written.any { (u, h) ->
            u == url && h.startsWith(prefix) && h.contains("Max-Age=0") &&
                h.contains("Expires=Thu, 01 Jan 1970 00:00:00 GMT") && h.contains("Path=/")
        }

        assertTrue(hasExpired("https://passport2.chaoxing.com", "JSESSIONID=; "))
        assertTrue(hasExpired("https://passport2.chaoxing.com", "JSESSIONID=; Domain=.passport2.chaoxing.com;"))
        assertTrue(hasExpired("https://mooc1.chaoxing.com", "JSESSIONID_MOOC=; "))
        assertTrue(hasExpired("https://mooc1.chaoxing.com", "route=; "))
        assertTrue(hasExpired("https://notice.chaoxing.com", "vc3=; "))
        assertTrue(hasExpired("https://chaoxing.com", "_uid=; Domain=.chaoxing.com;"))
        assertTrue(hasExpired("https://chaoxing.com", "uf=; Domain=.chaoxing.com;"))
        assertTrue(hasExpired("https://chaoxing.com", "vc3=; Domain=.chaoxing.com;"))
    }

    @Test
    fun clearChaoxingCookiesSkipsEmptyOrMalformedEntries() {
        val written = mutableListOf<Pair<String, String>>()

        XuexitongWebCookies.clearChaoxingCookies(
            getCookie = { url -> if (url == "https://i.chaoxing.com") " ; =bad;  " else null },
            setCookie = { url, header -> written += url to header },
        )

        assertTrue(written.isEmpty())
    }
}
