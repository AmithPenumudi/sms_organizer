package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.testing.FakeContactRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * TC-CONT-02 and the "add or open" half of TC-CONT-01 (docs/07 §3.16, step
 * 1.7c), at the layer that decides them.
 *
 * **Called directly and not only through the two use cases above it.** That is
 * step 1.6a's lesson: a guard applied here and repeated nowhere is invisible
 * from the inbox's own tests, which see a row with no menu item and cannot say
 * *which* of the three reasons produced it. Deleting the sender-kind check makes
 * two tests in this file fail by name.
 *
 * Every address is synthetic (CLAUDE.md).
 */
class ContactTargetingTest {
    // ---- Which of the two actions ----

    @Test
    fun `an unsaved number is a number to add`() =
        runTest {
            val contacts = FakeContactRepository()

            val target = contacts.contactTargetFor(listOf("+919876500000"))

            assertThat(target).isEqualTo(ContactTarget.Unsaved("+919876500000"))
        }

    @Test
    fun `a saved number is a contact to open`() =
        runTest {
            val contacts =
                contactsSaving(
                    "+919876500000",
                    lookupUri = "content://com.android.contacts/contacts/lookup/0r7-4A94/11",
                )

            val target = contacts.contactTargetFor(listOf("+919876500000"))

            assertThat(target)
                .isEqualTo(ContactTarget.Saved("content://com.android.contacts/contacts/lookup/0r7-4A94/11"))
        }

    /**
     * The number is carried through exactly as it arrived. ADR-0010's ten-digit
     * suffix is how this app decides two spellings are one sender; it is not a
     * licence to hand the contacts app a number the thread never showed.
     */
    @Test
    fun `the number to add is the address as it arrived`() =
        runTest {
            val target = FakeContactRepository().contactTargetFor(listOf("09876500000"))

            assertThat(target).isEqualTo(ContactTarget.Unsaved("09876500000"))
        }

    /**
     * A contact with no lookup key is neither: adding would make a second row
     * under the same number, and there is nothing to open. The name and photo
     * the thread is already showing are unaffected.
     */
    @Test
    fun `a saved contact with no lookup uri offers nothing`() =
        runTest {
            val contacts = contactsSaving("+919876500000", lookupUri = null)

            assertThat(contacts.contactTargetFor(listOf("+919876500000"))).isNull()
        }

    // ---- TC-CONT-02: who cannot be a contact ----

    @Test
    fun `a DLT header is not a number to add`() =
        runTest {
            val contacts = FakeContactRepository()

            assertThat(contacts.contactTargetFor(listOf("AX-HDFCBK-T"))).isNull()
            // And it is not even asked about: the contacts provider holds phone
            // numbers, so a header can never match, and asking costs an IPC
            // round trip per sender on every scan.
            assertThat(contacts.lookups).isEmpty()
        }

    /**
     * The trap 1.6d's number matching warned about, in its own test: a header
     * whose *brand* holds digits. `VM-HDFC1-S` has four of them and is not a
     * subscriber, so a rule written here as "does the address contain a digit"
     * -- which is what `PhoneLookupContactRepository` uses as a cheap pre-filter
     * -- would offer to save it. What decides is `SenderParser`, which already
     * tells the four sender shapes apart (docs/05 §4).
     */
    @Test
    fun `a DLT header with digits in it is still not a number`() =
        runTest {
            val contacts = FakeContactRepository()

            assertThat(contacts.contactTargetFor(listOf("VM-HDFC1-S"))).isNull()
            assertThat(contacts.lookups).isEmpty()
        }

    @Test
    fun `a bare brand is not a number`() =
        runTest {
            assertThat(FakeContactRepository().contactTargetFor(listOf("HDFCBK"))).isNull()
        }

    /**
     * A short code is not a person. It is also the one shape where this step and
     * 1.6b agree for different reasons: 1.6b drops it from a contact-name join
     * because it has no ten-digit tail to match, and here it is simply not a
     * subscriber anybody saves.
     */
    @Test
    fun `a short code is not a number to add`() =
        runTest {
            assertThat(FakeContactRepository().contactTargetFor(listOf("56767"))).isNull()
        }

    // ---- How many people the thread is about ----

    @Test
    fun `a group thread offers nothing`() =
        runTest {
            val contacts = FakeContactRepository()

            // Which of the two would be added? The same answer a group row's
            // photo gets in `summarise`.
            assertThat(contacts.contactTargetFor(listOf("+919876500000", "+919876500001"))).isNull()
            assertThat(contacts.lookups).isEmpty()
        }

    @Test
    fun `one person who sent forty messages is still one person`() =
        runTest {
            val contacts = FakeContactRepository()

            // `ObserveConversation` hands over one address per message, so
            // without the `distinct` an open thread would never offer this at
            // all -- and the inbox, which hands over a recipient list, would.
            val target = contacts.contactTargetFor(List(40) { "+919876500000" })

            assertThat(target).isEqualTo(ContactTarget.Unsaved("+919876500000"))
        }

    @Test
    fun `a thread with nobody left to name offers nothing`() =
        runTest {
            // A recipient row the provider has dropped (docs/07 §7.2 row 1.6c-b's
            // neighbour): there is no address, so there is nothing to save.
            assertThat(FakeContactRepository().contactTargetFor(emptyList())).isNull()
        }

    private fun contactsSaving(
        address: String,
        lookupUri: String?,
    ) = FakeContactRepository(
        saved = mapOf(address to Contact(name = "Sakura", lookupUri = lookupUri)),
    )
}
