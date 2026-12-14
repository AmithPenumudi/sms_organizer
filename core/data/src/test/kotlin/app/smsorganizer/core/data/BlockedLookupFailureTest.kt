package app.smsorganizer.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.domain.ProcessIncomingSms
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The fail-open decision (ADR-0015) end to end, on **UNENCRYPTED** Room
 * (docs/07 §3.10): the real [RoomBlockedSenderRepository] over a database that
 * has been closed, under the real receive use case.
 *
 * `ProcessIncomingSmsTest` proves the guard with a fake that throws. That proves
 * the guard exists; it does not prove the *real* repository lets a failure
 * through to it. If the repository swallowed the error and answered `false`
 * itself, that test would stay green and this one would not.
 */
@RunWith(RobolectricTestRunner::class)
class BlockedLookupFailureTest {
    private val hdfc = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK")
    private val failures = mutableListOf<Pair<String, Throwable>>()

    private fun closedRepository(): RoomBlockedSenderRepository {
        val database = buildAppDatabase(ApplicationProvider.getApplicationContext<Context>(), "closed.db", null)
        database.openHelper.writableDatabase
        database.close()
        return RoomBlockedSenderRepository({ database }, Dispatchers.Unconfined, { 0L }) { stage, failure ->
            failures += stage to failure
        }
    }

    @Test
    fun `the repository lets a failed lookup through and does not answer for it`() {
        val thrown = runCatching { runBlocking { closedRepository().isBlocked(hdfc) } }

        assertThat(thrown.isFailure).isTrue()
        // It is not the repository's to report: the caller decides what it costs.
        assertThat(failures).isEmpty()
    }

    @Test
    fun `a message is still stored, announced and seen when the block list cannot be read`() =
        runBlocking<Unit> {
            val messages = FakeMessageRepository()
            val notifier = FakeNotifier()
            val useCase =
                ProcessIncomingSms(
                    messages = messages,
                    contacts = FakeContactRepository(),
                    classify = { Classification(Category.PERSONAL, Reason.DEFAULT, 1f) },
                    labels = FakeLabelRepository(),
                    now = { 0L },
                    notifier = notifier,
                    blockedSenders = closedRepository(),
                    reportFailure = { stage, failure -> failures += stage to failure },
                    organised = FakeConversationMetaRepository(),
                )

            useCase(IncomingSms(address = "AX-HDFCBK-T", body = "hello", sentAt = 1L, receivedAt = 2L))

            assertThat(messages.inserted).hasSize(1)
            assertThat(notifier.shown).hasSize(1)
            assertThat(messages.markedSeen).hasSize(1)
            // The failure reached the guard -- the real repository did not swallow it.
            assertThat(failures.map { it.first }).containsExactly("isBlocked")
        }
}
