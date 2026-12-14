package app.smsorganizer.feature.inbox

import app.cash.turbine.test
import app.smsorganizer.core.domain.ObserveScheduled
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeSimRepository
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

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private fun viewModel() =
        ScheduledViewModel(
            ObserveScheduled(repo, FakeContactRepository()) { _, _ -> },
            ScheduleMessage(repo, alarms, { NOW }) { _, _ -> },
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
