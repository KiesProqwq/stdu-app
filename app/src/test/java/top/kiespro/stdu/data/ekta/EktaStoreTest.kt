package top.kiespro.stdu.data.ekta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import top.kiespro.stdu.data.local.InMemorySharedPreferences
import java.util.Base64

class EktaStoreTest {

    private fun encode(plain: String): String =
        Base64.getEncoder().encodeToString(plain.toByteArray(Charsets.UTF_8))

    private fun decode(encoded: String): String =
        String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)

    @Test
    fun encryptionFailure_throwsAndPreservesExistingCredentials() {
        val prefs = InMemorySharedPreferences()
        val store = EktaStore(prefs, ::encode, ::decode)
        store.saveLogin("20260001", "EktaPass!1", "token_v1")

        val broken = EktaStore(
            prefs = prefs,
            encryptSecret = { throw IllegalStateException("keystore error") },
            decryptSecret = ::decode,
        )

        try {
            broken.saveLogin("20260002", "EktaPass!2", "token_v2")
            fail("Expected saveLogin to throw on encryption failure")
        } catch (_: IllegalStateException) {
            // expected
        }
        try {
            broken.updateToken("token_v3")
            fail("Expected updateToken to throw on encryption failure for non-blank token")
        } catch (_: IllegalStateException) {
            // expected
        }

        assertEquals("20260001", store.account())
        assertEquals("EktaPass!1", store.password())
        assertEquals("token_v1", store.token())
        assertTrue(store.isLoggedIn())
    }

    @Test
    fun updateToken_blankTokenClearsWithoutInvokingEncryption() {
        val prefs = InMemorySharedPreferences()
        val store = EktaStore(prefs, ::encode, ::decode)
        store.saveLogin("20260001", "EktaPass!1", "token_v1")

        val broken = EktaStore(
            prefs = prefs,
            encryptSecret = { throw AssertionError("should not encrypt blank token") },
            decryptSecret = ::decode,
        )
        broken.updateToken("")
        assertEquals("", store.token())
        assertEquals("EktaPass!1", store.password())
    }
}
