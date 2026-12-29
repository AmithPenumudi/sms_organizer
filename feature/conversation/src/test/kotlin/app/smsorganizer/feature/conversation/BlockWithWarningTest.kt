package app.smsorganizer.feature.conversation

import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.domain.BlockSender
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

    private fun TestScope.blocking(impact: suspend (String) -> AutoClean.BlockImpact?) =
        BlockWithWarning(backgroundScope, BlockSender(blocked), impact)

    private companion object {
        const val ADDRESS = "+919876500000"
    }
}
