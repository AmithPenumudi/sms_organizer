package app.smsorganizer.core.database

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * TC-KEY-01's JVM half, and what [KeyManager] decides about a file (TC-KEY-03).
 *
 * The wrapping key is an ordinary AES key held by the test; everything else --
 * the file layout, the IV, what counts as unreadable -- is the production code.
 * What this cannot say is that the real Android Keystore holds up: docs/07 §7.2,
 * row 2.1-a.
 */
class KeyManagerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val secret: SecretKey = newSecret()
    private val keyFile: File by lazy { File(folder.root, "db.key") }

    private fun manager(key: SecretKey = secret) = KeyManager(keyFile, AesGcmWrappingKey { key })

    @Test
    fun `the passphrase read after a restart is the one that was made`() {
        val made = manager().create().use { it.passphrase.copyOf() }

        // A new manager over the same file is what a new process has.
        val read = manager().load()

        assertThat(read).isNotNull()
        assertThat(read!!.use { it.passphrase.copyOf() }).isEqualTo(made)
    }

    @Test
    fun `a passphrase is 32 bytes and not the same twice`() {
        val first = manager().create().use { it.passphrase.copyOf() }
        val second = manager().create().use { it.passphrase.copyOf() }

        // The literal, not the constant: an assertion about what the value *is*
        // that read it from the code under test would move with a mutation of it.
        assertThat(first).hasLength(32)
        assertThat(first.any { it != 0.toByte() }).isTrue()
        assertThat(first).isNotEqualTo(second)
    }

    @Test
    fun `no file means no key`() {
        assertThat(manager().load()).isNull()
    }

    @Test
    fun `a file that is not a wrapped key means no key`() {
        for (junk in listOf(ByteArray(0), byteArrayOf(1), ByteArray(40) { 7 }, "plain text".toByteArray())) {
            keyFile.writeBytes(junk)

            assertThat(manager().load()).isNull()
        }
    }

    @Test
    fun `a file with one altered byte means no key`() {
        manager().create().close()
        val bytes = keyFile.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        keyFile.writeBytes(bytes)

        assertThat(manager().load()).isNull()
    }

    @Test
    fun `a file sealed by a key that is gone means no key`() {
        manager().create().close()

        // The Keystore key was lost and a new one made under the same alias.
        assertThat(manager(newSecret()).load()).isNull()
    }

    @Test
    fun `a file in a format this build does not know means no key`() {
        manager().create().close()
        val bytes = keyFile.readBytes()
        // The format byte is not covered by the GCM tag, so only an explicit
        // check refuses a file a later format wrote.
        bytes[0] = 2
        keyFile.writeBytes(bytes)

        assertThat(manager().load()).isNull()
    }

    @Test
    fun `a sealed value of the wrong length is not a key`() {
        keyFile.writeBytes(AesGcmWrappingKey { secret }.wrap(ByteArray(16) { 9 }))

        assertThat(manager().load()).isNull()
    }

    @Test
    fun `a file that cannot be read is an error and not a missing key`() {
        // A directory where the file should be: exists, cannot be read. Treating
        // this as "no key" would delete a database over a transient failure.
        assertThat(keyFile.mkdir()).isTrue()

        assertThrows(IOException::class.java) { manager().load() }
    }

    @Test
    fun `the passphrase is not on disk in the clear`() {
        val made = manager().create().use { it.passphrase.copyOf() }

        val onDisk = keyFile.readBytes().toList()

        assertThat(onDisk.windowed(made.size).any { it == made.toList() }).isFalse()
    }

    @Test
    fun `closing a key wipes it`() {
        val key = manager().create()

        key.close()

        assertThat(key.passphrase.all { it == 0.toByte() }).isTrue()
    }

    @Test
    fun `making a key replaces the old one`() {
        val old = manager().create().use { it.passphrase.copyOf() }
        val new = manager().create().use { it.passphrase.copyOf() }

        val read = manager().load()!!.use { it.passphrase.copyOf() }

        assertThat(read).isEqualTo(new)
        assertThat(read).isNotEqualTo(old)
        assertThat(File(folder.root, "db.key.tmp").exists()).isFalse()
    }

    private companion object {
        fun newSecret(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
}
