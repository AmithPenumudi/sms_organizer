package app.smsorganizer.feature.inbox

import app.cash.turbine.test
import app.smsorganizer.core.domain.DeleteWindow
import app.smsorganizer.core.domain.DiscardScheduled
import app.smsorganizer.core.domain.FireScheduledMessage
import app.smsorganizer.core.domain.ObserveScheduled
import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.ScheduledProblems
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.domain.SendScheduledNow
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeScheduledNotifier
import app.smsorganizer.core.testing.FakeSimRepository
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The Scheduled screen's ViewModel (FR-M21, step 2.6b): the list, edit, cancel, and what it says when they lose a
 * race. */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduledViewModelTest {
    private val repo = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()

    /** Whether the recipient may be messaged: set to false for the blocked-contact cases (step 2.19). */
    private var allowed = true
    private val guard = RecipientGuard { allowed }
    private val messages = FakeMessageRepository()
    private val problems =
        ScheduledProblems(FakeScheduledNotifier(), FakeNotifier(), FakeContactRepository()) { _, _ -> }
    private val fire =
        FireScheduledMessage(
            repo,
            SendMessage(messages, FakeSmsGateway(), guard) { NOW },
            alarms,
            problems,
            DeleteWindow(),
            { NOW },
        ) { _, _ -> }

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private fun viewModel() =
        ScheduledViewModel(
            ObserveScheduled(repo, FakeContactRepository()) { _, _ -> },
            ScheduleMessage(repo, alarms, guard, { NOW }) { _, _ -> },
            SendScheduledNow(repo, fire, problems, guard) { NOW },
            DiscardScheduled(repo, alarms, problems) { _, _ -> },
            FakeSimRepository(),
        )

    private suspend fun add(fireAt: Long = NOW + 60_000) =
        repo.add("+919876500000", "hello", 3, fireAt, createdAt = NOW)

    @Test
    fun `the screen starts out loading, which is not empty`() =
        runTest {
            val state = viewModel().uiState.value
            assertThat(state.isLoading).isTrue()
            assertThat(state.isEmpty).isFalse()
        }

    @Test
    fun `no messages scheduled is empty`() =
        runTest {
            viewModel().uiState.test {
                val state = expectMostRecentItem()
                assertThat(state.isEmpty).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an unreadable store is not an empty one`() =
        runTest {
            repo.failure = IllegalStateException("closed")

            viewModel().uiState.test {
                val state = expectMostRecentItem()
                assertThat(state.unreadable).isTrue()
                assertThat(state.isEmpty).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `messages are listed with who they are for`() =
        runTest {
            val id = add()

            viewModel().uiState.test {
                assertThat(expectMostRecentItem().entries.map { it.message.id }).containsExactly(id)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `exact alarms are read when the screen opens and again when it is resumed`() =
        runTest {
            alarms.exact = false
            val model = viewModel()

            model.uiState.test {
                assertThat(expectMostRecentItem().exactAllowed).isFalse()
                alarms.exact = true
                model.refreshExact()
                assertThat(expectMostRecentItem().exactAllowed).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an edit changes the text, the time and the alarm`() =
        runTest {
            val id = add()
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                model.onEdit(id, "changed", NOW + 120_000, 5)
                assertThat(expectMostRecentItem().notice).isNull()
                cancelAndIgnoreRemainingEvents()
            }

            val row = repo.rows.getValue(id)
            assertThat(row.body).isEqualTo("changed")
            assertThat(row.fireAt).isEqualTo(NOW + 120_000)
            assertThat(row.subscriptionId).isEqualTo(5)
            assertThat(alarms.armed).containsExactly(id, NOW + 120_000)
        }

    @Test
    fun `an edit of a message that has already gone says so and changes nothing`() =
        runTest {
            val id = add()
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                repo.transition(id, ScheduledState.PENDING, ScheduledState.SENT)
                expectMostRecentItem()
                model.onEdit(id, "changed", NOW + 120_000, 5)
                assertThat(expectMostRecentItem().notice).isEqualTo(ScheduledNotice.NO_LONGER_PENDING)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(repo.rows.getValue(id).body).isEmpty()
        }

    @Test
    fun `an edit the store could not take says so`() =
        runTest {
            val id = add()
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                repo.failure = IllegalStateException("disk")
                model.onEdit(id, "changed", NOW + 120_000, 5)
                assertThat(expectMostRecentItem().notice).isEqualTo(ScheduledNotice.COULD_NOT_SAVE)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a cancel removes the message from the list and its alarm`() =
        runTest {
            val id = add()
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                model.onCancel(id)
                val state = expectMostRecentItem()
                assertThat(state.entries).isEmpty()
                assertThat(state.notice).isNull()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.CANCELLED)
            assertThat(alarms.cancelled).contains(id)
        }

    @Test
    fun `a cancel of a message that has already gone says so`() =
        runTest {
            val id = add()
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                repo.transition(id, ScheduledState.PENDING, ScheduledState.SENT)
                expectMostRecentItem()
                model.onCancel(id)
                assertThat(expectMostRecentItem().notice).isEqualTo(ScheduledNotice.NO_LONGER_PENDING)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.SENT)
        }

    @Test
    fun `a cancel the store could not take says so`() =
        runTest {
            val id = add()
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                repo.failure = IllegalStateException("disk")
                model.onCancel(id)
                assertThat(expectMostRecentItem().notice).isEqualTo(ScheduledNotice.COULD_NOT_SAVE)
                cancelAndIgnoreRemainingEvents()
            }
        }

    private suspend fun didNotGo(state: ScheduledState): Long {
        val id = add(fireAt = NOW - 3 * 3_600_000L)
        repo.transition(id, ScheduledState.PENDING, state)
        return id
    }

    @Test
    fun `send now sends a missed message however late it is, and it leaves the list`() =
        runTest {
            val id = didNotGo(ScheduledState.MISSED)
            val model = viewModel()

            model.uiState.test {
                assertThat(expectMostRecentItem().entries).hasSize(1)
                model.onSendNow(id, ScheduledState.MISSED)
                val state = expectMostRecentItem()
                assertThat(state.entries).isEmpty()
                assertThat(state.notice).isNull()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(messages.sent.map { it.body }).containsExactly("hello")
        }

    @Test
    fun `retry sends a failed message and send again an interrupted one`() =
        runTest {
            val failed = didNotGo(ScheduledState.FAILED)
            val interrupted = didNotGo(ScheduledState.INTERRUPTED)
            val model = viewModel()

            model.onSendNow(failed, ScheduledState.FAILED)
            model.onSendNow(interrupted, ScheduledState.INTERRUPTED)

            assertThat(messages.sent).hasSize(2)
        }

    @Test
    fun `a send now for a message that has already moved on says so and sends nothing`() =
        runTest {
            val id = didNotGo(ScheduledState.MISSED)
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                model.onSendNow(id, ScheduledState.FAILED)
                assertThat(expectMostRecentItem().notice).isEqualTo(ScheduledNotice.NO_LONGER_PENDING)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(messages.sent).isEmpty()
        }

    /** Step 2.19, ADR-0047: Retry, Send now and Send again are refused for a contact blocked since, and say why. */
    @Test
    fun `a send now to a contact blocked since is refused, says why and leaves the message as it was`() =
        runTest {
            val id = didNotGo(ScheduledState.FAILED)
            allowed = false
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                model.onSendNow(id, ScheduledState.FAILED)
                assertThat(expectMostRecentItem().notice).isEqualTo(ScheduledNotice.RECIPIENT_BLOCKED)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.FAILED)
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `a send now the store could not take says so`() =
        runTest {
            val id = didNotGo(ScheduledState.MISSED)
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                repo.failure = IllegalStateException("disk")
                model.onSendNow(id, ScheduledState.MISSED)
                assertThat(expectMostRecentItem().notice).isEqualTo(ScheduledNotice.COULD_NOT_SAVE)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `discard deletes the row and its text and takes it off the list`() =
        runTest {
            val id = didNotGo(ScheduledState.INTERRUPTED)
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                model.onDiscard(id, ScheduledState.INTERRUPTED)
                assertThat(expectMostRecentItem().entries).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(repo.rows).doesNotContainKey(id)
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `a discard for a message that has already moved on says so and deletes nothing`() =
        runTest {
            val id = didNotGo(ScheduledState.MISSED)
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                model.onDiscard(id, ScheduledState.FAILED)
                assertThat(expectMostRecentItem().notice).isEqualTo(ScheduledNotice.NO_LONGER_PENDING)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(repo.rows).containsKey(id)
        }

    @Test
    fun `a discard the store could not take says so`() =
        runTest {
            val id = didNotGo(ScheduledState.MISSED)
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                repo.failure = IllegalStateException("disk")
                model.onDiscard(id, ScheduledState.MISSED)
                assertThat(expectMostRecentItem().notice).isEqualTo(ScheduledNotice.COULD_NOT_SAVE)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the notice goes when it is dismissed`() =
        runTest {
            val model = viewModel()

            model.uiState.test {
                expectMostRecentItem()
                model.onCancel(999)
                assertThat(expectMostRecentItem().notice).isNotNull()
                model.onNoticeDismissed()
                assertThat(expectMostRecentItem().notice).isNull()
                cancelAndIgnoreRemainingEvents()
            }
        }

    private companion object {
        /** 14 December 2026, 09:00 UTC. */
        const val NOW = 1_797_238_800_000L
    }
}
