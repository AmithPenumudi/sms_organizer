package app.smsorganizer.core.data

import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.BackupFormatException
import app.smsorganizer.core.domain.BackupSource
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.SecureRandom

/**
 * The encrypted export's construction (FR-B4, step 2.7c, ADR-0026): the header is bound to the ciphertext, **a file
 * cut at any segment boundary fails**, a wrong passphrase and a damaged file are one error, the key is derived once,
 * and the passphrase is cleared.
 */
class TinkBackupCipherTest {
    private var derivations = 0
    private val cipher =
        TinkBackupCipher(SecureRandom(), iterations = FAST) { chars, salt, count ->
            derivations++
            TinkBackupCipher.pbkdf2(chars, salt, count)
        }

    private val plain = ByteArray(40_000) { (it % 251).toByte() }

    private class Sink : BackupDestination {
        val bytes = ByteArrayOutputStream()
        var discarded = 0

        override fun open(): OutputStream = bytes

        override suspend fun discard() {
            discarded++
        }
    }

    private fun source(bytes: ByteArray) = BackupSource { ByteArrayInputStream(bytes) }

    private fun encrypt(
        data: ByteArray = plain,
        passphrase: String = PASS,
    ): ByteArray {
        val sink = Sink()
        cipher.encrypting(sink, passphrase.toCharArray()).open().use { it.write(data) }
        return sink.bytes.toByteArray()
    }

    private fun decrypt(
        file: ByteArray,
        passphrase: String = PASS,
    ): ByteArray = cipher.decrypting(source(file), passphrase.toCharArray()).open().use { it.readBytes() }

    private fun failure(block: () -> Unit): String = assertThrows(BackupFormatException::class.java, block).reason

    @Test
    fun `an export decrypts to what was written`() {
        assertThat(decrypt(encrypt())).isEqualTo(plain)
    }

    @Test
    fun `with the real settings too`() {
        val real = TinkBackupCipher()
        val sink = Sink()
        real.encrypting(sink, PASS.toCharArray()).open().use { it.write(plain) }
        val back = real.decrypting(source(sink.bytes.toByteArray()), PASS.toCharArray()).open().use { it.readBytes() }

        assertThat(back).isEqualTo(plain)
        assertThat(ByteArrayInputStream(sink.bytes.toByteArray()).readNBytes(9).copyOfRange(8, 9)[0]).isEqualTo(1)
    }

    @Test
    fun `the file starts with the magic and the header, and the plain text is nowhere in it`() {
        val file = encrypt("a message body that must not be readable".toByteArray())

        assertThat(file.copyOf(8)).isEqualTo(TinkBackupCipher.MAGIC)
        assertThat(String(file, Charsets.ISO_8859_1)).doesNotContain("must not be readable")
        assertThat(file.size).isGreaterThan(TinkBackupCipher.HEADER_BYTES + 40)
    }

    @Test
    fun `two exports of the same thing differ, because the salt is new each time`() {
        assertThat(encrypt()).isNotEqualTo(encrypt())
        assertThat(encrypt().copyOfRange(13, 29)).isNotEqualTo(encrypt().copyOfRange(13, 29))
    }

    // ---- wrong passphrase and damage are one error ----

    @Test
    fun `a wrong passphrase says wrong or damaged, and gives no plaintext`() {
        val file = encrypt()

        assertThat(failure { decrypt(file, "another passphrase") }).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
    }

    @Test
    fun `a flipped byte in the body says the same`() {
        val file = encrypt().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }

        assertThat(failure { decrypt(file) }).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
    }

    @Test
    fun `a flipped byte in the salt fails, because the header is authenticated and the key differs`() {
        val file = encrypt().also { it[20] = (it[20].toInt() xor 1).toByte() }

        assertThat(failure { decrypt(file) }).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
    }

    /**
     * The point of binding the header: with the iteration count lowered, the key is **different**, and even if it
     * were not, the header is associated data, so the file fails and does not open weaker.
     */
    @Test
    fun `a changed iteration count fails inside the accepted range`() {
        val file = encrypt()
        val lowered =
            file.copyOf().also {
                it[12] = (it[12].toInt() xor 0x10).toByte()
            } // 100,000 -> a different count in range

        assertThat(failure { decrypt(lowered) }).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
    }

    // ---- truncation ----

    /** Every cut at a segment boundary, the case a construction that does not mark its last segment gets wrong. */
    @Test
    fun `a file cut at any segment boundary fails and never returns a short plaintext`() {
        val file = encrypt(ByteArray(SEGMENT * 4 + 100) { it.toByte() })
        val boundaries = (1..(file.size / SEGMENT)).map { it * SEGMENT }.filter { it < file.size }

        assertThat(boundaries.size).isAtLeast(4)
        for (cut in boundaries) {
            assertThat(failure { decrypt(file.copyOf(cut)) }).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
        }
    }

    @Test
    fun `the final segment removed, and the final bytes removed, both fail`() {
        val file = encrypt(ByteArray(SEGMENT * 3) { it.toByte() })

        for (cut in listOf(
            file.size - 1,
            file.size - 16,
            file.size - 17,
            file.size - SEGMENT,
            file.size - SEGMENT - 1,
        )) {
            assertThat(failure { decrypt(file.copyOf(cut)) }).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
        }
    }

    @Test
    fun `a file with nothing after the header fails`() {
        assertThat(failure { decrypt(encrypt().copyOf(TinkBackupCipher.HEADER_BYTES)) })
            .isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
    }

    @Test
    fun `an empty export is empty and still authenticated`() {
        val file = encrypt(ByteArray(0))

        assertThat(decrypt(file)).isEmpty()
        assertThat(failure { decrypt(file.copyOf(file.size - 1)) }).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
    }

    // ---- the header is checked before anything slow runs ----

    @Test
    fun `an iteration count outside the range is refused before the key is derived`() {
        val file = encrypt()
        derivations = 0

        for (count in listOf(TinkBackupCipher.MIN_ITERATIONS - 1, TinkBackupCipher.MAX_ITERATIONS + 1, 0, -1)) {
            val crafted = file.copyOf().also { withCount(it, count) }
            assertThat(failure { decrypt(crafted) }).isEqualTo(TinkBackupCipher.BAD_ITERATIONS)
        }
        assertThat(derivations).isEqualTo(0)
    }

    @Test
    fun `the limits themselves are in range and reach the key derivation`() {
        val file = encrypt()
        val asked = mutableListOf<Int>()
        val stub =
            TinkBackupCipher(SecureRandom(), FAST) { _, _, count ->
                asked += count
                ByteArray(32)
            }

        for (count in listOf(TinkBackupCipher.MIN_ITERATIONS, TinkBackupCipher.MAX_ITERATIONS)) {
            val crafted = file.copyOf().also { withCount(it, count) }
            val reason =
                assertThrows(BackupFormatException::class.java) {
                    stub.decrypting(source(crafted), PASS.toCharArray()).open().use { it.readBytes() }
                }.reason
            assertThat(reason).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
        }
        assertThat(asked).containsExactly(TinkBackupCipher.MIN_ITERATIONS, TinkBackupCipher.MAX_ITERATIONS).inOrder()
    }

    @Test
    fun `a newer version is named, not called damaged`() {
        val file = encrypt().also { it[8] = 2 }

        assertThat(failure { decrypt(file) }).isEqualTo(TinkBackupCipher.NEWER)
    }

    @Test
    fun `a file that is not encrypted, or is shorter than a header, is not one of ours`() {
        assertThat(
            failure { decrypt("<?xml version='1.0'?><smses/>".toByteArray()) },
        ).isEqualTo(TinkBackupCipher.NOT_ENCRYPTED)
        assertThat(failure { decrypt(TinkBackupCipher.MAGIC) }).isEqualTo(TinkBackupCipher.NOT_ENCRYPTED)
        assertThat(failure { decrypt(ByteArray(0)) }).isEqualTo(TinkBackupCipher.NOT_ENCRYPTED)
    }

    // ---- recognising a file ----

    @Test
    fun `only a file that starts with the magic is encrypted`() {
        assertThat(cipher.isEncrypted(source(encrypt()))).isTrue()
        assertThat(cipher.isEncrypted(source("<?xml version='1.0'?><smses/>".toByteArray()))).isFalse()
        assertThat(cipher.isEncrypted(source(ByteArray(0)))).isFalse()
        assertThat(cipher.isEncrypted(source(TinkBackupCipher.MAGIC.copyOf(7)))).isFalse()
        assertThat(cipher.isEncrypted(source(TinkBackupCipher.MAGIC))).isTrue()
    }

    // ---- once ----

    @Test
    fun `the key is derived once for however many times the file is opened`() {
        val file = encrypt()
        derivations = 0
        val opener = cipher.decrypting(source(file), PASS.toCharArray())

        val first = opener.open().use { it.readBytes() }
        val second = opener.open().use { it.readBytes() }

        assertThat(first).isEqualTo(plain)
        assertThat(second).isEqualTo(plain)
        assertThat(derivations).isEqualTo(1)
    }

    @Test
    fun `a file that changes between the passes is refused`() {
        val one = encrypt()
        val two = encrypt()
        var calls = 0
        val opener =
            cipher.decrypting(
                BackupSource {
                    ByteArrayInputStream(
                        if (calls++ ==
                            0
                        ) {
                            one
                        } else {
                            two
                        },
                    )
                },
                PASS.toCharArray(),
            )
        opener.open().use { it.readBytes() }

        assertThat(failure { opener.open() }).isEqualTo(TinkBackupCipher.CHANGED)
    }

    // ---- clearing ----

    @Test
    fun `the passphrase array is zeroed once the key exists, on export and on import`() {
        val chars = PASS.toCharArray()
        val sink = Sink()
        cipher.encrypting(sink, chars).open().use { it.write(plain) }
        assertThat(chars.all { it == '\u0000' }).isTrue()

        val again = PASS.toCharArray()
        val opener = cipher.decrypting(source(sink.bytes.toByteArray()), again)
        opener.open().use { it.readBytes() }
        assertThat(again.all { it == '\u0000' }).isTrue()
        // The key was cleared too, and the second pass still decrypts: the cipher kept its own copy.
        assertThat(opener.open().use { it.readBytes() }).isEqualTo(plain)
    }

    @Test
    fun `the key handed back by the derivation is zeroed`() {
        var handed: ByteArray? = null
        val spy =
            TinkBackupCipher(SecureRandom(), FAST) { chars, salt, count ->
                TinkBackupCipher.pbkdf2(chars, salt, count).also { handed = it }
            }

        spy.encrypting(Sink(), PASS.toCharArray()).open().use { it.write(plain) }

        assertThat(handed!!.all { it == 0.toByte() }).isTrue()
    }

    @Test
    fun `the array handed to the key derivation is cleared as well`() {
        var handed: CharArray? = null
        val spy =
            TinkBackupCipher(SecureRandom(), FAST) { chars, salt, count ->
                handed = chars
                TinkBackupCipher.pbkdf2(chars, salt, count)
            }

        spy.encrypting(Sink(), PASS.toCharArray()).open().use { it.write(plain) }

        assertThat(handed!!.all { it == '\u0000' }).isTrue()
    }

    /**
     * A file made by version 1 of this format, kept as a resource (synthetic text, a made-up passphrase). **It must
     * open in every later version**: the segment size, the HKDF hash, the key size, the header layout and the key
     * derivation are all in it, and a change to any of them that a round trip through the same code would not notice
     * fails here.
     */
    @Test
    fun `a file written by version one still opens`() {
        val file = checkNotNull(javaClass.getResourceAsStream("/encrypted-v1.bin")).use { it.readBytes() }

        val text = String(decrypt(file, "golden passphrase v1"), Charsets.UTF_8)

        assertThat(text).isEqualTo("synthetic golden plaintext 0123456789\n".repeat(200))
    }

    @Test
    fun `an encrypting destination opens once`() {
        val destination = cipher.encrypting(Sink(), PASS.toCharArray())
        destination.open().close()

        assertThrows(IllegalStateException::class.java) { destination.open() }
    }

    @Test
    fun `discard goes to the destination it wraps`() {
        val sink = Sink()

        runBlocking { cipher.encrypting(sink, PASS.toCharArray()).discard() }

        assertThat(sink.discarded).isEqualTo(1)
    }

    // ---- the same words ----

    @Test
    fun `the same words composed differently open the same file`() {
        val composed = "café au lait, deux sucres"
        val decomposed = "café au lait, deux sucres"

        assertThat(decrypt(encrypt(passphrase = composed), decomposed)).isEqualTo(plain)
    }

    @Test
    fun `compatibility forms are folded, and different words are not`() {
        val file = encrypt(passphrase = "ＡＢＣＤＥＦＧＨＩＪＫＬ")

        assertThat(decrypt(file, "ABCDEFGHIJKL")).isEqualTo(plain)
        assertThat(failure { decrypt(file, "ABCDEFGHIJKM") }).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
    }

    @Test
    fun `case matters and so do spaces`() {
        val file = encrypt()

        assertThat(failure { decrypt(file, PASS.uppercase()) }).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
        assertThat(failure { decrypt(file, "$PASS ") }).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
    }

    private fun withCount(
        file: ByteArray,
        count: Int,
    ) {
        for (i in 0 until 4) file[9 + i] = (count ushr (24 - 8 * i)).toByte()
    }

    private companion object {
        const val PASS = "correct horse battery"
        const val FAST = TinkBackupCipher.MIN_ITERATIONS
        const val SEGMENT = TinkBackupCipher.SEGMENT_BYTES
    }
}
