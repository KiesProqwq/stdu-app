package top.kiespro.stdu.data.local

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 基于 Android Keystore 的 AES-GCM 加密，用于在本机加密保存教务密码等敏感凭据。
 */
object Crypto {

    private const val KEY_ALIAS = "timetable_master_key"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val GCM_TAG_LENGTH_BYTES = GCM_TAG_LENGTH_BITS / 8
    internal const val MIN_CIPHERTEXT_BYTES = GCM_IV_LENGTH + GCM_TAG_LENGTH_BYTES

    internal sealed interface KeyLookup {
        data class Present(val key: SecretKey) : KeyLookup
        data object Missing : KeyLookup
    }

    internal interface KeyBackend {
        fun loadKey(): KeyLookup
        fun deleteKey()
        fun generateKey(): SecretKey
    }

    internal class Engine(
        private val backend: KeyBackend,
        private val isPermanentInvalidation: (Throwable) -> Boolean = Crypto::isPermanentInvalidation,
        private val encodeBase64: (ByteArray) -> String = { Base64.encodeToString(it, Base64.NO_WRAP) },
        private val decodeBase64: (String) -> ByteArray = { Base64.decode(it, Base64.NO_WRAP) },
    ) {
        private val keyLock = Any()
        private var keyGeneration: Long = 0L

        fun encrypt(plain: String): String {
            val (key, generation) = getOrCreateKey()
            return try {
                encryptWith(plain, key)
            } catch (e: Throwable) {
                if (!isPermanentInvalidation(e)) throw e
                encryptWith(plain, regenerateKeyIfUnchanged(generation))
            }
        }

        fun decrypt(encoded: String): String {
            val data = decodeBase64(encoded)
            require(data.size >= MIN_CIPHERTEXT_BYTES) {
                "Invalid ciphertext length: ${data.size} (minimum $MIN_CIPHERTEXT_BYTES)"
            }
            val key = loadExistingKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, data, 0, GCM_IV_LENGTH),
            )
            return String(
                cipher.doFinal(data, GCM_IV_LENGTH, data.size - GCM_IV_LENGTH),
                Charsets.UTF_8,
            )
        }

        private fun getOrCreateKey(): Pair<SecretKey, Long> = synchronized(keyLock) {
            val lookup = try {
                backend.loadKey()
            } catch (e: Throwable) {
                if (!isPermanentInvalidation(e)) throw e
                try {
                backend.deleteKey()
            } catch (_: Exception) {
            }
                return@synchronized createKeyLocked() to keyGeneration
            }
            when (lookup) {
                is KeyLookup.Present -> lookup.key to keyGeneration
                KeyLookup.Missing -> createKeyLocked() to keyGeneration
            }
        }

        private fun loadExistingKey(): SecretKey = synchronized(keyLock) {
            when (val lookup = backend.loadKey()) {
                is KeyLookup.Present -> lookup.key
                KeyLookup.Missing ->
                    throw UnrecoverableKeyException("Keystore alias '$KEY_ALIAS' does not exist")
            }
        }

        private fun regenerateKeyIfUnchanged(failedGeneration: Long): SecretKey = synchronized(keyLock) {
            if (keyGeneration != failedGeneration) {
                return when (val lookup = backend.loadKey()) {
                    is KeyLookup.Present -> lookup.key
                    KeyLookup.Missing -> createKeyLocked()
                }
            }
            try {
                backend.deleteKey()
            } catch (_: Exception) {
            }
            createKeyLocked()
        }

        private fun createKeyLocked(): SecretKey {
            val key = backend.generateKey()
            keyGeneration++
            return key
        }

        private fun encryptWith(plain: String, key: SecretKey): String {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            check(iv != null && iv.size == GCM_IV_LENGTH) {
                "Unexpected GCM IV length: ${iv?.size ?: 0}"
            }
            val cipherText = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            return encodeBase64(iv + cipherText)
        }
    }

    private object AndroidKeyBackend : KeyBackend {
        private fun loadKeyStore(): KeyStore =
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

        override fun loadKey(): KeyLookup {
            val ks = loadKeyStore()
            if (!ks.containsAlias(KEY_ALIAS)) return KeyLookup.Missing
            val entry = ks.getEntry(KEY_ALIAS, null)
                ?: throw KeyStoreException("Keystore entry '$KEY_ALIAS' is unavailable")
            val secret = (entry as? KeyStore.SecretKeyEntry)?.secretKey
                ?: throw KeyStoreException("Keystore entry '$KEY_ALIAS' is not a SecretKeyEntry")
            return KeyLookup.Present(secret)
        }

        override fun deleteKey() {
            loadKeyStore().deleteEntry(KEY_ALIAS)
        }

        override fun generateKey(): SecretKey {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return generator.generateKey()
        }
    }

    private val defaultEngine = Engine(AndroidKeyBackend)

    internal fun isPermanentInvalidation(t: Throwable): Boolean =
        generateSequence(t) { prev -> prev.cause?.takeIf { it !== prev } }
            .take(16)
            .any { it is KeyPermanentlyInvalidatedException || it is UnrecoverableKeyException }

    fun encrypt(plain: String): String = defaultEngine.encrypt(plain)

    fun decrypt(encoded: String): String = defaultEngine.decrypt(encoded)
}
