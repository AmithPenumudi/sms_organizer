package app.smsorganizer.core.data

import app.smsorganizer.core.domain.BackupCipher
import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.BackupFormatException
import app.smsorganizer.core.domain.BackupSource
import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The passphrase-encrypted export (FR-B4, step 2.7c, ADR-0026): a 29-byte cleartext header (magic, version,
 * PBKDF2 iterations, salt), then the plain XML encrypted with AES-256-GCM/HKDF in 4 KiB segments **with the header as
 * associated data**, so a lowered iteration count or a swapped salt makes the file fail and not weaker.
 *
 * [kdf] is a parameter so that a test can count how often the (slow) derivation runs and can make it fast.
 */
class TinkBackupCipher(
    private val random: SecureRandom = SecureRandom(),
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val kdf: (passphrase: CharArray, salt: ByteArray, iterations: Int) -> ByteArray = ::pbkdf2,
) : BackupCipher {
    override fun encrypting(
        destination: BackupDestination,
        passphrase: CharArray,
    ): BackupDestination =
        object : BackupDestination {
            private var passphraseLeft: CharArray? = passphrase

            override fun open(): OutputStream {
                val chars = checkNotNull(passphraseLeft) { "an encrypting destination is opened once" }
                passphraseLeft = null
                val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
                val header = header(iterations, salt)
                val aead = streamingAead(chars, salt, iterations)
                val out = destination.open()
                return try {
                    out.write(header)
                    aead.newEncryptingStream(out, header)
                } catch (failure: IOException) {
                    out.close()
                    throw failure
                }
            }

            override suspend fun discard() = destination.discard()
        }

    override fun decrypting(
        source: BackupSource,
        passphrase: CharArray,
    ): BackupSource =
        object : BackupSource {
            private var passphraseLeft: CharArray? = passphrase
            private var derivedFor: List<Byte>? = null
            private var aead: StreamingAead? = null

            override fun open(): InputStream {
                val input = source.open()
                var opened = false
                try {
                    val header = readHeader(input)
                    val cipher = cipherFor(header)
                    return WrongKeyOrDamage(cipher.newDecryptingStream(input, header)).also { opened = true }
                } finally {
                    if (!opened) input.close()
                }
            }

            /** The key is derived on the first open and reused: the second pass does not pay for it again. */
            private fun cipherFor(header: ByteArray): StreamingAead {
                val seen = derivedFor
                val ready = aead
                if (ready != null && seen != null) {
                    if (seen != header.toList()) throw BackupFormatException(CHANGED)
                    return ready
                }
                val chars = checkNotNull(passphraseLeft) { "the passphrase was used and cleared" }
                passphraseLeft = null
                val buffer = ByteBuffer.wrap(header)
                buffer.position(ITERATIONS_AT)
                val count = buffer.int
                val salt = header.copyOfRange(SALT_AT, HEADER_BYTES)
                return streamingAead(chars, salt, count).also {
                    aead = it
                    derivedFor = header.toList()
                }
            }
        }

    override fun isEncrypted(source: BackupSource): Boolean =
        source.open().use { input ->
            val first = ByteArray(MAGIC.size)
            var read = 0
            while (read < first.size) {
                val n = input.read(first, read, first.size - read)
                if (n < 0) break
                read += n
            }
            // A short file leaves the rest of the buffer zero, which is not the magic.
            first.contentEquals(MAGIC)
        }

    /** Derives the key, builds the cipher, and **zeroes the passphrase and the key**: Tink keeps its own copy. */
    private fun streamingAead(
        passphrase: CharArray,
        salt: ByteArray,
        count: Int,
    ): StreamingAead {
        val usable = normalised(passphrase)
        val key = kdf(usable, salt, count)
        return try {
            AesGcmHkdfStreaming(key, HKDF_HASH, KEY_BYTES, SEGMENT_BYTES, 0)
        } finally {
            key.fill(0)
            usable.fill('\u0000')
            passphrase.fill('\u0000')
        }
    }

    /** The header, checked before anything slow runs: a crafted file must not be able to ask a phone for hours. */
    private fun readHeader(input: InputStream): ByteArray {
        val header = ByteArray(HEADER_BYTES)
        var read = 0
        while (read < header.size) {
            val n = input.read(header, read, header.size - read)
            if (n < 0) throw BackupFormatException(NOT_ENCRYPTED)
            read += n
        }
        val problem = problemWith(header)
        if (problem != null) throw BackupFormatException(problem)
        return header
    }

    private fun problemWith(header: ByteArray): String? {
        val count = ByteBuffer.wrap(header, ITERATIONS_AT, Int.SIZE_BYTES).int
        return when {
            !header.copyOfRange(0, MAGIC.size).contentEquals(MAGIC) -> NOT_ENCRYPTED
            header[VERSION_AT] != VERSION -> NEWER
            count !in MIN_ITERATIONS..MAX_ITERATIONS -> BAD_ITERATIONS
            else -> null
        }
    }

    /** Turns the cipher's one failure into the file's one reason: it cannot tell a wrong passphrase from damage. */
    private class WrongKeyOrDamage(
        input: InputStream,
    ) : FilterInputStream(input) {
        override fun read(): Int = guarded { super.read() }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = guarded { super.read(b, off, len) }

        private inline fun guarded(block: () -> Int): Int =
            try {
                block()
            } catch (failure: IOException) {
                throw BackupFormatException(WRONG_OR_DAMAGED, failure)
            }
    }

    companion object {
        const val DEFAULT_ITERATIONS = 600_000
        const val MIN_ITERATIONS = 100_000
        const val MAX_ITERATIONS = 10_000_000
        const val HEADER_BYTES = 29
        const val SEGMENT_BYTES = 4_096

        private const val SALT_BYTES = 16
        private const val KEY_BYTES = 32
        private const val VERSION_AT = 8
        private const val ITERATIONS_AT = 9
        private const val SALT_AT = 13
        private const val VERSION: Byte = 1
        private const val HKDF_HASH = "HmacSha256"
        val MAGIC = "SMSORGEN".toByteArray(Charsets.US_ASCII)

        const val NOT_ENCRYPTED = "the file is not one of this app's encrypted backups"
        const val NEWER = "the file was made by a newer version of this app"
        const val BAD_ITERATIONS = "the file's key settings are outside what this app accepts"
        const val WRONG_OR_DAMAGED = "the passphrase is wrong, or the file is damaged"
        const val CHANGED = "the file changed while it was being read"

        private fun header(
            iterations: Int,
            salt: ByteArray,
        ): ByteArray =
            ByteBuffer
                .allocate(HEADER_BYTES)
                .put(MAGIC)
                .put(VERSION)
                .putInt(iterations)
                .put(salt)
                .array()

        /** NFKC, so the same words typed on a keyboard that composes differently open the same file. */
        private fun normalised(passphrase: CharArray): CharArray {
            val text = CharBuffer.wrap(passphrase)
            if (Normalizer.isNormalized(text, Normalizer.Form.NFKC)) return passphrase.copyOf()
            return Normalizer.normalize(text, Normalizer.Form.NFKC).toCharArray()
        }

        internal fun pbkdf2(
            passphrase: CharArray,
            salt: ByteArray,
            iterations: Int,
        ): ByteArray {
            val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BYTES * Byte.SIZE_BITS)
            try {
                return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        }
    }
}
