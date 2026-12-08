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
 * resolves to, and the cache `02-architecture.md` §3.2 specifies around it --
 * and, from step 1.6b, **TC-SRCH-04**'s other direction: the numbers a name
 * resolves to.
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

    @Test
    fun `a name resolves to the numbers saved under it`() =
        runTest {
            provider.numbersByName = mapOf("Sakura" to listOf("+919876500000", "080 2222 3333"))

            // Every number, not the first: a contact with a mobile and a
            // landline has sent messages from one of them and the search does
            // not know which.
            assertThat(repository().numbersNamed("Sakura"))
                .containsExactly("+919876500000", "080 2222 3333")
                .inOrder()
        }

    @Test
    fun `a name nobody is saved under resolves to nothing`() =
        runTest {
            // The ordinary case: most of what is typed into a search field is
            // not a person's name.
            assertThat(repository().numbersNamed("debited")).isEmpty()
        }

    /**
     * `Phone.CONTENT_FILTER_URI` is the only filter URI the platform documents
     * that returns numbers: `Contacts.CONTENT_FILTER_URI` also matches names but
     * its rows are aggregate contacts with no number column, and `PhoneLookup`
     * only goes the other way.
     *
     * Asserting on the URI is the only honest way to pin this down here. What
     * counts as a name match -- prefix, substring, token -- is undocumented, so
     * emulating it in the fake would be asserting on a platform behaviour this
     * repo invented. What this app *asks for* is its own decision and belongs in
     * a test; what the provider does with it is §7.2's row for a phone.
     */
    @Test
    fun `a name is filtered through the phone table, with the number half turned off`() =
        runTest {
            repository().numbersNamed("Sakura")

            val expected =
                ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI
                    .buildUpon()
                    .appendPath("Sakura")
                    // Names, not numbers. Step 1.6a already matches the message
                    // store's own `address` column against what was typed, so
                    // leaving the provider's number matching on would answer a
                    // typed number a second time and find nothing new.
                    .appendQueryParameter("search_display_name", "1")
                    .appendQueryParameter("search_phone_number", "0")
                    .build()
            assertThat(provider.queriedUris.single()).isEqualTo(expected)
        }

    @Test
    fun `a name with a slash in it is a name and not more URI`() =
        runTest {
            provider.numbersByName = mapOf("Ravi/Priya" to listOf("+919876500000"))

            // The filter goes in as a path segment, which the documentation asks
            // for and `appendPath` encodes. Concatenated raw it would become two
            // segments and address a different query altogether.
            assertThat(repository().numbersNamed("Ravi/Priya")).containsExactly("+919876500000")
        }

    @Test
    fun `a name is asked for at most twenty numbers`() =
        runTest {
            provider.numbersByName = mapOf("a" to List(25) { index -> "+9198765${index.toString().padStart(5, '0')}" })

            // Every number kept becomes another trailing `LIKE` against every
            // row of a message-store scan that no index can serve (ADR-0009),
            // and nothing downstream caps this list -- the message cap applies
            // to the answer, not to the question. A one-letter query is also
            // past the point of being a name.
            assertThat(repository().numbersNamed("a")).hasSize(20)
        }

    /**
     * The same degradation as a number lookup's, and the reason it is a test of
     * its own:
     * a search is the one place where losing `READ_CONTACTS` could reasonably
     * have been made an error, and it is not one. The body and address halves
     * still answer (docs/06 1.6b).
     */
    @Test
    fun `a revoked READ_CONTACTS resolves a name to nothing and is not cached`() =
        runTest {
            provider.numbersByName = mapOf("Sakura" to listOf("+919876500000"))
            provider.denyAccess = true
            val repository = repository()

            assertThat(repository.numbersNamed("Sakura")).isEmpty()

            // Granted again mid-session, which is what the permission dialog
            // does, and the next search has to see it: nothing about a name
            // search is cached, so there is nothing to invalidate.
            provider.denyAccess = false
            assertThat(repository.numbersNamed("Sakura")).containsExactly("+919876500000")
        }

    @Test
    fun `the same name searched twice is asked twice`() =
        runTest {
            provider.numbersByName = mapOf("Sakura" to listOf("+919876500000"))
            val repository = repository()

            repeat(times = 4) { repository.numbersNamed("Sakura") }

            // Deliberately uncached, unlike the number lookups above. A search
            // is a question asked once (docs/06 1.6a), and the keys would be
            // every prefix of every name ever typed -- one cache entry per
            // keystroke to save one round trip per 250 ms of typing.
            assertThat(provider.queriedUris).hasSize(4)
        }

    private fun TestScope.repository() =
        PhoneLookupContactRepository(contentResolver(), StandardTestDispatcher(testScheduler))

    private fun contentResolver() = ApplicationProvider.getApplicationContext<Context>().contentResolver
}
