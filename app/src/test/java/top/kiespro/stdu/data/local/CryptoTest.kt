package top.kiespro.stdu.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class CryptoTest {

    private class SimulatedPermanentInvalidation : RuntimeException("simulated permanent invalidation")

    private class ThrowingSecretKey(
        private val onGetEncoded: () -> Nothing,
    ) : SecretKey {
        override fun getAlgorithm(): String = "AES"
        override fun getFormat(): String = "RAW"
        override fun getEncoded(): ByteArray = onGetEncoded()
    }

    private class FakeKeyBackend(
        initialKey: SecretKey? = null,
    ) : Crypto.KeyBackend {
        @Volatile
        var currentKey: SecretKey? = initialKey

        @Volatile
        var loadError: Throwable? = null

        val loadCalls = AtomicInteger(0)
        val deleteCalls = AtomicInteger(0)
        val generateCalls = AtomicInteger(0)

        var keyFactory: () -> SecretKey = { newAes256Key() }

        override fun loadKey(): Crypto.KeyLookup {
            loadCalls.incrementAndGet()
            loadError?.let { throw it }
            val key = currentKey
            return if (key == null) Crypto.KeyLookup.Missing else Crypto.KeyLookup.Present(key)
        }

        override fun deleteKey() {
            deleteCalls.incrementAndGet()
            currentKey = null
        }

        override fun generateKey(): SecretKey {
            generateCalls.incrementAndGet()
            return keyFactory().also { currentKey = it }
        }
    }

    private fun newEngine(backend: FakeKeyBackend): Crypto.Engine = Crypto.Engine(
        backend = backend,
        isPermanentInvalidation = { t ->
            Crypto.isPermanentInvalidation(t) || t is SimulatedPermanentInvalidation
        },
        encodeBase64 = { Base64.getEncoder().encodeToString(it) },
        decodeBase64 = { Base64.getDecoder().decode(it) },
    )

    @Test
    fun encryptDecrypt_roundTripsUtf8AndEmptyPlaintextWithCompatibleWireFormat() {
        val backend = FakeKeyBackend()
        val engine = newEngine(backend)

        val enc1 = engine.encrypt("Pass@铁大通#2026")
        val enc2 = engine.encrypt("Pass@铁大通#2026")
        assertNotEquals("Each encryption must use a fresh random GCM IV", enc1, enc2)
        assertEquals("Pass@铁大通#2026", engine.decrypt(enc1))
        assertEquals("Pass@铁大通#2026", engine.decrypt(enc2))

        val raw = Base64.getDecoder().decode(enc1)
        assertEquals(12 + "Pass@铁大通#2026".toByteArray(Charsets.UTF_8).size + 16, raw.size)

        // Empty plaintext produces 12-byte IV + 16-byte GCM tag = 28 bytes (minimum valid size).
        val encEmpty = engine.encrypt("")
        assertEquals(Crypto.MIN_CIPHERTEXT_BYTES, Base64.getDecoder().decode(encEmpty).size)
        assertEquals("", engine.decrypt(encEmpty))
        assertEquals(1, backend.generateCalls.get())
        assertEquals(0, backend.deleteCalls.get())
    }

    @Test
    fun decrypt_rejectsTruncatedPayloadsBeforeTouchingKeystore() {
        val backend = FakeKeyBackend(initialKey = newAes256Key())
        val engine = newEngine(backend)

        val invalidSamples = listOf(
            "",
            Base64.getEncoder().encodeToString(ByteArray(12)), // IV only, missing GCM tag
            Base64.getEncoder().encodeToString(ByteArray(Crypto.MIN_CIPHERTEXT_BYTES - 1)),
        )
        for (sample in invalidSamples) {
            try {
                engine.decrypt(sample)
                fail("Expected IllegalArgumentException for truncated ciphertext")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
        assertEquals(0, backend.loadCalls.get())
        assertEquals(0, backend.deleteCalls.get())
        assertEquals(0, backend.generateCalls.get())
    }

    @Test
    fun transientGetEntryError_propagatesWithoutDeletingMasterKey() {
        val backend = FakeKeyBackend()
        val engine = newEngine(backend)
        val saved = engine.encrypt("existing-secret")

        backend.loadError = KeyStoreException("transient binder failure")
        try {
            engine.encrypt("new-secret")
            fail("Expected KeyStoreException")
        } catch (_: KeyStoreException) {
            // expected
        }
        assertEquals(0, backend.deleteCalls.get())
        assertEquals(1, backend.generateCalls.get())

        // Once the transient Keystore error clears, previously encrypted data still decrypts.
        backend.loadError = null
        assertEquals("existing-secret", engine.decrypt(saved))
    }

    @Test
    fun transientEncryptError_propagatesWithoutDeletingMasterKey() {
        val realKey = newAes256Key()
        val backend = FakeKeyBackend(initialKey = realKey)
        val engine = newEngine(backend)
        val saved = engine.encrypt("keep-me")

        backend.currentKey = ThrowingSecretKey { throw ProviderException("transient TEE error") }
        try {
            engine.encrypt("new-secret")
            fail("Expected ProviderException")
        } catch (_: ProviderException) {
            // expected
        }
        assertEquals(0, backend.deleteCalls.get())
        assertEquals(0, backend.generateCalls.get())

        backend.currentKey = realKey
        assertEquals("keep-me", engine.decrypt(saved))
    }

    @Test
    fun unrecoverableKeyDuringLoad_deletesAndRegeneratesKeyOnEncrypt() {
        val backend = FakeKeyBackend(initialKey = newAes256Key())
        val engine = newEngine(backend)
        backend.loadError = UnrecoverableKeyException("key blob corrupted")

        val enc = engine.encrypt("recovered-secret")
        backend.loadError = null
        assertEquals(1, backend.deleteCalls.get())
        assertEquals(1, backend.generateCalls.get())
        assertEquals("recovered-secret", engine.decrypt(enc))
    }

    @Test
    fun decrypt_missingAliasOrTransientError_neverDeletesOrCreatesKey() {
        val backend = FakeKeyBackend(initialKey = null)
        val engine = newEngine(backend)
        val fakePayload = Base64.getEncoder().encodeToString(ByteArray(Crypto.MIN_CIPHERTEXT_BYTES + 4))

        try {
            engine.decrypt(fakePayload)
            fail("Expected UnrecoverableKeyException when alias is missing")
        } catch (_: UnrecoverableKeyException) {
            // expected
        }
        assertEquals(0, backend.deleteCalls.get())
        assertEquals(0, backend.generateCalls.get())

        backend.loadError = KeyStoreException("transient")
        try {
            engine.decrypt(fakePayload)
            fail("Expected KeyStoreException")
        } catch (_: KeyStoreException) {
            // expected
        }
        assertEquals(0, backend.deleteCalls.get())
        assertEquals(0, backend.generateCalls.get())
    }

    @Test
    fun concurrentFirstEncrypt_createsMasterKeyOnlyOnce() {
        val backend = FakeKeyBackend()
        val engine = newEngine(backend)
        val threads = 8
        val startGate = CountDownLatch(1)
        val readyGate = CountDownLatch(threads)
        val executor = Executors.newFixedThreadPool(threads)
        try {
            val futures = (0 until threads).map { idx ->
                executor.submit<Pair<String, String>> {
                    readyGate.countDown()
                    assertTrue(startGate.await(5, TimeUnit.SECONDS))
                    val plain = "secret-$idx"
                    plain to engine.encrypt(plain)
                }
            }
            assertTrue(readyGate.await(5, TimeUnit.SECONDS))
            startGate.countDown()

            val results = futures.map { it.get(5, TimeUnit.SECONDS) }
            assertEquals(1, backend.generateCalls.get())
            assertEquals(0, backend.deleteCalls.get())
            for ((plain, cipherText) in results) {
                assertEquals(plain, engine.decrypt(cipherText))
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun concurrentPermanentInvalidationDuringEncrypt_regeneratesOnlyOnce() {
        val bothLoaded = CountDownLatch(2)
        val invalidatedKey = ThrowingSecretKey {
            bothLoaded.countDown()
            assertTrue(bothLoaded.await(5, TimeUnit.SECONDS))
            throw SimulatedPermanentInvalidation()
        }
        val backend = FakeKeyBackend(initialKey = invalidatedKey)
        val engine = newEngine(backend)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val f1 = executor.submit<String> { engine.encrypt("alpha") }
            val f2 = executor.submit<String> { engine.encrypt("beta") }

            val c1 = f1.get(5, TimeUnit.SECONDS)
            val c2 = f2.get(5, TimeUnit.SECONDS)

            assertEquals(1, backend.deleteCalls.get())
            assertEquals(1, backend.generateCalls.get())
            assertEquals("alpha", engine.decrypt(c1))
            assertEquals("beta", engine.decrypt(c2))
        } finally {
            executor.shutdownNow()
        }
    }

    private companion object {
        fun newAes256Key(): SecretKey =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
}
