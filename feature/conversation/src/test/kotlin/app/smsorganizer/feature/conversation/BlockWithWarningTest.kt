package app.smsorganizer.feature.conversation

import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.domain.BlockSender
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Step 2.29: the count comes first, and nothing is blocked until the user says so. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BlockWithWarningTest {
    private val blocked = FakeBlockedSenderRepository()
    private val scheduled = FakeScheduledMessageRepository()
    private var left = false

    @Test
    fun `with nothing to delete it blocks at once`() =
        runTest(UnconfinedTestDispatcher()) {
            val block = blocking { null }

            block.ask(ADDRESS) { left = true }

            assertThat(blocked.blocked.value).isNotEmpty()
            assertThat(left).isTrue()
        }

    @Test
    fun `a block that would delete messages waits to be confirmed`() =
        runTest(UnconfinedTestDispatcher()) {
            val block = blocking { AutoClean.BlockImpact(now = 340, later = 0, days = 30) }

            block.ask(ADDRESS) { left = true }

            assertThat(
                block.warning.value
                    ?.impact
                    ?.now,
            ).isEqualTo(340)
            assertThat(blocked.blocked.value).isEmpty()
            assertThat(left).isFalse()

            block.confirm { left = true }

            assertThat(blocked.blocked.value).isNotEmpty()
            assertThat(left).isTrue()
        }

    @Test
    fun `cancelling the warning blocks nothing`() =
        runTest(UnconfinedTestDispatcher()) {
            val block = blocking { AutoClean.BlockImpact(now = 1, later = 0, days = 30) }
            block.ask(ADDRESS) { left = true }

            block.cancel()

            assertThat(block.warning.value).isNull()
            assertThat(blocked.blocked.value).isEmpty()
            assertThat(left).isFalse()
        }

    @Test
    fun `a count that fails warns rather than blocking unannounced`() =
        runTest(UnconfinedTestDispatcher()) {
            val block = blocking { error("unreadable") }

            block.ask(ADDRESS) {}

            assertThat(block.warning.value).isNotNull()
            assertThat(blocked.blocked.value).isEmpty()
        }

    // ---- 2.29 meeting 2.19: the refusal comes first ----

    @Test
    fun `a sender with a pending message is refused before any warning is shown, however many would be deleted`() =
        runTest(UnconfinedTestDispatcher()) {
            runBlocking { scheduled.add(ADDRESS, "happy birthday", 1, 2_000L, 1L) }
            val block = blocking { AutoClean.BlockImpact(now = 340, later = 2, days = 30) }

            block.ask(ADDRESS) { left = true }

            assertThat(block.refused.value).isTrue()
            assertThat(block.warning.value).isNull()
            assertThat(blocked.blocked.value).isEmpty()
            assertThat(left).isFalse()
        }

    @Test
    fun `a message scheduled while the warning is up still refuses at confirmation, and the screen stays`() =
        runTest(UnconfinedTestDispatcher()) {
            val block = blocking { AutoClean.BlockImpact(now = 340, later = 2, days = 30) }
            block.ask(ADDRESS) { left = true }
            assertThat(block.warning.value).isNotNull()
            runBlocking { scheduled.add(ADDRESS, "happy birthday", 1, 2_000L, 1L) }

            block.confirm { left = true }

            assertThat(block.refused.value).isTrue()
            assertThat(blocked.blocked.value).isEmpty()
            assertThat(left).isFalse()
        }

    @Test
    fun `without a pending message nothing is refused and the warning still comes`() =
        runTest(UnconfinedTestDispatcher()) {
            val block = blocking { AutoClean.BlockImpact(now = 340, later = 2, days = 30) }

            block.ask(ADDRESS) {}

            assertThat(block.refused.value).isFalse()
            assertThat(block.warning.value).isNotNull()
        }

    @Test
    fun `the refusal dialog can be dismissed`() =
        runTest(UnconfinedTestDispatcher()) {
            runBlocking { scheduled.add(ADDRESS, "happy birthday", 1, 2_000L, 1L) }
            val block = blocking { null }
            block.ask(ADDRESS) {}

            block.dismissRefused()

            assertThat(block.refused.value).isFalse()
        }

    private fun TestScope.blocking(impact: suspend (String) -> AutoClean.BlockImpact?) =
        BlockWithWarning(backgroundScope, BlockSender(blocked, scheduled) { _, _ -> }, impact)

    private companion object {
        const val ADDRESS = "+919876500000"
    }
}
