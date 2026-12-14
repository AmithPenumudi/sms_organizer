package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * The Scheduled screen's list (FR-M21, step 2.6b): what can still be acted on, in the order it will fire, named
 * the way the inbox names the same person, and **a store that cannot be read says so instead of looking empty**.
 */
class ObserveScheduledTest {
    private val repo = FakeScheduledMessageRepository()
    private val failures = mutableListOf<String>()
    private val contacts = FakeContactRepository(mapOf("+919876500000" to Contact(name = "Asha")))
    private val observe = ObserveScheduled(repo, contacts) { stage, _ -> failures += stage }

    private suspend fun add(
        address: String = "+919876500000",
        fireAt: Long,
        state: ScheduledState = ScheduledState.PENDING,
    ): Long {
        val id = repo.add(address, "text for $fireAt", 3, fireAt, createdAt = 1)
        if (state != ScheduledState.PENDING) repo.transition(id, ScheduledState.PENDING, state)
        return id
    }

    @Test
    fun `pending failed and missed are listed, in the order they will fire`() =
        runTest {
            val late = add(fireAt = 3_000)
            val missed = add(fireAt = 1_000, state = ScheduledState.MISSED)
            val failed = add(fireAt = 2_000, state = ScheduledState.FAILED)

            observe().test {
                assertThat(awaitItem().entries.map { it.message.id }).containsExactly(missed, failed, late).inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `cancelled sent and in-flight rows are not listed`() =
        runTest {
            val shown = add(fireAt = 1_000)
            add(fireAt = 2_000, state = ScheduledState.CANCELLED)
            add(fireAt = 3_000, state = ScheduledState.SENT)
            add(fireAt = 4_000, state = ScheduledState.SENDING)

            observe().test {
                assertThat(awaitItem().entries.map { it.message.id }).containsExactly(shown)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a saved number is shown as the name and an unsaved one as itself`() =
        runTest {
            add(address = "+919876500000", fireAt = 1_000)
            add(address = "AX-HDFCBK-T", fireAt = 2_000)

            observe().test {
                assertThat(awaitItem().entries.map { it.displayName }).containsExactly("Asha", "AX-HDFCBK-T").inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `nothing scheduled is an empty list that can be read`() =
        runTest {
            observe().test {
                val listing = awaitItem()
                assertThat(listing.entries).isEmpty()
                assertThat(listing.unreadable).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a store that cannot be read is reported, and is not an empty list`() =
        runTest {
            repo.failure = IllegalStateException("closed")

            observe().test {
                val listing = awaitItem()
                assertThat(listing.unreadable).isTrue()
                assertThat(listing.entries).isEmpty()
                awaitComplete()
            }
            assertThat(failures).containsExactly("observeScheduled")
        }

    @Test
    fun `a change to a row is seen without asking again`() =
        runTest {
            val id = add(fireAt = 1_000)

            observe().test {
                assertThat(awaitItem().entries).hasSize(1)
                repo.transition(id, ScheduledState.PENDING, ScheduledState.CANCELLED)
                assertThat(awaitItem().entries).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }
}
