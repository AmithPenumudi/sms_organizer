package app.smsorganizer.core.database

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** What went wrong reading a wrapped key: it is not ours, or the key that wrapped it is gone. */
class UnwrapFailedException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Seals and opens the database passphrase (`04-data-storage.md` §4). */
interface WrappingKey {
    fun wrap(plain: ByteArray): ByteArray

    /** @throws UnwrapFailedException for anything that is not a usable wrapped key. */
    fun unwrap(wrapped: ByteArray): ByteArray
}

/**
 * AES-256-GCM over a [SecretKey] the caller supplies: the Android Keystore's in
 * the app ([KeystoreSecretKey]), an ordinary one in a JVM test. Everything but
 * where the key lives is the same code in both -- the layout, the IV handling
 * and what counts as corrupt -- which is what makes the file round trip a JVM
 * test and leaves only the Keystore itself for a device (docs/07 §7.2).
 *
 * Layout: `[format byte][12-byte IV][ciphertext + 16-byte tag]`. The IV is the
 * provider's, not ours: a Keystore key insists on choosing it.
 *
 * @param key called on every wrap and unwrap rather than once, so a Keystore key
 *   that was deleted since the last call is noticed.
 */
class AesGcmWrappingKey(
    private val key: () -> SecretKey,
) : WrappingKey {
    override fun wrap(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        check(iv.size == IV_BYTES) { "Unexpected IV length ${iv.size}" }
        return byteArrayOf(FORMAT) + iv + cipher.doFinal(plain)
    }

    override fun unwrap(wrapped: ByteArray): ByteArray {
        if (wrapped.size <= HEADER_BYTES || wrapped[0] != FORMAT) {
            throw UnwrapFailedException("Not a wrapped key")
        }
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(),
                GCMParameterSpec(TAG_BITS, wrapped, FORMAT_BYTES, IV_BYTES),
            )
            return cipher.doFinal(wrapped, HEADER_BYTES, wrapped.size - HEADER_BYTES)
        } catch (failure: GeneralSecurityException) {
            // Wrong key, altered bytes, key invalidated: all "this file does not
            // open", and all answered the same way (docs/04 §4).
            throw UnwrapFailedException("Could not unwrap", failure)
        }
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT: Byte = 1
        const val FORMAT_BYTES = 1
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val HEADER_BYTES = FORMAT_BYTES + IV_BYTES
    }
}

/** For tests that need a [SecureRandom] they can read; the app uses the default. */
internal val defaultRandom: SecureRandom by lazy { SecureRandom() }
