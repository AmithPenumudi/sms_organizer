package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageKind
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
 * Searching the provider (steps 1.6a and 1.6b, **TC-SRCH-01..04**).
 *
 * Through a real `ContentResolver` and real cursors, with
 * [FakeTelephonyProvider] standing in for the provider, for the reason the other
 * tests in this package do it: the whole of this feature is two `LIKE`
 * selections, their escape clauses and a cap applied while reading a cursor, and
 * a fake repository would test none of it. The fake evaluates `LIKE` and its
 * `ESCAPE` itself, so a query that would match the whole inbox fails here rather
 * than on a phone.
 *
 * Every body and address is synthetic (CLAUDE.md), and the ones with `%` and `_`
 * in them are the shapes an Indian inbox is full of: "50% off",
 * "IMPS/P2A_123456".
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositorySearchTest {
    private lateinit var provider: FakeTelephonyProvider
    private var nextId = 1L

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `a word anywhere in a message finds it`() =
        runTest {
            provider.messages =
                listOf(
                    smsRow(body = "Your order has been shipped and will arrive on Friday"),
                    smsRow(body = "123456 is your OTP"),
                )

            val results = repository().search("shipped")

            assertThat(results.map { it.body }).containsExactly("Your order has been shipped and will arrive on Friday")
            // The thread, not just the message: what a result is *for* is opening
            // the conversation it is in.
            assertThat(results.single().threadId).isEqualTo(THREAD_ID)
        }

    @Test
    fun `a search finds who a message is from, not only what it says`() =
        runTest {
            provider.messages =
                listOf(
                    smsRow(address = "AX-HDFCBK-T", body = "Rs.2,499.00 debited from a/c XX1234"),
                    smsRow(address = "VM-ICICIT-S", body = "Rs.150.00 credited to a/c XX9999"),
                )

            // Nobody saves a bank's DLT header as a contact, so the header is how
            // the user finds their bank's messages (FR-M11).
            val results = repository().search("HDFCBK")

            assertThat(results.map { it.address }).containsExactly("AX-HDFCBK-T")
        }

    @Test
    fun `the case of what was typed does not matter`() =
        runTest {
            provider.messages = listOf(smsRow(body = "Your Swiggy order is on its way"))

            assertThat(repository().search("swiggy")).hasSize(1)
        }

    @Test
    fun `a per cent sign in the query is a per cent sign`() =
        runTest {
            provider.messages =
                listOf(
                    smsRow(body = "FLAT 50% OFF on your next order"),
                    smsRow(body = "Rs.50.00 debited from a/c XX1234"),
                )

            // Unescaped, `50%` is a `LIKE` pattern meaning "50 followed by
            // anything", which is most of an inbox. The user typing it means the
            // two characters.
            val results = repository().search("50%")

            assertThat(results.map { it.body }).containsExactly("FLAT 50% OFF on your next order")
        }

    @Test
    fun `an underscore in the query is an underscore`() =
        runTest {
            provider.messages =
                listOf(
                    smsRow(body = "IMPS/P2A_123456 credited"),
                    smsRow(body = "IMPS/P2AX123456 credited"),
                )

            // `_` is `LIKE`'s any-one-character, so unescaped this finds both --
            // and a search for `_` alone would find every message in the phone.
            val results = repository().search("P2A_1")

            assertThat(results.map { it.body }).containsExactly("IMPS/P2A_123456 credited")
        }

    @Test
    fun `a backslash in the query is looked for, not used`() =
        runTest {
            provider.messages = listOf(smsRow(body = """Use code SAVE\50 at checkout"""))

            // The escape character itself has to be escaped. Without that, the
            // pattern this builds ends `SAVE\%`, where the `\` escapes the `%`
            // this app appended -- so it searches for a literal per cent sign at
            // the end of the message and finds nothing.
            assertThat(repository().search("""SAVE\""")).hasSize(1)
        }

    @Test
    fun `a message matching both its text and its sender is one result`() =
        runTest {
            provider.messages = listOf(smsRow(address = "AD-SWIGGY-P", body = "Your SWIGGY order is on its way"))

            // One row, two matching columns, one `OR` -- not two queries whose
            // results are concatenated, which is the obvious way to write this
            // and would show the user the same message twice.
            assertThat(repository().search("swiggy")).hasSize(1)
        }

    @Test
    fun `a search that matches nothing comes back empty`() =
        runTest {
            provider.messages = listOf(smsRow(body = "On my way"))

            assertThat(repository().search("insurance")).isEmpty()
        }

    @Test
    fun `the text of a photo message is searchable`() =
        runTest {
            val mms = mmsRow()
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(textPart(mms, "here are the keys to the flat"))
            provider.mmsAddresses = listOf(address(mms, "+919876500001"))

            val result = repository().search("keys").single()

            // Everything a result needs, assembled from the three tables an MMS
            // lives in (docs/04 §2): the part table has the words, the addr
            // table has the sender, and the message row has the thread.
            assertThat(result.kind).isEqualTo(MessageKind.MMS)
            assertThat(result.body).isEqualTo("here are the keys to the flat")
            assertThat(result.address).isEqualTo("+919876500001")
            assertThat(result.threadId).isEqualTo(THREAD_ID)
        }

    @Test
    fun `the layout of a photo message is not its words`() =
        runTest {
            val mms = mmsRow()
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(smilPart(mms), textPart(mms, "here are the keys to the flat"))

            // Every MMS a phone builds carries a SMIL part describing where the
            // picture goes, full of words like `region`, `par` and `img`. Search
            // the part table without filtering on the content type and a search
            // for any of them returns every photo message on the phone.
            assertThat(repository().search("region")).isEmpty()
        }

    @Test
    fun `matches from both tables come back newest first`() =
        runTest {
            val mms = mmsRow(dateSeconds = 1_700_000_200L)
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(textPart(mms, "the keys are with the guard"))
            provider.mmsAddresses = listOf(address(mms, "+919876500001"))
            provider.messages =
                listOf(
                    smsRow(body = "the keys are in the drawer", date = 1_700_000_100_000L),
                    smsRow(body = "the keys are with me", date = 1_700_000_300_000L),
                )

            val results = repository().search("the keys")

            // Newest first, and sortable across the two tables at all only
            // because the MMS half has already turned seconds into milliseconds
            // (TC-READ-05): compared raw, every MMS would sort before every SMS.
            assertThat(results.map { it.body })
                .containsExactly(
                    "the keys are with me",
                    "the keys are with the guard",
                    "the keys are in the drawer",
                ).inOrder()
        }

    @Test
    fun `a search answers with at most two hundred messages`() =
        runTest {
            provider.messages = List(250) { index -> smsRow(body = "Rs.$index.00 debited from a/c XX1234") }

            // docs/04 §7: the cap is about how long a list is worth drawing, and
            // a provider asked for 50,000 rows is a provider the user waits for.
            assertThat(repository().search("debited")).hasSize(200)
        }

    @Test
    fun `the two hundred a search keeps are the newest`() =
        runTest {
            provider.messages = List(250) { smsRow(body = "Rs.1.00 debited from a/c XX1234") }
            val mms = mmsRow()
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(textPart(mms, "debited"))

            repository().search("debited")

            // Which 200 is decided by the order the rows arrive in, and neither
            // half orders anything itself: both ask the provider for it. A read
            // that capped an unordered cursor would keep an arbitrary 200 and
            // leave this morning's messages out of search.
            val sms = provider.queries.single { it.uri == Telephony.Sms.CONTENT_URI }
            assertThat(sms.sortOrder).isEqualTo("${Telephony.Sms.DATE} DESC")
            // The search's own read of the part table -- the first of two, since
            // the matches it finds are then read again for their words. The part
            // table has no date of its own, so the message id stands in for one:
            // the provider hands those out in arrival order.
            val parts = provider.queries.first { it.uri == partUri() }
            assertThat(parts.sortOrder).isEqualTo("${Telephony.Mms.Part.MSG_ID} DESC")
        }

    @Test
    fun `a phone full of matching photos answers with two hundred of them`() =
        runTest {
            val photos = List(250) { mmsRow() }
            provider.mmsMessages = photos
            provider.mmsParts = photos.map { textPart(it, "here are the keys") }

            // The MMS half caps itself while reading the part table, before it
            // reads a single message row: without that, 250 matches become 250
            // part reads and 250 address reads on the way to a list of 200.
            assertThat(repository().search("keys")).hasSize(200)
        }

    @Test
    fun `a phone full of both kinds still answers with two hundred`() =
        runTest {
            provider.messages = List(250) { smsRow(body = "here are the keys") }
            val photos = List(250) { mmsRow() }
            provider.mmsMessages = photos
            provider.mmsParts = photos.map { textPart(it, "here are the keys") }

            // Each half caps at 200, so the merge starts from 400: the cap has
            // to be applied again afterwards or a search answers with twice
            // what docs/04 §7 says it does.
            assertThat(repository().search("keys")).hasSize(200)
        }

    @Test
    fun `the SMS half stops reading at the cap it was given`() {
        provider.messages = List(250) { smsRow(body = "here are the keys") }

        val found = TelephonySmsDataSource(context().contentResolver).search("keys", numbers = emptyList(), limit = 5)

        // The repository caps the merged list too, so a half that read its whole
        // cursor would answer with the same 200 and nothing above it would
        // notice. What the cap buys is the rows never read -- 245 of 250 here,
        // 49,800 of 50,000 on a phone that has been in use for years -- and that
        // is only visible from this side of it (docs/04 §7).
        assertThat(found).hasSize(5)
    }

    @Test
    fun `the MMS half stops reading at the cap it was given`() {
        val photos = List(250) { mmsRow() }
        provider.mmsMessages = photos
        provider.mmsParts = photos.map { textPart(it, "here are the keys") }

        val found = TelephonyMmsDataSource(context()).search("keys", limit = 5)

        // Here each id kept costs more than a row: it becomes a message read and
        // an address read of its own, the second of which the provider only
        // answers one message at a time.
        assertThat(found).hasSize(5)
    }

    @Test
    fun `a saved contact's number finds their messages, in any format it arrived in`() =
        runTest {
            provider.messages =
                listOf(
                    smsRow(address = "+919876500000", body = "on my way"),
                    smsRow(address = "09876500000", body = "running late"),
                    smsRow(address = "9876500000", body = "outside"),
                    smsRow(address = "+919876511111", body = "wrong person"),
                )

            // What the contacts provider hands back, and what the message store
            // holds, agree on nothing but the last ten digits: `+91`, a leading
            // zero and neither are three ways of writing one subscriber, and the
            // same person's messages arrive under all three over the years
            // (ADR-0010).
            val results = repository().search("Sakura", numbers = listOf("+91 98765 00000"))

            assertThat(results.map { it.body })
                .containsExactly("outside", "running late", "on my way")
        }

    @Test
    fun `a number that is not the contact's is not matched on its tail`() =
        runTest {
            provider.messages =
                listOf(
                    smsRow(address = "+919876511111", body = "wrong number"),
                    // Differs from the contact's number in the *first* of its ten
                    // digits and in nothing else. Indian mobiles start 6, 7, 8 or
                    // 9, so this is an ordinary other subscriber -- and it is what
                    // makes the suffix length testable: nine digits would match it
                    // and ten does not.
                    smsRow(address = "+918876500000", body = "a different subscriber"),
                )

            // The suffix is the whole subscriber number and not a fragment of
            // one: ten digits that differ are a different person, however much
            // of the front they share.
            assertThat(repository().search("Sakura", numbers = listOf("+919876500000"))).isEmpty()
        }

    @Test
    fun `a contact's number is matched on its digits, not on how it is punctuated`() =
        runTest {
            provider.messages = listOf(smsRow(address = "+919876500000", body = "on my way"))

            // An address book is full of `(` `)` `-` and spaces, and none of
            // them reach the provider's address column. Matched raw, this
            // pattern -- `%+91-98765 00000` -- finds nothing at all.
            assertThat(repository().search("Sakura", numbers = listOf("+91-98765 00000"))).hasSize(1)
        }

    @Test
    fun `a short code saved as a contact is not matched on a short tail`() =
        runTest {
            // A body with nothing of the query in it, so that the only thing
            // that could match this row is the suffix clause.
            provider.messages = listOf(smsRow(address = "+919876500121", body = "Rs.500.00 debited from a/c XX1234"))

            // `121` as a `LIKE` tail would match one number in a thousand,
            // including this one. The rule only holds for a full ten-digit
            // subscriber number, so a shorter one is left out of the selection
            // entirely -- a short code is still found by typing its digits,
            // which is step 1.6a's address match (ADR-0010).
            assertThat(repository().search("Railways", numbers = listOf("121"))).isEmpty()
        }

    @Test
    fun `one number saved twice is one clause in the selection`() =
        runTest {
            provider.messages = listOf(smsRow(address = "+919876500000", body = "on my way"))

            val results = repository().search("Sakura", numbers = listOf("+919876500000", "098765 00000"))

            // One message, not two: the de-duplication is on the *suffix* and
            // not on the number, because two spellings of one number are what
            // the suffix exists to collapse. Asserting on the selection as well
            // as the answer, because a duplicate clause is a comparison per row
            // of a scan that cannot use an index, and the answer alone would
            // look identical.
            assertThat(results).hasSize(1)
            val sms = provider.queries.single { it.uri == Telephony.Sms.CONTENT_URI }
            assertThat(sms.selection).isEqualTo(
                "${Telephony.Sms.BODY} LIKE ? ESCAPE '\\' OR " +
                    "${Telephony.Sms.ADDRESS} LIKE ? ESCAPE '\\' OR " +
                    "${Telephony.Sms.ADDRESS} LIKE ?",
            )
        }

    @Test
    fun `a contact with two numbers is searched for by both of them`() =
        runTest {
            provider.messages =
                listOf(
                    smsRow(address = "+919876500000", body = "on my way"),
                    smsRow(address = "+918022223333", body = "calling from the office"),
                )

            val results = repository().search("Sakura", numbers = listOf("+91 98765 00000", "080 2222 3333"))

            // A mobile and a landline under one name, which is what the phone
            // table hands back: one row per number. A clause for the first
            // number only would find the mobile and look exactly like a working
            // search -- so this asserts the statement as well as the answer.
            assertThat(results.map { it.body }).containsExactly("on my way", "calling from the office")
            val sms = provider.queries.single { it.uri == Telephony.Sms.CONTENT_URI }
            assertThat(sms.selection).isEqualTo(
                "${Telephony.Sms.BODY} LIKE ? ESCAPE '\\' OR " +
                    "${Telephony.Sms.ADDRESS} LIKE ? ESCAPE '\\' OR " +
                    "${Telephony.Sms.ADDRESS} LIKE ? OR " +
                    "${Telephony.Sms.ADDRESS} LIKE ?",
            )
        }

    @Test
    fun `a message matching both the query and a contact's number is one result`() =
        runTest {
            provider.messages = listOf(smsRow(address = "+919876500000", body = "Sakura left the keys here"))

            // One row, three matching clauses, one `OR`. Two queries whose
            // results were concatenated -- the obvious way to add a second kind
            // of match -- would show the user the same message twice.
            assertThat(repository().search("Sakura", numbers = listOf("+919876500000"))).hasSize(1)
        }

    @Test
    fun `a contact's photo message is not found by their name`() =
        runTest {
            val mms = mmsRow()
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(textPart(mms, "here are the keys to the flat"))
            provider.mmsAddresses = listOf(address(mms, "+919876500000"))

            // Not a decision: an MMS row carries no address column at all, so
            // there is nothing to put a `LIKE` on. The sender lives in
            // `content://mms/{id}/addr`, which the provider answers one message
            // at a time, and step 1.6a hit the same wall searching photos by
            // sender (docs/04 §7). Her photo is still found by the words in it.
            assertThat(repository().search("Sakura", numbers = listOf("+919876500000"))).isEmpty()
            assertThat(repository().search("keys")).hasSize(1)
        }

    @Test
    fun `a contact's messages come back merged with the query's, newest first`() =
        runTest {
            provider.messages =
                listOf(
                    smsRow(address = "+919876500000", body = "on my way", date = 1_700_000_300_000L),
                    smsRow(address = "AX-HDFCBK-T", body = "Sakura Apartments maintenance", date = 1_700_000_100_000L),
                )

            val results = repository().search("Sakura", numbers = listOf("+919876500000"))

            // One list, ordered by time and not by which clause matched. The
            // user typed one thing into one field (docs/06 1.6b).
            assertThat(results.map { it.body })
                .containsExactly("on my way", "Sakura Apartments maintenance")
                .inOrder()
        }

    /**
     * A search with no saved contact behind it, which is what every case from
     * step 1.6a is: the numbers a name resolves to are the contacts provider's
     * answer, and these tests are about the message store.
     */
    private suspend fun TelephonyMessageRepository.search(query: String) = search(query, numbers = emptyList())

    private fun context() = ApplicationProvider.getApplicationContext<Context>()

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            context(),
            StandardTestDispatcher(testScheduler),
        )

    private fun partUri() =
        Telephony.Mms.CONTENT_URI
            .buildUpon()
            .appendPath("part")
            .build()

    private fun smsRow(
        body: String,
        address: String = "+919876500001",
        date: Long = 1_700_000_000_000L,
    ) = mapOf<String, Any?>(
        Telephony.Sms._ID to nextId++,
        Telephony.Sms.THREAD_ID to THREAD_ID,
        Telephony.Sms.ADDRESS to address,
        Telephony.Sms.BODY to body,
        Telephony.Sms.DATE to date,
        Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_INBOX,
        Telephony.Sms.READ to 1,
        Telephony.Sms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun mmsRow(dateSeconds: Long = 1_700_000_000L) =
        mapOf<String, Any?>(
            Telephony.Mms._ID to nextId++,
            Telephony.Mms.THREAD_ID to THREAD_ID,
            Telephony.Mms.DATE to dateSeconds,
            Telephony.Mms.MESSAGE_BOX to Telephony.Mms.MESSAGE_BOX_INBOX,
            Telephony.Mms.READ to 1,
            Telephony.Mms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
        )

    private fun textPart(
        mms: Map<String, Any?>,
        text: String,
    ) = part(mms, contentType = "text/plain") + (Telephony.Mms.Part.TEXT to text)

    private fun smilPart(mms: Map<String, Any?>) =
        part(mms, contentType = "application/smil") +
            (Telephony.Mms.Part.TEXT to """<smil><body><par dur="5000ms"><img region="Image"/></par></body></smil>""")

    private fun part(
        mms: Map<String, Any?>,
        contentType: String,
    ) = mapOf<String, Any?>(
        Telephony.Mms.Part._ID to nextId++,
        Telephony.Mms.Part.MSG_ID to mms[Telephony.Mms._ID],
        Telephony.Mms.Part.CONTENT_TYPE to contentType,
    )

    private fun address(
        mms: Map<String, Any?>,
        address: String,
    ) = mapOf<String, Any?>(
        Telephony.Mms.Addr.MSG_ID to mms[Telephony.Mms._ID],
        Telephony.Mms.Addr.ADDRESS to address,
        Telephony.Mms.Addr.TYPE to ADDR_FROM,
    )

    private companion object {
        /** One thread throughout: which conversation a match is in is read, not searched. */
        const val THREAD_ID = 7L

        /** `addr.type`: 137 is who the message came from (docs/04 §2). */
        const val ADDR_FROM = 137
    }
}
