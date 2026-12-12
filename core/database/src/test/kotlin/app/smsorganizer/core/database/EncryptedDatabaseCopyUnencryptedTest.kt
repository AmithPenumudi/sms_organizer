package app.smsorganizer.core.database

import android.content.Context
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import javax.crypto.KeyGenerator

/**
 * That SQLCipher is handed a **copy** of the passphrase (docs/04 §4, ADR-0014),
 * on **UNENCRYPTED** Room: the factory the app asks for is replaced by a
 * recording one over Android's own SQLite, because SQLCipher's native library
 * cannot load under Robolectric (docs/07 §3.10). What is proved is the
 * handling of the array, not SQLCipher.
 *
 * SQLCipher keeps the array it is given for the life of the process. If it were
 * given the one the app then wipes, every later pooled connection would key
 * with zeros and fail to open the file.
 */
@RunWith(RobolectricTestRunner::class)
class EncryptedDatabaseCopyUnencryptedTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the factory is given the passphrase and it is still intact after the app has wiped its own`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val keys = KeyManager(File(folder.root, "db.key"), AesGcmWrappingKey { secret })
        val given = mutableListOf<ByteArray>()

        val database =
            openEncryptedDatabase(context, keys) { passphrase ->
                given += passphrase
                FrameworkSQLiteOpenHelperFactory()
            }
        database.openHelper.writableDatabase
        database.close()

        val stored = keys.load()!!.use { it.passphrase.copyOf() }
        assertThat(given).hasSize(1)
        assertThat(given.single()).isEqualTo(stored)
        assertThat(given.single().any { it != 0.toByte() }).isTrue()
    }
}
