package top.kiespro.stdu.ui.card

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.local.AppSettings

class IdentityQrAutoCloseGuardTest {

    @Test
    fun defaultsToScreenshotProtectionEnabled() {
        assertTrue(AppSettings().identityQrPreventScreenshot)
    }

    @Test
    fun autoClosesOnceOnStop() {
        val guard = IdentityQrAutoCloseGuard()

        assertTrue(guard.onStop())
        assertTrue(guard.dismissed)
        assertFalse(guard.onStop())
        assertFalse(guard.onScreenOff())
    }

    @Test
    fun autoClosesOnceOnScreenOff() {
        val guard = IdentityQrAutoCloseGuard()

        assertTrue(guard.onScreenOff())
        assertTrue(guard.dismissed)
        assertFalse(guard.onStop())
        assertFalse(guard.onScreenOff())
    }

    @Test
    fun ignoresConfigurationChangeStop() {
        val guard = IdentityQrAutoCloseGuard()

        assertFalse(guard.onStop(isChangingConfigurations = true))
        assertFalse(guard.dismissed)
        assertTrue(guard.onStop(isChangingConfigurations = false))
    }

    @Test
    fun suppressesAutoCloseDuringExternalImportAndResumesAfterward() {
        val guard = IdentityQrAutoCloseGuard()

        guard.beginExternalImport()
        assertTrue(guard.externalImportPending)
        assertFalse(guard.onStop())
        assertFalse(guard.onScreenOff())
        assertFalse(guard.dismissed)

        guard.endExternalImport()
        assertFalse(guard.externalImportPending)
        assertTrue(guard.onStop())
    }

    @Test
    fun onResumeClearsStaleExternalImportFlag() {
        val guard = IdentityQrAutoCloseGuard()

        guard.beginExternalImport()
        assertFalse(guard.onStop())

        guard.onResume()
        assertFalse(guard.externalImportPending)
        assertTrue(guard.onScreenOff())
    }
}
