package app.smsorganizer.core.telephony

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.util.UUID

/**
 * The file the platform writes a downloaded MMS into (step 1.5c-iii).
 *
 * `SmsManager.downloadMultimediaMessage` does not hand the bytes back. It takes
 * a `content://` uri and has Android's own MmsService fetch the message and
 * write the PDU there, from **another process**. So the app has to offer a uri
 * that process can open for writing, and a `ContentProvider` is the only kind
 * of uri that crosses a process boundary -- which is why this class exists at
 * all rather than a path in the cache directory.
 *
 * **That is also what lets this app receive an MMS with no `INTERNET`
 * permission.** The HTTP fetch happens in the platform's process against the
 * carrier's MMSC, not in ours; all we ever touch is a local file. NFR-1 forbids
 * the permission outright and TC-ROLE-04 fails the build if one appears, so an
 * implementation that did its own HTTP -- which is what the common third-party
 * MMS libraries do -- was never an option here.
 *
 * Not exported, and `grantUriPermissions="true"` in the manifest: nothing may
 * list or guess these uris, and the platform reaches one only because it was
 * handed that one uri. This is the shape AOSP's own Messaging app uses for the
 * same call.
 *
 * Everything but [openFile] is unsupported on purpose. This is a file handle
 * and not a table: there is nothing here to query, and a provider that answered
 * a query would be answering one from whatever got hold of a uri.
 */
class MmsPduProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    /**
     * The PDU file for this uri, created if the platform is about to write it.
     *
     * Only the last path segment is used, and only after [isToken] has checked
     * it: a segment is a name this app minted, so anything else is either a
     * mistake or an attempt to name a file outside the directory. `..` is the
     * reason -- `File(dir, "../../databases/x")` resolves outside `dir`, and a
     * provider that opened it for writing would hand out write access to the
     * app's own storage.
     *
     * The mode is the caller's, and it is parsed by the platform's own
     * `ParcelFileDescriptor.parseMode` -- which is what AOSP's `FileProvider`
     * does, and for a reason worth naming: `"wa"` means append, and a table of
     * our own that mapped every write mode to `CREATE or TRUNCATE` would throw
     * away a PDU another process had half written and report success.
     */
    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor {
        val token = uri.lastPathSegment
        require(token != null && isToken(token)) { "MmsPduProvider: $uri does not name a PDU" }
        val directory = directory(requireNotNull(context) { "MmsPduProvider: no context" })
        return ParcelFileDescriptor.open(File(directory, token), ParcelFileDescriptor.parseMode(mode))
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String = PDU_TYPE

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    /**
     * Removes the PDU this uri names.
     *
     * Called once the message is stored, and it matters: a PDU is the whole of
     * somebody's message, body and photo, sitting in the cache directory. The
     * download path deletes it whatever happened, which is the only reason this
     * one write operation is implemented.
     */
    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        val token = uri.lastPathSegment?.takeIf(::isToken) ?: return 0
        val directory = directory(requireNotNull(context) { "MmsPduProvider: no context" })
        return if (File(directory, token).delete()) 1 else 0
    }

    companion object {
        /**
         * What a notification-ind's content location is swapped for before it
         * is handed to another process. `transactionId` would do as a name, but
         * it comes from the carrier, and a value from off the device must not
         * decide a file name.
         */
        fun uriFor(
            context: Context,
            token: String,
        ): Uri {
            require(isToken(token)) { "MmsPduProvider: $token is not a PDU name" }
            return Uri
                .Builder()
                .scheme("content")
                .authority(authority(context))
                .appendPath(PDU_PATH)
                .appendPath(token)
                .build()
        }

        /** A fresh name for one download, unguessable and ours. */
        fun newToken(): String = UUID.randomUUID().toString().replace("-", "")

        /**
         * Derived from the package name rather than written out, because the
         * debug build carries `applicationIdSuffix .debug` and two providers
         * cannot claim one authority on the same phone -- which is what stops a
         * debug build installing alongside a release one.
         */
        fun authority(context: Context): String = "${context.packageName}.mmspdu"

        /** 32 hex characters: what [newToken] makes, and nothing else. */
        private fun isToken(token: String): Boolean =
            token.length == TOKEN_LENGTH && token.all { it in '0'..'9' || it in 'a'..'f' }

        private fun directory(context: Context): File = File(context.cacheDir, PDU_PATH).apply { mkdirs() }

        private const val PDU_PATH = "pdu"
        private const val PDU_TYPE = "application/vnd.wap.mms-message"
        private const val TOKEN_LENGTH = 32
    }
}
