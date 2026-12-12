package app.smsorganizer.core.database

import android.content.Context
import androidx.sqlite.db.SupportSQLiteOpenHelper
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File

/**
 * Opens the app database sealed with SQLCipher, from the key in `filesDir`.
 * Nothing here opens the file itself -- Room does that on first use, which is
 * why the open can still fail afterwards and callers treat the database as
 * something that may be unavailable (`ClassifyAndNotify`).
 *
 * **There is no "was recreated" answer.** A database discarded because its key
 * was lost comes back empty, with no `scan_state`, and the scan starts whenever
 * it finds no completed scan (`ScanInbox.isNeeded`, ADR-0016) -- the same
 * condition as a first launch, so the two cannot be told apart and do not need
 * to be.
 *
 * @param helperFactoryFor what turns the passphrase into the open-helper factory;
 *   SQLCipher's in the app. A parameter so a test can hand it a recording one and
 *   see that SQLCipher is given a **copy** of the passphrase (docs/04 §4) --
 *   without the native library, which Robolectric cannot load.
 */
fun openEncryptedDatabase(
    context: Context,
    keys: KeyManager = KeyManager.forContext(context),
    helperFactoryFor: (ByteArray) -> SupportSQLiteOpenHelper.Factory = ::sqlCipherFactory,
): AppDatabase =
    openDatabase(
        keys = keys,
        databaseFile = context.getDatabasePath(DATABASE_NAME),
        deleteDatabase = { context.deleteDatabase(DATABASE_NAME) },
    ) { passphrase ->
        // SQLCipher keeps the array it is given for as long as the database is
        // open -- every pooled connection re-keys from it -- so it gets a copy
        // and that copy lives with the process. Ours is wiped by the caller.
        buildAppDatabase(context, DATABASE_NAME, helperFactoryFor(passphrase.copyOf()))
    }

/** SQLCipher's factory, after loading its native library (see [SqlCipherLibrary]). */
internal fun sqlCipherFactory(passphrase: ByteArray): SupportSQLiteOpenHelper.Factory {
    SqlCipherLibrary.load()
    return SupportOpenHelperFactory(passphrase)
}

/**
 * The recovery rule, separated from SQLCipher and Android so it can be tested
 * on a JVM (docs/07 §3.10, TC-KEY-03).
 *
 * A usable key opens what is there. No usable key means no way into an existing
 * file, so that file is deleted **first** and a new key written second; see
 * [KeyManager].
 *
 * @param deleteDatabase removes the database file and its `-wal`, `-shm` and
 *   `-journal` companions.
 */
internal fun openDatabase(
    keys: KeyManager,
    databaseFile: File,
    deleteDatabase: () -> Unit,
    build: (passphrase: ByteArray) -> AppDatabase,
): AppDatabase {
    val existing = keys.load()
    if (existing != null) {
        return existing.use { build(it.passphrase) }
    }
    if (databaseFile.exists()) deleteDatabase()
    return keys.create().use { build(it.passphrase) }
}

/**
 * SQLCipher's native library. The AAR ships `libsqlcipher.so` but never loads
 * it: without this call the first query dies with `UnsatisfiedLinkError`.
 * Robolectric cannot load it either, which is why the JVM tests run on plain
 * Room (docs/07 §3.10).
 */
internal object SqlCipherLibrary {
    @Volatile private var loaded = false

    fun load() {
        if (loaded) return
        System.loadLibrary("sqlcipher")
        loaded = true
    }
}
