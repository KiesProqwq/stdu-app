package top.kiespro.stdu.data.campusnet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

class CampusNetStoreTest {

    private fun workingStore(dir: File): CampusNetStore = CampusNetStore(
        directory = dir,
        encryptSecret = { Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8)) },
        decryptSecret = { String(Base64.getDecoder().decode(it), Charsets.UTF_8) },
    )

    @Test
    fun encryptionFailure_throwsAndPreservesExistingPasswordAndToken() {
        val dir = Files.createTempDirectory("campus_net_store_enc_fail").toFile()
        try {
            val store = workingStore(dir)
            store.saveConfig(CampusNetConfig(customAccount = "20260001"))
            store.saveCustomPassword("OriginalPass!1")
            store.saveUcenterToken("orig_token_1")

            val broken = CampusNetStore(
                directory = dir,
                encryptSecret = { throw IllegalStateException("keystore unavailable") },
                decryptSecret = { String(Base64.getDecoder().decode(it), Charsets.UTF_8) },
            )

            try {
                broken.saveCustomPassword("NewPass!2")
                fail("Expected saveCustomPassword to throw on encryption failure")
            } catch (_: IllegalStateException) {
                // expected
            }
            try {
                broken.saveUcenterToken("new_token_2")
                fail("Expected saveUcenterToken to throw on encryption failure")
            } catch (_: IllegalStateException) {
                // expected
            }

            // Previously persisted password and UCenter token must stay intact.
            assertEquals("OriginalPass!1", store.loadCustomPassword())
            assertEquals("orig_token_1", store.loadUcenterToken())
            assertTrue(store.loadConfig().hasCustomPassword)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unparseableConfigFile_isNeverOverwrittenByMutationMethods() {
        val dir = Files.createTempDirectory("campus_net_store_corrupt").toFile()
        try {
            val configFile = File(dir, "campus_net_config.json")
            val corruptedRaw = """{"customAccount":"20260001", CORRUPTED_JSON"""
            configFile.writeText(corruptedRaw)

            val store = workingStore(dir)
            // Read paths degrade gracefully without crashing startup.
            val loaded = store.loadConfig()
            assertEquals("", loaded.customAccount)
            assertFalse(loaded.hasCustomPassword)

            val mutations: List<() -> Unit> = listOf(
                { store.saveConfig(CampusNetConfig(customAccount = "20260002")) },
                { store.saveCustomPassword("NewPass") },
                { store.clearCustomPassword() },
                { store.saveUcenterToken("tok_123") },
                { store.clearUcenterToken() },
            )
            for (mutate in mutations) {
                try {
                    mutate()
                    fail("Expected mutation to refuse overwriting unparseable config file")
                } catch (_: IllegalStateException) {
                    // expected
                }
                assertEquals(corruptedRaw, configFile.readText())
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
