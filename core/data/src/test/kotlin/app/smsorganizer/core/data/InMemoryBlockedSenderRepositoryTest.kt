package app.smsorganizer.core.data

import app.cash.turbine.test
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The store behind FR-M12 in step 1.6d (docs/07 §3.11).
 *
 * A plain JVM test in an Android module: there is no provider, no cursor and no
 * context here, which is the point of the class -- it is what a blocked set
 * looks like until 2.1 gives it a table. What it cannot show is the thing docs
 * say out loud instead: restart the process and the set is empty again.
 */
class InMemoryBlockedSenderRepositoryTest {
    private val repository = InMemoryBlockedSenderRepository()
    private val hdfc = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK")
    private val number = SenderBlockKey(SenderBlockKind.NUMBER, "9876543210")

    @Test
    fun `a sender nobody blocked is not blocked`() =
        runTest {
            assertThat(repository.isBlocked(hdfc)).isFalse()
            assertThat(repository.observeBlocked().first()).isEmpty()
        }

    @Test
    fun `a blocked sender is blocked, and only that sender`() =
        runTest {
            repository.block(hdfc)

            assertThat(repository.isBlocked(hdfc)).isTrue()
            assertThat(repository.isBlocked(number)).isFalse()
            // The same name and a different kind of thing is a different
            // sender: the key is both halves (`SenderBlockKey`).
            assertThat(repository.isBlocked(SenderBlockKey(SenderBlockKind.NUMBER, "HDFCBK"))).isFalse()
        }

    /**
     * The hole a mutation found (docs/06 §1.6d): replacing the set rather than
     * adding to it passed every other test here, and would have meant blocking
     * a second spammer quietly unblocking the first.
     */
    @Test
    fun `blocking a second sender keeps the first`() =
        runTest {
            repository.block(hdfc)
            repository.block(number)

            assertThat(repository.observeBlocked().first()).containsExactly(hdfc, number)
            assertThat(repository.isBlocked(hdfc)).isTrue()
            assertThat(repository.isBlocked(number)).isTrue()
        }

    @Test
    fun `unblocking one sender leaves the others blocked`() =
        runTest {
            repository.block(hdfc)
            repository.block(number)

            repository.unblock(hdfc)

            assertThat(repository.observeBlocked().first()).containsExactly(number)
        }

    @Test
    fun `blocking the same sender twice leaves one block`() =
        runTest {
            repository.block(hdfc)
            repository.block(hdfc)

            assertThat(repository.observeBlocked().first()).containsExactly(hdfc)
        }

    @Test
    fun `unblocking a sender nobody blocked changes nothing`() =
        runTest {
            repository.block(hdfc)

            repository.unblock(number)

            assertThat(repository.observeBlocked().first()).containsExactly(hdfc)
        }

    /**
     * The inbox and the Blocked folder are both open on this at once, so a block
     * has to reach a collector that is already running -- it is what moves a row
     * from one list to the other with nothing re-opened.
     */
    @Test
    fun `a block reaches a collector that is already watching`() =
        runTest {
            repository.observeBlocked().test {
                assertThat(awaitItem()).isEmpty()

                repository.block(hdfc)

                assertThat(awaitItem()).containsExactly(hdfc)

                repository.unblock(hdfc)

                assertThat(awaitItem()).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }
}
