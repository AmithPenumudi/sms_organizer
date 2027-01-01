package app.smsorganizer.feature.conversation

import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.BlockSender
import app.smsorganizer.core.domain.DeleteMessages
import app.smsorganizer.core.domain.DownloadWaitingMms
import app.smsorganizer.core.domain.ExplainCategory
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.MarkRead
import app.smsorganizer.core.domain.MarkUnread
import app.smsorganizer.core.domain.MmsFetcher
import app.smsorganizer.core.domain.MuteConversation
import app.smsorganizer.core.domain.ObserveConversation
import app.smsorganizer.core.domain.PinConversation
import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.RetrySend
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeSimRepository
import app.smsorganizer.core.testing.FakeSmsGateway
import app.smsorganizer.core.testing.forgetNothing
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher

/**
 * The one place this module's tests call `ConversationViewModel`'s constructor (step 2.50): a new parameter breaks
 * here and nowhere else.
 *
 * **Anything a test can hold and assert on is required.** A fake the builder made up silently would let "nothing was
 * sent" pass against an object the test never looked at. The defaults are only what no test can observe without
 * passing it:
 *
 * - [saved]: an empty address book. Contacts are given at construction, so a test cannot set one up and forget it.
 * - [recipients]: everyone may be sent to. A test about refusing must pass its own, and fails loudly if it does not.
 * - [now]: null keeps each use case's fixed clock as the tests had it (send, retry and download 0; pin and schedule
 *   5; archive 6); a value sets all of them to it.
 * - [scheduleNow]: the scheduler's clock alone, for the one class that gave it 0.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LongParameterList") // One per collaborator a test can observe; bundling them would hide which it set.
internal fun conversationViewModel(
    threadId: Long,
    messages: FakeMessageRepository,
    meta: FakeConversationMetaRepository,
    labels: FakeLabelRepository,
    gateway: FakeSmsGateway,
    notifier: FakeNotifier,
    blocked: FakeBlockedSenderRepository,
    scheduled: FakeScheduledMessageRepository,
    sims: FakeSimRepository,
    alarms: FakeAlarmScheduler,
    fetcher: MmsFetcher,
    saved: Map<String, Contact> = emptyMap(),
    recipients: RecipientGuard = RecipientGuard { true },
    now: Long? = null,
    scheduleNow: Long? = now,
): ConversationViewModel {
    val sendClock = { now ?: 0L }
    val pinClock = { now ?: 5L }
    return ConversationViewModel(
        observeConversation =
            ObserveConversation(
                messages,
                FakeContactRepository(saved),
                labels,
                meta,
                UnconfinedTestDispatcher(),
            ),
        sendMessage = SendMessage(messages, gateway, recipients, sendClock),
        retrySend = RetrySend(messages, gateway, notifier, recipients, sendClock),
        downloadWaitingMms = DownloadWaitingMms(messages, fetcher, sendClock),
        blockSender = BlockSender(blocked, scheduled) { _, _ -> },
        blockImpact = { null },
        deleteMessages = DeleteMessages(messages, forgetNothing(messages)),
        markRead = MarkRead(messages),
        markUnread = MarkUnread(messages),
        markConversationRead = MarkConversationRead(messages, notifier),
        simRepository = sims,
        explainCategory = ExplainCategory(labels),
        pinConversation = PinConversation(meta, pinClock),
        scheduleMessage = ScheduleMessage(scheduled, alarms, recipients, { scheduleNow ?: 5L }) { _, _ -> },
        muteConversation = MuteConversation(meta),
        archiveConversation = ArchiveConversation(meta) { now ?: 6L },
        threadId = threadId,
    )
}
