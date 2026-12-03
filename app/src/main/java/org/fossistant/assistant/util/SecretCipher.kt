package org.fossistant.assistant.util

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts small secrets (Home Assistant / MCP access tokens) with Android Keystore AES-256-GCM
 * before persisting them to SharedPreferences or JSON files.
 *
 * Legacy plaintext values remain readable via [decrypt], and JVM unit tests without an
 * `AndroidKeyStore` provider fall back cleanly to passthrough values.
 */
object SecretCipher {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "fossistant_secrets_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val PREFIX = "enc:v1:"
    private const val IV_LENGTH_BYTES = 12
    private const val TAG_BITS = 128

    private val lock = Any()

    fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

    private fun hasAndroidKeyStore(): Boolean =
        java.security.Security.getProvider(KEYSTORE_PROVIDER) != null

    /**
     * Encrypts [plaintext] using Android Keystore, returning `null` if Android Keystore is present
     * but encryption fails (never silently falling back to plaintext or deleting the shared key on
     * transient Keystore failures).
     */
    fun encryptOrNull(plaintext: String): String? {
        if (plaintext.isBlank() || isEncrypted(plaintext)) return plaintext
        if (!hasAndroidKeyStore()) return plaintext
        return synchronized(lock) {
            runCatching {
                val key = getOrCreateKey() ?: return@synchronized null
                encryptWithKey(key, plaintext)
            }.recoverCatching { firstErr ->
                if (firstErr is KeyPermanentlyInvalidatedException || firstErr is UnrecoverableKeyException) {
                    AppLogger.w("SecretCipher", "Key permanently invalidated; regenerating (${firstErr::class.simpleName})")
                    runCatching {
                        KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null); deleteEntry(KEY_ALIAS) }
                    }
                    val fresh = getOrCreateKey() ?: return@synchronized null
                    encryptWithKey(fresh, plaintext)
                } else {
                    // Transient Keystore failure: retry once WITHOUT deleting the shared key
                    // (deleting it would permanently break every other encrypted secret).
                    AppLogger.w("SecretCipher", "Transient encrypt error; retrying without key reset (${firstErr::class.simpleName})")
                    val key = getOrCreateKey() ?: return@synchronized null
                    encryptWithKey(key, plaintext)
                }
            }.getOrElse { err ->
                AppLogger.w("SecretCipher", "Failed to encrypt secret; refusing plaintext fallback (${err::class.simpleName})")
                null
            }
        }
    }

    /**
     * Encrypts [plaintext] or returns `""` (fail-closed) when Android Keystore encryption fails.
     * Prefer [encryptOrNull] when callers should preserve an existing stored value on transient failure.
     */
    fun encrypt(plaintext: String): String = encryptOrNull(plaintext) ?: ""

    private fun encryptWithKey(key: SecretKey, plaintext: String): String {
        val iv = ByteArray(IV_LENGTH_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return "$PREFIX${enc.encodeToString(iv)}:${enc.encodeToString(encrypted)}"
    }

    fun decrypt(stored: String): String {
        if (stored.isBlank() || !isEncrypted(stored)) return stored
        if (!hasAndroidKeyStore()) return ""
        return synchronized(lock) {
            runCatching {
                val payload = stored.removePrefix(PREFIX)
                val sep = payload.indexOf(':')
                if (sep <= 0) return@synchronized ""
                val dec = Base64.getDecoder()
                val iv = dec.decode(payload.substring(0, sep))
                val ciphertext = dec.decode(payload.substring(sep + 1))
                val key = getExistingKey() ?: return@synchronized ""
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
                String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            }.getOrElse { t ->
                AppLogger.w("SecretCipher", "Failed to decrypt stored secret (${t::class.simpleName})")
                ""
            }
        }
    }

    private fun getExistingKey(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        return ks.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(false)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
