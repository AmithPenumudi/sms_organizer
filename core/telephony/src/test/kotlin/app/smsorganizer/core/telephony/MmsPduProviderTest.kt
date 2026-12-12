package app.smsorganizer.core.telephony

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import java.io.File

/**
 * The file the platform writes a downloaded MMS into (step 1.5c-iii).
 *
 * Through a real `ContentResolver` and the real provider, because the whole
 * point of the class is that a *different process* opens the uri: a test that
 * called `openFile` directly would skip the part that can be wrong. What a JVM
 * test cannot do is be that other process, which is why row 1.5c-iii-a of docs/07 §7.2
 * exists.
 *
 * The write/read pair stands in for it: the bytes go in through the resolver
 * exactly as the MmsService writes them, and come back out the way
 * `MmsDownloadedReceiver` reads them.
 */
@RunWith(RobolectricTestRunner::class)
class MmsPduProviderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var resolver: ContentResolver

    @Before
    fun registerTheProvider() {
        // The authority has to be passed, not just registered: Robolectric
        // sends `openOutputStream` through the *real* `ContentResolver`, which
        // goes via `ContentProvider$Transport` and refuses a uri whose
        // authority does not match the provider's own `ProviderInfo`
        // (docs/08 §7). `registerProviderInternal` alone leaves it null.
        val provider =
            Robolectric.setupContentProvider(MmsPduProvider::class.java, MmsPduProvider.authority(context))
        ShadowContentResolver.registerProviderInternal(MmsPduProvider.authority(context), provider)
        resolver = context.contentResolver
    }

    @Test
    fun `what the platform writes is what comes back out`() {
        val uri = MmsPduProvider.uriFor(context, MmsPduProvider.newToken())
        val pdu = byteArrayOf(0x8C.toByte(), 0x84.toByte(), 0x01, 0x02, 0x03)

        resolver.openOutputStream(uri)?.use { it.write(pdu) }

        assertThat(resolver.openInputStream(uri)?.use { it.readBytes() }).isEqualTo(pdu)
    }

    @Test
    fun `two downloads do not share a file`() {
        val first = MmsPduProvider.uriFor(context, MmsPduProvider.newToken())
        val second = MmsPduProvider.uriFor(context, MmsPduProvider.newToken())

        // Two MMS arriving seconds apart is ordinary, and the second would
        // overwrite the first if the name were anything but per-download.
        resolver.openOutputStream(first)?.use { it.write(byteArrayOf(1)) }
        resolver.openOutputStream(second)?.use { it.write(byteArrayOf(2)) }

        assertThat(resolver.openInputStream(first)?.use { it.readBytes() }).isEqualTo(byteArrayOf(1))
        assertThat(resolver.openInputStream(second)?.use { it.readBytes() }).isEqualTo(byteArrayOf(2))
    }

    @Test
    fun `a PDU is gone once it has been deleted`() {
        val uri = MmsPduProvider.uriFor(context, MmsPduProvider.newToken())
        resolver.openOutputStream(uri)?.use { it.write(byteArrayOf(1, 2, 3)) }

        // A PDU is the whole of somebody's message -- the body and the photo --
        // sitting in the cache directory, so the receive path deletes it
        // whatever happened to the download.
        assertThat(resolver.delete(uri, null, null)).isEqualTo(1)

        assertThat(runCatching { resolver.openInputStream(uri) }.isFailure).isTrue()
    }

    @Test
    fun `deleting a PDU that is not there is not an error`() {
        // The failure path deletes without knowing whether anything was ever
        // written, which is the common case: a download that failed wrote
        // nothing at all.
        val uri = MmsPduProvider.uriFor(context, MmsPduProvider.newToken())

        assertThat(resolver.delete(uri, null, null)).isEqualTo(0)
    }

    @Test
    fun `a uri naming a file outside the directory is refused`() {
        // The provider is reached by another process, so the segment is input,
        // not a constant. `File(dir, "../../databases/x")` resolves outside
        // `dir`, and opening that for writing would hand out write access to
        // the app's own storage.
        val traversal =
            android.net.Uri
                .Builder()
                .scheme("content")
                .authority(MmsPduProvider.authority(context))
                .appendPath("pdu")
                .appendPath("../../databases/messages.db")
                .build()

        val refusal = runCatching { resolver.openOutputStream(traversal) }.exceptionOrNull()

        // The type matters: a `SecurityException` here would mean the uri never
        // reached the provider and the test was passing on the test setup
        // rather than on the check.
        assertThat(refusal).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `a uri whose name this app did not mint is refused`() {
        val guessed =
            android.net.Uri
                .Builder()
                .scheme("content")
                .authority(MmsPduProvider.authority(context))
                .appendPath("pdu")
                .appendPath("1")
                .build()

        val refusal = runCatching { resolver.openOutputStream(guessed) }.exceptionOrNull()

        assertThat(refusal).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `a name that is the right length and not a token is refused`() {
        // `Uri.getLastPathSegment` returns the segment **decoded**, so a caller
        // in another process can hide a path in one segment: `..%2F..%2Fx`
        // arrives here as `../../x`. And a traversal can be exactly as long as
        // a token, which is why the check is on the characters and not only on
        // the length.
        val traversal = "../".repeat(9) + "abcde"
        check(traversal.length == 32) { "the point of this test is a 32-character traversal" }

        val refusal = runCatching { resolver.openOutputStream(pduUri(traversal)) }.exceptionOrNull()

        assertThat(refusal).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `a name this app did not mint is not deleted either`() {
        // A file that really is there, one level up from the PDU directory: a
        // traversal naming something that does not exist would be refused by
        // the file system rather than by the check under test, and the test
        // would pass with the check gone. A mutation showed exactly that.
        val victim = File(context.cacheDir, "something-else")
        victim.writeText("not a PDU")

        // A provider that opens only what it minted and deletes whatever it is
        // asked to is still a provider that deletes whatever it is asked to.
        assertThat(resolver.delete(pduUri("../something-else"), null, null)).isEqualTo(0)
        assertThat(victim.exists()).isTrue()
    }

    @Test
    fun `appending to a PDU keeps the bytes already written`() {
        val uri = MmsPduProvider.uriFor(context, MmsPduProvider.newToken())
        resolver.openOutputStream(uri)?.use { it.write(byteArrayOf(0x8C.toByte(), 0x84.toByte())) }

        // `"wa"` is append, and the mode belongs to the caller: the platform's
        // own `parseMode` answers it, as AOSP's `FileProvider` does. A table of
        // our own that mapped every write mode to CREATE or TRUNCATE would
        // throw away a PDU another process had half written -- and report
        // success, so nothing downstream would know.
        resolver.openOutputStream(uri, "wa")?.use { it.write(byteArrayOf(0x01, 0x02)) }

        assertThat(resolver.openInputStream(uri)?.use { it.readBytes() })
            .isEqualTo(byteArrayOf(0x8C.toByte(), 0x84.toByte(), 0x01, 0x02))
    }

    @Test
    fun `there is nothing here to query`() {
        val uri = MmsPduProvider.uriFor(context, MmsPduProvider.newToken())

        // A file handle, not a table. A provider that answered a query would be
        // answering one from whatever got hold of a uri.
        assertThat(resolver.query(uri, null, null, null, null)).isNull()
        assertThat(resolver.insert(uri, null)).isNull()
        assertThat(resolver.update(uri, null, null, null)).isEqualTo(0)
    }

    @Test
    fun `the authority is this build's own`() {
        // Two providers cannot claim one authority on the same phone, and the
        // debug build installs alongside a release one (`applicationIdSuffix`).
        assertThat(MmsPduProvider.authority(context)).startsWith(context.packageName)
        assertThat(MmsPduProvider.uriFor(context, MmsPduProvider.newToken()).authority)
            .isEqualTo(MmsPduProvider.authority(context))
    }

    /** A uri on this provider naming [name], which [MmsPduProvider.uriFor] would refuse to build. */
    private fun pduUri(name: String): Uri =
        Uri
            .Builder()
            .scheme("content")
            .authority(MmsPduProvider.authority(context))
            .appendPath("pdu")
            .appendPath(name)
            .build()

    @Test
    fun `a name is 32 hex characters and a fresh one every time`() {
        val tokens = (1..100).map { MmsPduProvider.newToken() }

        assertThat(tokens.toSet()).hasSize(tokens.size)
        tokens.forEach { token ->
            assertThat(token).matches("[0-9a-f]{32}")
        }
    }
}
