package io.github.wiiznokes.gitnote.manager

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val TAG = "SecretCrypto"
private const val KEY_ALIAS = "gitnote_secrets"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_TAG_BITS = 128
private const val IV_BYTES = 12

/**
 * Encrypts credentials with an AES-GCM key that never leaves the Android
 * Keystore. Only the ciphertext (Base64 of IV + ciphertext) is stored, in a
 * DataStore file excluded from backup.
 */
object SecretCrypto {

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore",
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(iv + ciphertext)
    }

    /** Null when the value cannot be decrypted (corrupt, key invalidated...). */
    fun decrypt(encoded: String): String? {
        return try {
            val bytes = Base64.getDecoder().decode(encoded)
            if (bytes.size <= IV_BYTES) return null
            val iv = bytes.copyOfRange(0, IV_BYTES)
            val ciphertext = bytes.copyOfRange(IV_BYTES, bytes.size)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(),
                GCMParameterSpec(GCM_TAG_BITS, iv),
            )
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            // never log the value itself
            Log.w(TAG, "cannot decrypt a stored secret: ${e.javaClass.simpleName}")
            null
        }
    }
}

enum class SecretMigrationAction {
    /** Nothing to do. */
    Nothing,

    /** Encrypt the plaintext, verify, then clear the plaintext. */
    EncryptAndClear,

    /** Ciphertext already holds the plaintext (crash mid-migration). */
    ClearPlaintext,

    /** Ciphertext is stale/corrupt: plaintext wins, re-encrypt it. */
    ReEncryptAndClear,
}

/**
 * One-time migration decision for a single credential. The plaintext is
 * only ever cleared after a ciphertext that decrypts back to it exists, so
 * a crash or failure in the middle cannot lose the credential.
 */
fun secretMigrationAction(
    plaintext: String,
    ciphertext: String,
    decryptedCiphertext: String?,
): SecretMigrationAction = when {
    plaintext.isEmpty() -> SecretMigrationAction.Nothing
    ciphertext.isEmpty() -> SecretMigrationAction.EncryptAndClear
    decryptedCiphertext == plaintext -> SecretMigrationAction.ClearPlaintext
    else -> SecretMigrationAction.ReEncryptAndClear
}
