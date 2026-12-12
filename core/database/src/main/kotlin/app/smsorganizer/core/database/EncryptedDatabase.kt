package app.smsorganizer.core.database

import android.content.Context
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File

/**
 * An opened database, and whether a previous one was thrown away to open it.
 *
 * @param wasRecreated true when the key was missing or unreadable and a database
 *   file the old key sealed was deleted. The labels are gone and the provider
 *   still has every message, so a rescan has to follow; `ScanInbox` (step 2.2)
 *   is what reads this. Nothing reads it yet, and nothing can be observed from
 *   it until then (docs/07 §3.10, TC-KEY-03).
 */
class OpenedDatabase(
    val database: AppDatabase,
    val wasRecreated: Boolean,
)

/**
 * Opens the app database sealed with SQLCipher, from the key in `filesDir`.
 * Nothing here opens the file itself -- Room does that on first use, which is
 * why the open can still fail afterwards and callers treat the database as
 * something that may be unavailable (`ClassifyAndNotify`).
 */
fun openEncryptedDatabase(
    context: Context,
    keys: KeyManager = KeyManager.forContext(context),
): OpenedDatabase {
    SqlCipherLibrary.load()
    return openDatabase(
        keys = keys,
        databaseFile = context.getDatabasePath(DATABASE_NAME),
        deleteDatabase = { context.deleteDatabase(DATABASE_NAME) },
    ) { passphrase ->
        // SQLCipher keeps the array it is given for as long as the database is
        // open -- every pooled connection re-keys from it -- so it gets a copy
        // and that copy lives with the process. Ours is wiped by the caller.
        buildAppDatabase(context, DATABASE_NAME, SupportOpenHelperFactory(passphrase.copyOf()))
    }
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
): OpenedDatabase {
    val existing = keys.load()
    if (existing != null) {
        return existing.use { OpenedDatabase(build(it.passphrase), wasRecreated = false) }
    }
    val hadDatabase = databaseFile.exists()
    if (hadDatabase) deleteDatabase()
    return keys.create().use { OpenedDatabase(build(it.passphrase), wasRecreated = hadDatabase) }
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
