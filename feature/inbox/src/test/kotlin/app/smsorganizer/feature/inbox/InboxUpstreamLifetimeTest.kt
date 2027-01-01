package app.smsorganizer.feature.inbox

import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.DeleteConversation
import app.smsorganizer.core.domain.DeleteWindow
import app.smsorganizer.core.domain.MarkAllRead
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.MarkConversationUnread
import app.smsorganizer.core.domain.MoveConversation
import app.smsorganizer.core.domain.MuteConversation
import app.smsorganizer.core.domain.ObserveInbox
import app.smsorganizer.core.domain.PinConversation
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScanProgressSource
import app.smsorganizer.core.testing.forgetNothing
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * How long the inbox keeps the provider query alive, asked of the thing it is
 * for: [FakeMessageRepository.conversations] stands in for the `ContentObserver`
 * and its 150 ms debounced re-query (docs/03 §3.3), and its subscriber count is
 * whether that query is running.
 *
 * This is **not** a test that `WhileSubscribed` works -- that is
 * kotlinx.coroutines' behaviour. What is pinned is ours: a screen being watched
 * keeps the query live, a rotation does not re-run it, and when nothing has
 * been watching for longer than the grace period the observer is released.
 *
 * Only the third discriminates. `SharingStarted.Lazily` never releases, so it
 * passes the first two as readily as `WhileSubscribed` does; the release test is
 * the one that fails on it (mutants M14a and M14b, docs/07 §3.11).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InboxUpstreamLifetimeTest {
    private val messages = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val meta = FakeConversationMetaRepository()
    private val scanProgress = FakeScanProgressSource()

    @Before
    fun setMainDispatcher() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a screen that is watching keeps the provider query live`() =
        runTest {
            val viewModel = viewModel()
            assertThat(upstream()).isEqualTo(0)

            screenWatching(viewModel)

            assertThat(upstream()).isEqualTo(1)
        }

    /**
     * A configuration change: the screen goes away and a new one is attached
     * moments later. **Passes under `Lazily` too**, so it proves nothing about
     * the grace period on its own -- it is here because the grace period exists
     * *for* it, and it fails the other way if the period is made too short.
     */
    @Test
    fun `a rotation does not tear the provider query down`() =
        runTest {
            val viewModel = viewModel()
            val first = screenWatching(viewModel)
            val seen = upstreamCounts()

            first.cancel()
            advanceTimeBy(ROTATION_MS)
            screenWatching(viewModel)
            runCurrent()

            assertWithMessage(ROTATION_CLAIM).that(seen).doesNotContain(0)
            assertWithMessage(ROTATION_CLAIM).that(upstream()).isEqualTo(1)
        }

    /** The discriminating one: `Lazily` never gets to zero. */
    @Test
    fun `the provider query is released once no screen has watched for the grace period`() =
        runTest {
            val viewModel = viewModel()
            screenWatching(viewModel).cancel()

            advanceTimeBy(ABSENT_MS)
            runCurrent()

            assertWithMessage(RELEASE_CLAIM).that(upstream()).isEqualTo(0)
        }

    @Test
    fun `a screen arriving after the release restarts the query and sees what is true now`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = STALE))
            val viewModel = viewModel()
            screenWatching(viewModel).cancel()
            advanceTimeBy(ABSENT_MS)
            runCurrent()
            check(upstream() == 0) { "the precondition is a released query" }

            messages.conversations.value = listOf(conversation(threadId = CURRENT))
            screenWatching(viewModel)
            runCurrent()

            assertThat(upstream()).isEqualTo(1)
            assertThat(
                viewModel.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(CURRENT)
        }

    private fun upstream() = messages.conversations.subscriptionCount.value

    /** Every value the subscriber count takes from here on, so a dip cannot hide between two reads. */
    private fun TestScope.upstreamCounts(): List<Int> {
        val seen = mutableListOf<Int>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            messages.conversations.subscriptionCount.collect { seen += it }
        }
        runCurrent()
        return seen
    }

    private fun TestScope.screenWatching(viewModel: InboxViewModel): Job {
        val screen = backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()
        return screen
    }

    private fun viewModel() =
        InboxViewModel(
            observeInbox =
                ObserveInbox(
                    messages,
                    FakeContactRepository(emptyMap()),
                    FakeBlockedSenderRepository(),
                    labels,
                    meta,
                    UnconfinedTestDispatcher(),
                ),
            deleteConversation =
                DeleteConversation(
                    messages,
                    FakeNotifier(),
                    forgetNothing(messages),
                    meta,
                    {},
                ) { _, _ -> },
            deleteWindow = DeleteWindow(),
            markConversationRead = MarkConversationRead(messages, FakeNotifier()),
            markConversationUnread = MarkConversationUnread(messages),
            markAllRead = MarkAllRead(messages, FakeNotifier()),
            moveConversation = MoveConversation(labels) { 0L },
            pinConversation = PinConversation(meta) { 0L },
            muteConversation = MuteConversation(meta),
            archiveConversation = ArchiveConversation(meta) { 0L },
            scanProgress = scanProgress,
        )

    private fun conversation(threadId: Long) =
        Conversation(
            threadId = threadId,
            timestamp = 1_700_000_000_000L,
            snippet = "snippet",
            messageCount = 1,
            isRead = true,
            recipientIds = listOf(1L),
            addresses = listOf("+919876500000"),
        )

    private companion object {
        const val ROTATION_CLAIM =
            "A rotation must not tear the provider query down: the upstream survives a " +
                "configuration change. If SUBSCRIPTION_GRACE_MS was shortened, it no longer " +
                "outlasts a rotation (docs/03 §3.3)."

        const val RELEASE_CLAIM =
            "The provider query must be released when no screen is watching: the upstream " +
                "is a ContentObserver and a re-query, and holding it forever is the Lazily " +
                "mutant. If SUBSCRIPTION_GRACE_MS was lengthened or sharing was changed to " +
                "never stop, nothing releases it any more (docs/03 §3.3)."

        const val STALE = 1L
        const val CURRENT = 2L

        /** Inside docs/03 §3.3's five seconds: a rotation takes well under one. */
        const val ROTATION_MS = 4_000L

        /**
         * Longer than the grace period **twice over**, because the inbox shares
         * in two layers (`conversations`, then `uiState` over it) and each
         * waits out its own: the observer is released after about ten seconds,
         * not five. Written as a round figure on purpose -- the claim is "a
         * screen that has been gone for a good while has released the
         * observer", not the arithmetic of how many layers there are.
         */
        const val ABSENT_MS = 11_000L
    }
}
