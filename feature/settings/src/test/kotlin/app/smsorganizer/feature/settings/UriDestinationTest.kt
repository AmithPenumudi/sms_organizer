package app.smsorganizer.feature.settings

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

/**
 * The file a user chose through the picker (step 2.7a). **A failed export deletes the document the picker created**, so
 * there is never a file that looks like a backup and is not one; and that clean-up must never throw, because the export
 * has already failed.
 */
@RunWith(RobolectricTestRunner::class)
class UriDestinationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val uri: Uri = DocumentsContract.buildDocumentUri(AUTHORITY, "doc1")
    private lateinit var provider: FakeDocumentsProvider

    class FakeDocumentsProvider : ContentProvider() {
        lateinit var file: File
        val deleted = mutableListOf<Uri>()
        var failDelete = false
        var noStream = false

        override fun onCreate() = true

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? {
            if (noStream) return null
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        }

        override fun call(
            method: String,
            arg: String?,
            extras: Bundle?,
        ): Bundle? {
            if (method == "android:deleteDocument") {
                if (failDelete) error("provider is gone")
                deleted += extras!!.getParcelable("uri", Uri::class.java)!!
                return Bundle()
            }
            return null
        }

        override fun query(
            uri: Uri,
            projection: Array<String>?,
            selection: String?,
            selectionArgs: Array<String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String? = null

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<String>?,
        ) = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<String>?,
        ) = 0
    }

    @Before
    fun register() {
        provider = Robolectric.setupContentProvider(FakeDocumentsProvider::class.java, AUTHORITY)
        provider.file = File.createTempFile("export", ".xml")
    }

    @Test
    fun `it opens the chosen file for writing, and what is written is in the file`() {
        UriDestination(context.contentResolver, uri).open().use { it.write("hello".toByteArray()) }

        assertThat(provider.file.readText()).isEqualTo("hello")
    }

    @Test
    fun `writing replaces what was in the file, it does not append to it`() {
        provider.file.writeText("old old old old")

        UriDestination(context.contentResolver, uri).open().use { it.write("new".toByteArray()) }

        assertThat(provider.file.readText()).isEqualTo("new")
    }

    @Test
    fun `a provider that hands back no stream is an error to report, not a null to trip over`() {
        provider.noStream = true

        val thrown = runCatching { UriDestination(context.contentResolver, uri).open() }.exceptionOrNull()

        assertThat(thrown).isInstanceOf(IOException::class.java)
    }

    @Test
    fun `discarding asks the provider to delete exactly that document`() =
        runBlocking<Unit> {
            UriDestination(context.contentResolver, uri).discard()

            assertThat(provider.deleted).containsExactly(uri)
        }

    @Test
    fun `a clean-up that fails is swallowed, because the export has already failed`() =
        runBlocking<Unit> {
            provider.failDelete = true

            UriDestination(context.contentResolver, uri).discard()

            assertThat(provider.deleted).isEmpty()
        }

    private companion object {
        const val AUTHORITY = "app.smsorganizer.test.documents"
    }
}
