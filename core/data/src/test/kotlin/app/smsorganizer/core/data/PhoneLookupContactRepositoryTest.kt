package app.smsorganizer.core.data

import android.content.Context
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

/**
 * TC-READ-03 (docs/07 §3.6) at the repository level: the name a saved number
 * resolves to, and the cache `02-architecture.md` §3.2 specifies around it.
 *
 * Every lookup is one IPC round trip to another app's provider, and a first scan
 * of a 50,000-message inbox (docs/04 §6) looks up the same few hundred senders
 * over and over, so the caching is not a micro-optimisation and gets tests of
 * its own.
 */
@RunWith(RobolectricTestRunner::class)
class PhoneLookupContactRepositoryTest {
    private lateinit var provider: FakeContactsProvider

    @Before
    fun seedTheProvider() {
        provider = FakeContactsProvider()
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)
    }

    @Test
    fun `a saved number resolves to its name and photo`() =
        runTest {
            provider.contacts = mapOf("+919876500000" to ("Sakura" to "content://contacts/photo/7"))

            val contact = repository().lookup("+919876500000")

            assertThat(contact?.name).isEqualTo("Sakura")
            assertThat(contact?.photoUri).isEqualTo("content://contacts/photo/7")
        }

    @Test
    fun `a contact without a photo resolves to a name and no photo`() =
        runTest {
            provider.contacts = mapOf("+919876500000" to ("Sakura" to null))

            assertThat(repository().lookup("+919876500000")?.photoUri).isNull()
        }

    @Test
    fun `an unsaved number resolves to nothing`() =
        runTest {
            assertThat(repository().lookup("+919876500000")).isNull()
        }

    /**
     * The whole reason to use `PhoneLookup` rather than a query over the phone
     * table: it is the platform's own matcher, so `+91 98765 00000`, `098765
     * 00000` and `9876500000` all find the same contact. Asserting on the URI is
     * the only way to pin that down here -- emulating the matching in the fake
     * would test the fake.
     */
    @Test
    fun `the number is looked up through PhoneLookup, which matches number formats`() =
        runTest {
            repository().lookup("+919876500000")

            val expected =
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI
                    .buildUpon()
                    .appendPath("+919876500000")
                    .build()
            assertThat(provider.queriedUris.single()).isEqualTo(expected)
        }

    @Test
    fun `a repeated lookup is served from the cache`() =
        runTest {
            provider.contacts = mapOf("+919876500000" to ("Sakura" to null))
            val repository = repository()

            repeat(times = 4) { repository.lookup("+919876500000") }

            assertThat(provider.queriedUris).hasSize(1)
        }

    /** The common case in an Indian inbox is a sender that is *not* a contact. */
    @Test
    fun `an unsaved number is cached too`() =
        runTest {
            val repository = repository()

            repeat(times = 4) { repository.lookup("+919876500000") }

            assertThat(provider.queriedUris).hasSize(1)
        }

    @Test
    fun `saving a contact invalidates the cache`() =
        runTest {
            val repository = repository()
            assertThat(repository.lookup("+919876500000")).isNull()

            provider.contacts = mapOf("+919876500000" to ("Sakura" to null))
            contentResolver().notifyChange(ContactsContract.Contacts.CONTENT_URI, null)

            assertThat(repository.lookup("+919876500000")?.name).isEqualTo("Sakura")
        }

    /**
     * Every promotional and transactional sender in India has a DLT header like
     * `AX-HDFCBK-T`, which the contacts provider can never hold. Asking it
     * anyway would cost one IPC round trip per such sender on every scan.
     */
    @Test
    fun `a sender with no digits is never looked up`() =
        runTest {
            assertThat(repository().lookup("AX-HDFCBK-T")).isNull()
            assertThat(provider.queriedUris).isEmpty()
        }

    /**
     * `READ_CONTACTS` is requested after the role is granted (docs/02 §5), and
     * can be revoked at any time, so a lookup has to survive losing it. The
     * refusal is not cached: the answer changes the moment the user grants it.
     */
    @Test
    fun `a revoked READ_CONTACTS resolves to nothing and is not cached`() =
        runTest {
            provider.denyAccess = true
            val repository = repository()

            assertThat(repository.lookup("+919876500000")).isNull()
            repository.lookup("+919876500000")

            assertThat(provider.queriedUris).hasSize(2)
        }

    private fun TestScope.repository() =
        PhoneLookupContactRepository(contentResolver(), StandardTestDispatcher(testScheduler))

    private fun contentResolver() = ApplicationProvider.getApplicationContext<Context>().contentResolver
}
