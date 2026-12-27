package top.kiespro.stdu.data.xuexitong

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import top.kiespro.stdu.data.local.InMemorySharedPreferences
import java.util.Base64

class XuexitongStoreTest {

    private fun encode(plain: String): String =
        Base64.getEncoder().encodeToString(plain.toByteArray(Charsets.UTF_8))

    private fun decode(encoded: String): String =
        String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)

    @Test
    fun encryptionFailure_preservesExistingCredentialsOnSaveLoginAndSaveWebLogin() {
        val prefs = InMemorySharedPreferences()
        val store = XuexitongStore(prefs, ::encode, ::decode)
        store.saveLogin("13800138000", "Pass@1", """[{"name":"UID","value":"1"}]""")

        val broken = XuexitongStore(
            prefs = prefs,
            encryptSecret = { throw IllegalStateException("keystore error") },
            decryptSecret = ::decode,
        )

        try {
            broken.saveLogin("13900139000", "Pass@2", """[{"name":"UID","value":"2"}]""")
            fail("Expected saveLogin to throw on encryption failure")
        } catch (_: IllegalStateException) {
            // expected
        }
        try {
            broken.saveWebLogin("""[{"name":"UID","value":"3"}]""")
            fail("Expected saveWebLogin to throw on encryption failure")
        } catch (_: IllegalStateException) {
            // expected
        }

        assertEquals("13800138000", store.phone())
        assertEquals("Pass@1", store.password())
        assertEquals("""[{"name":"UID","value":"1"}]""", store.cookies())
        assertFalse(store.isWebLogin())
    }

    @Test
    fun saveCookies_encryptionFailurePreservesPreviousCookiesWithoutThrowing() {
        val prefs = InMemorySharedPreferences()
        val store = XuexitongStore(prefs, ::encode, ::decode)
        store.saveLogin("13800138000", "Pass@1", """[{"name":"UID","value":"1"}]""")

        val broken = XuexitongStore(
            prefs = prefs,
            encryptSecret = { throw IllegalStateException("transient keystore error") },
            decryptSecret = ::decode,
        )
        // CookieJar callback path must neither wipe stored cookies with "" nor crash OkHttp requests.
        broken.saveCookies("""[{"name":"UID","value":"2"}]""")
        assertEquals("""[{"name":"UID","value":"1"}]""", store.cookies())

        // Explicit blank clears cookies without invoking encryption.
        broken.saveCookies("")
        assertEquals("", store.cookies())
    }
}
