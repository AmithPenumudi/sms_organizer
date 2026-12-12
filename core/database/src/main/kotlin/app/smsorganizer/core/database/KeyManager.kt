package app.smsorganizer.core.database

import android.content.Context
import java.io.File
import java.io.IOException
import java.security.SecureRandom

/**
 * The database passphrase, and the promise to wipe it: [close] zeroes
 * [passphrase], so `use { }` is the way to hold one.
 */
class DatabaseKey internal constructor(
    val passphrase: ByteArray,
) : AutoCloseable {
    override fun close() = passphrase.fill(0)
}

/**
 * Where the database passphrase lives and how it is made (`04-data-storage.md`
 * §4): 32 random bytes, sealed by a [WrappingKey] and stored in [keyFile].
 *
 * Reading and making are two calls on purpose. A caller that finds no usable
 * key has to discard the database the old key sealed **before** a new key is
 * written: the other order, interrupted in between, leaves a valid key beside a
 * database it cannot open, for ever. [openDatabase] is that caller.
 *
 * @param wrappingKey the Keystore's in the app, an ordinary key in a JVM test.
 */
class KeyManager(
    private val keyFile: File,
    private val wrappingKey: WrappingKey,
    private val random: SecureRandom = defaultRandom,
) {
    /**
     * The stored passphrase, or null when there is none worth keeping: no file,
     * a file that is not a wrapped key, or one the wrapping key no longer opens
     * (a factory reset, an OEM Keystore bug).
     *
     * @throws IOException if the file exists and cannot be read. That is not
     *   "lost": a transient read failure must not be a reason to discard a
     *   database.
     */
    fun load(): DatabaseKey? {
        val plain = if (keyFile.exists()) unwrapOrNull(keyFile.readBytes()) else null
        return when {
            plain == null -> {
                null
            }

            plain.size != PASSPHRASE_BYTES -> {
                plain.fill(0)
                null
            }

            else -> {
                DatabaseKey(plain)
            }
        }
    }

    private fun unwrapOrNull(wrapped: ByteArray): ByteArray? =
        try {
            wrappingKey.unwrap(wrapped)
        } catch (_: UnwrapFailedException) {
            null
        }

    /** Makes a new passphrase, replaces whatever is in [keyFile] with it, and returns it. */
    fun create(): DatabaseKey {
        val plain = ByteArray(PASSPHRASE_BYTES).also(random::nextBytes)
        try {
            writeAtomically(wrappingKey.wrap(plain))
        } catch (failure: IOException) {
            plain.fill(0)
            throw failure
        }
        return DatabaseKey(plain)
    }

    /**
     * Written beside and renamed over, so a crash leaves the old file or the new
     * one and never half of either.
     */
    private fun writeAtomically(bytes: ByteArray) {
        val temp = File(keyFile.parentFile, keyFile.name + ".tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(keyFile)) {
            temp.delete()
            throw IOException("Could not replace the key file")
        }
    }

    companion object {
        const val KEY_FILE_NAME = "db.key"
        const val PASSPHRASE_BYTES = 32

        /** The app's: `filesDir/db.key`, sealed by the Keystore key. */
        fun forContext(context: Context): KeyManager =
            KeyManager(
                keyFile = File(context.filesDir, KEY_FILE_NAME),
                wrappingKey = AesGcmWrappingKey(KeystoreSecretKey()::get),
            )
    }
}
