package app.smsorganizer.core.domain

import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * [MarkAllRead] -- the *Mark everything read* of FR-M18 (TC-SEL-03, step 1.7d).
 *
 * **This satisfies half of TC-SEL-03 and the other half cannot exist yet.** The
 * test reads "including muted and archived threads"; muting is FR-M19 and
 * archiving is FR-M15, both of which arrive in phase 2.5, so in phase 1 there
 * is no muted thread and no archived thread for the claim to be about
 * (docs/06 §1.7, docs/07 §7.2 row 1.7d-a). What is asserted here is the half that
 * exists: every thread goes read, in one call rather than a loop.
 *
 * The notifications come down with it, for [MarkConversationRead]'s reason --
 * doing only the provider half leaves the user looking at notifications for
 * messages the app now treats as read.
 */
class MarkAllReadTest {
    private val messages = FakeMessageRepository()

    private val notifier = FakeNotifier()

    private val markAllRead = MarkAllRead(messages, notifier)

    @Test
    fun `it marks every thread read in one call`() =
        runTest {
            markAllRead()

            // One, not one per thread: the provider can answer "every unread
            // row" without being told which threads exist, and a loop here
            // would be a loop over a list this use case has no reason to read.
            assertThat(messages.markAllReadCalls).isEqualTo(1)
        }

    @Test
    fun `it takes the message notifications down`() =
        runTest {
            markAllRead()

            assertThat(notifier.cancelledAllIncoming).isEqualTo(1)
        }

    @Test
    fun `a provider write that fails still takes the notifications down, and still throws`() =
        runTest {
            messages.markAllReadFailure = IllegalStateException("provider said no")

            assertThrows<IllegalStateException> { markAllRead() }

            assertThat(notifier.cancelledAllIncoming).isEqualTo(1)
        }
}
