package app.smsorganizer

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.media.AudioManager
import android.util.Log
import androidx.core.content.ContextCompat
import app.smsorganizer.clean.AutoCleanWorker
import app.smsorganizer.clean.keepAutoCleanScheduled
import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.data.PhoneLookupContactRepository
import app.smsorganizer.core.data.RoomBlockedSenderRepository
import app.smsorganizer.core.data.RoomConversationMetaRepository
import app.smsorganizer.core.data.RoomLabelMaintenance
import app.smsorganizer.core.data.RoomLabelRebuild
import app.smsorganizer.core.data.RoomLabelRepository
import app.smsorganizer.core.data.RoomScanStateRepository
import app.smsorganizer.core.data.RoomScheduledMessageRepository
import app.smsorganizer.core.data.SmsBackupXmlReader
import app.smsorganizer.core.data.SmsBackupXmlWriterFactory
import app.smsorganizer.core.data.TelephonyMessageRepository
import app.smsorganizer.core.data.TinkBackupCipher
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.openEncryptedDatabase
import app.smsorganizer.core.datastore.preferencesSettingsRepository
import app.smsorganizer.core.domain.AlarmScheduler
import app.smsorganizer.core.domain.AppLock
import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.domain.BackupCipher
import app.smsorganizer.core.domain.BlockSender
import app.smsorganizer.core.domain.BlockedRecipientGuard
import app.smsorganizer.core.domain.BlockedSenderRepository
import app.smsorganizer.core.domain.CallStateRepository
import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.domain.ConversationMetaRepository
import app.smsorganizer.core.domain.DeleteConversation
import app.smsorganizer.core.domain.DeleteMessages
import app.smsorganizer.core.domain.DeleteWindow
import app.smsorganizer.core.domain.DiscardScheduled
import app.smsorganizer.core.domain.DownloadWaitingMms
import app.smsorganizer.core.domain.ExplainCategory
import app.smsorganizer.core.domain.ExportMessages
import app.smsorganizer.core.domain.FireScheduledMessage
import app.smsorganizer.core.domain.ForgetLabels
import app.smsorganizer.core.domain.ForgetScheduled
import app.smsorganizer.core.domain.ImportMessages
import app.smsorganizer.core.domain.LabelMaintenance
import app.smsorganizer.core.domain.LabelRepository
import app.smsorganizer.core.domain.LockCapability
import app.smsorganizer.core.domain.MarkAllRead
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.MarkRead
import app.smsorganizer.core.domain.MessageLabeller
import app.smsorganizer.core.domain.MessageRepository
import app.smsorganizer.core.domain.MoveConversation
import app.smsorganizer.core.domain.MuteConversation
import app.smsorganizer.core.domain.NotificationCapability
import app.smsorganizer.core.domain.Notifier
import app.smsorganizer.core.domain.ObserveArchived
import app.smsorganizer.core.domain.ObserveBlocked
import app.smsorganizer.core.domain.ObserveConversation
import app.smsorganizer.core.domain.ObserveInbox
import app.smsorganizer.core.domain.ObserveScheduled
import app.smsorganizer.core.domain.OtpMasking
import app.smsorganizer.core.domain.PinConversation
import app.smsorganizer.core.domain.ProcessIncomingMms
import app.smsorganizer.core.domain.ProcessIncomingSms
import app.smsorganizer.core.domain.RearmScheduledMessages
import app.smsorganizer.core.domain.RebuildAfterRestore
import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.ReconcileLabels
import app.smsorganizer.core.domain.RecordMmsDownloadFailure
import app.smsorganizer.core.domain.RecordSendStatus
import app.smsorganizer.core.domain.RefreshConversationCategories
import app.smsorganizer.core.domain.ReplyToConversation
import app.smsorganizer.core.domain.RetrySend
import app.smsorganizer.core.domain.ScanInbox
import app.smsorganizer.core.domain.ScanProgressSource
import app.smsorganizer.core.domain.ScanStateRepository
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.ScheduledMessageRepository
import app.smsorganizer.core.domain.ScheduledNotifier
import app.smsorganizer.core.domain.ScheduledProblems
import app.smsorganizer.core.domain.Search
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.domain.SendScheduledNow
import app.smsorganizer.core.domain.SettingsRepository
import app.smsorganizer.core.domain.SimRepository
import app.smsorganizer.core.domain.SmsGateway
import app.smsorganizer.core.domain.StoreMmsNotification
import app.smsorganizer.core.domain.UnblockSenders
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.PerfStage
import app.smsorganizer.core.model.StageTrace
import app.smsorganizer.core.model.stage
import app.smsorganizer.core.notifications.SystemNotifier
import app.smsorganizer.core.notifications.SystemScheduledNotifier
import app.smsorganizer.core.telephony.AlarmManagerScheduler
import app.smsorganizer.core.telephony.AudioModeCallStateRepository
import app.smsorganizer.core.telephony.PlatformDefaultSmsAppRepository
import app.smsorganizer.core.telephony.PlatformMmsFetcher
import app.smsorganizer.core.telephony.PlatformSimRepository
import app.smsorganizer.core.telephony.SmsSender
import app.smsorganizer.core.telephony.SmsStatusReceiver
import app.smsorganizer.perf.LogcatStageTrace
import app.smsorganizer.reconcile.ReconcileWorker
import app.smsorganizer.reconcile.scheduleReconcileIfScanned
import app.smsorganizer.scan.CatchUpGate
import app.smsorganizer.scan.InboxCatchUpWorker
import app.smsorganizer.scan.InboxScanWorker
import app.smsorganizer.scan.NoScanProgress
import app.smsorganizer.scan.WorkManagerScanProgress
import app.smsorganizer.scan.scheduleInboxScanIfNeeded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Manual dependency injection: one container, created once in
 * [SmsOrganizerApp.onCreate] (ADR-0003, docs/03 §3.2). ViewModels get what they
 * need through a `viewModelFactory`; receivers and workers reach it through
 * `(context.applicationContext as SmsOrganizerApp).container`.
 *
 * It grows one step at a time: the rest of the graph docs/03 §3.2 sketches --
 * database, classifier, the sending and receiving use cases -- arrives with the
 * steps that first need it, so this file never claims a wiring that does not
 * exist.
 */
class AppContainer(
    private val application: Application,
) {
    /**
     * Where the cold open's stage timings go (step 2.8k, TC-PERF-06): logcat under `SmsOrg/Perf` in the debug build,
     * nowhere in any other. `BuildConfig.DEBUG` is a constant, so R8 removes the branch and the logger with it, and
     * `verifyNoDebugTools*` fails a shipped APK that still carries the tag.
     */
    val stageTrace: StageTrace = if (BuildConfig.DEBUG) LogcatStageTrace.forThisProcess() else StageTrace.Off

    /**
     * Typed as the implementation, not as `DefaultSmsAppRepository`, because the
     * composition root is the one place that may know a concrete type and
     * [MainActivity] needs [PlatformDefaultSmsAppRepository.createRequestRoleIntent],
     * which cannot be on the domain interface: `Intent` is Android and that
     * interface lives in a pure-Kotlin module (docs/03 §1). Everything else is
     * handed the interface.
     */
    val defaultSmsApp: PlatformDefaultSmsAppRepository by lazy {
        PlatformDefaultSmsAppRepository(application)
    }

    /**
     * Null in every build that ships. The `benchmark` build type supplies
     * in-memory repositories here so it can measure a list of 10,000 without
     * writing anything into the phone's real SMS store (ADR-0006).
     */
    private val overrides: RepositoryOverrides? by lazy { repositoryOverrides() }

    /** True only in the benchmark build; see [RepositoryOverrides]. */
    val showsInboxWithoutRole: Boolean get() = overrides?.showsInboxWithoutRole == true

    private val messageRepository: MessageRepository by lazy {
        overrides?.messages ?: TelephonyMessageRepository(application, Dispatchers.IO, stageTrace)
    }

    fun canReadContacts(): Boolean =
        ContextCompat.checkSelfPermission(application, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    private val contactRepository: ContactRepository by lazy {
        overrides?.contacts
            ?: PhoneLookupContactRepository(
                application.contentResolver,
                Dispatchers.IO,
                permitted = ::canReadContacts,
            )
    }

    /**
     * The encrypted database (docs/04 §4), opened on first use and not at
     * start-up: opening it is a Keystore call, a file read and a native library
     * load, and a failure in any of them must cost the label and nothing else.
     * `Lazy` does not remember a failure, so a failed open is tried again on the
     * next message.
     */
    private val database: AppDatabase by lazy {
        val startedAt = System.nanoTime()
        openEncryptedDatabase(application).also {
            stageTrace.stage(PerfStage.DbOpen, (System.nanoTime() - startedAt) / NANOS_PER_MS)
        }
    }

    /**
     * What the receive path saves each verdict to and reads a sender's override
     * from (step 2.1). The database is reached through a function, so that this
     * property -- and with it `processIncomingSms` -- can be built even when the
     * database cannot be opened; see [RoomLabelRepository].
     */
    private val labelRepository: LabelRepository by lazy {
        overrides?.labels ?: RoomLabelRepository({ database }, Dispatchers.IO, reportFailure)
    }

    /**
     * What the user pinned and archived (FR-M15, FR-M16, step 2.5a): in the same database, reached
     * through a function for the reason [labelRepository] gives.
     */
    private val conversationMeta: ConversationMetaRepository by lazy {
        overrides?.conversationMeta ?: RoomConversationMetaRepository({ database }, Dispatchers.IO, reportFailure)
    }

    /**
     * Who the user has blocked (FR-M12, steps 1.6d and 2.1). Stored in the
     * encrypted database since 2.1, so a block survives a restart; the in-memory
     * set it replaced is what the benchmark build uses.
     *
     * One instance for the whole app: the receive path, the inbox and the
     * Blocked folder all have to be looking at the same set. Reached through a
     * function, like [labelRepository], so that a database that cannot be opened
     * costs the one call and not the receive pipeline.
     */
    private val blockedSenderRepository: BlockedSenderRepository by lazy {
        overrides?.blockedSenders
            ?: RoomBlockedSenderRepository(
                database = { database },
                io = Dispatchers.IO,
                now = System::currentTimeMillis,
                reportFailure = { stage, failure -> Log.w("SmsOrg/Db", "$stage failed", failure) },
            )
    }

    private val scanStateRepository: ScanStateRepository by lazy {
        RoomScanStateRepository({ database }, Dispatchers.IO)
    }

    /** Where a swallowed failure goes: stage and exception only, never a body or an address. */
    val reportFailure: (String, Throwable) -> Unit = { stage, failure -> Log.w("SmsOrg/Rx", "$stage failed", failure) }

    /**
     * Labels the inbox the app inherited (FR-S6, step 2.2). Run by
     * [InboxScanWorker]; never built in the benchmark build, which has no
     * provider to read (see [scheduleInboxScan]).
     */
    val scanInbox: ScanInbox by lazy {
        ScanInbox(
            messages = messageRepository,
            contacts = contactRepository,
            classify = classifier::classify,
            labels = labelRepository,
            scanState = scanStateRepository,
            now = System::currentTimeMillis,
            reportFailure = reportFailure,
        )
    }

    /**
     * What deletes and reconcile do to the label store (ADR-0019). Through a
     * function for the database, like [labelRepository], so that a database that
     * cannot be opened fails the one call and not the construction.
     */
    private val labelMaintenance: LabelMaintenance by lazy {
        overrides?.labelMaintenance ?: RoomLabelMaintenance({ database }, Dispatchers.IO)
    }

    private val refreshConversationCategories: RefreshConversationCategories by lazy {
        RefreshConversationCategories(messageRepository, labelRepository, labelMaintenance, reportFailure)
    }

    private val forgetLabels: ForgetLabels by lazy {
        ForgetLabels(labelMaintenance, refreshConversationCategories, reportFailure)
    }

    /**
     * Whether the phone is in a call (FR-S10, step 2.3b). The audio mode: no
     * permission, app-based calls included. Re-read on resume and on user
     * interaction by `MainActivity` (NFR-5: no polling).
     */
    val callState: CallStateRepository by lazy {
        AudioModeCallStateRepository(application.getSystemService(AudioManager::class.java))
    }

    /**
     * Auto-clean (FR-S8, ADR-0021). Deletes through [deleteMessages], so a message's labels
     * go with it (ADR-0019), and asks the contacts provider so that a saved contact is never cleaned.
     */
    val autoClean: AutoClean by lazy {
        AutoClean(
            messageRepository,
            labelRepository,
            contactRepository,
            conversationMeta,
            deleteMessages,
            defaultSmsApp,
            blockedSenderRepository,
            System::currentTimeMillis,
        )
    }

    /** Whether one-time codes are masked right now (FR-S11): a call, and the setting. */
    val otpMasking: OtpMasking by lazy { OtpMasking(callState, settingsRepository) }

    /** Reconcile (TC-DB-03, ADR-0019): run by `ReconcileWorker`. */
    val reconcileLabels: ReconcileLabels by lazy {
        ReconcileLabels(messageRepository, labelMaintenance, refreshConversationCategories)
    }

    /**
     * The restore check (step 2.8f, ADR-0034): run by `ReconcileWorker` before reconcile. Built here and never in the
     * benchmark build, which has no database to compare and whose scheduling returns early.
     */
    val rebuildAfterRestore: RebuildAfterRestore by lazy {
        RebuildAfterRestore(
            messageRepository,
            labelMaintenance,
            scanStateRepository,
            RoomLabelRebuild({ database }, Dispatchers.IO),
        )
    }

    /** "Why this category?" (step 2.2d). */
    val explainCategory: ExplainCategory by lazy { ExplainCategory(labelRepository) }

    /** "Move to..." and its undo (FR-S5, step 2.2c). */
    val moveConversation: MoveConversation by lazy { MoveConversation(labelRepository, System::currentTimeMillis) }

    /** What the inbox's progress bar reads (TC-SCAN-02). No scan in the benchmark build. */
    val scanProgress: ScanProgressSource by lazy {
        if (overrides != null) NoScanProgress else WorkManagerScanProgress(application)
    }

    /**
     * Queues the scan when no scan with today's rules has completed. Called on
     * every launch and resume (ADR-0016), off the main thread because it reads
     * the database. Nothing in the `benchmark` build: its messages are fabricated
     * and must not be labelled into a real database.
     */
    fun scheduleAutoClean() {
        if (overrides != null) return
        applicationScope.launch(Dispatchers.IO) {
            keepAutoCleanScheduled(
                settings = settingsRepository.autoClean,
                enqueue = { AutoCleanWorker.enqueue(application) },
                cancel = { AutoCleanWorker.cancel(application) },
                reportFailure = reportFailure,
            )
        }
    }

    suspend fun scheduleReconcile() {
        if (overrides != null) return
        scheduleReconcileIfScanned(
            isScanNeeded = scanInbox::isNeeded,
            enqueueNow = { ReconcileWorker.enqueueNow(application) },
            enqueueNightly = { ReconcileWorker.enqueueNightly(application) },
            reportFailure = reportFailure,
        )
    }

    /** The scan looks again once per process (step 2.8d), not at every resume. */
    private val catchUpGate = CatchUpGate()

    suspend fun scheduleInboxScan() {
        if (overrides != null) return
        scheduleInboxScanIfNeeded(
            isNeeded = scanInbox::isNeeded,
            enqueue = { InboxScanWorker.enqueue(application) },
            catchUpDue = catchUpGate::due,
            enqueueCatchUp = { InboxCatchUpWorker.enqueue(application) },
            reportFailure = reportFailure,
        )
    }

    /**
     * Both repositories are private: the inbox needs the use case, not the
     * repositories, and keeping them in here is what stops a screen from
     * reaching past it later.
     *
     * `Dispatchers.IO` is named here rather than injected because this is the
     * composition root, which is the one place allowed to know it. The
     * `AppDispatchers` holder docs/03 §3.2 sketches arrives when something other
     * than a test needs to swap it.
     */
    val observeInbox: ObserveInbox by lazy {
        ObserveInbox(
            messageRepository,
            contactRepository,
            blockedSenderRepository,
            labelRepository,
            conversationMeta,
            trace = stageTrace,
        )
    }

    /**
     * The Blocked folder (FR-M12, step 1.6d): the same provider data the inbox
     * reads, kept rather than dropped. There is no second store for it to come
     * from -- a blocked message is written to the Telephony provider like any
     * other (docs/02 §4.1).
     */
    val observeBlocked: ObserveBlocked by lazy {
        ObserveBlocked(messageRepository, contactRepository, blockedSenderRepository)
    }

    /** Blocking a sender from one of their threads, and letting them back in. */
    val blockSender: BlockSender by lazy { BlockSender(blockedSenderRepository, scheduledMessages, reportFailure) }

    val unblockSenders: UnblockSenders by lazy { UnblockSenders(blockedSenderRepository) }

    val observeConversation: ObserveConversation by lazy {
        ObserveConversation(messageRepository, contactRepository, labelRepository, conversationMeta)
    }

    /** Searching every message by what it says and who sent it (FR-M11, step 1.6a). */
    val search: Search by lazy { Search(messageRepository, contactRepository) }

    /**
     * The user's own preferences (FR-U1, step 1.8). Read by the Settings screen
     * and by [SmsOrganizerAppTheme], which is the theme every screen is drawn
     * inside -- so there is one instance and one file, and the screen that sets
     * the preference and the colours that obey it cannot disagree.
     *
     * No use case in front of it, for the reason [simRepository] has none: there
     * is no rule to apply to "what did the user choose", and a use case here
     * would be a type that forwarded a call.
     */
    val settingsRepository: SettingsRepository by lazy {
        preferencesSettingsRepository(application)
    }

    /**
     * The app lock's state (FR-P1, ADR-0027): in this process's memory and nowhere else, on a monotonic clock. Read by
     * [MainActivity] and the Settings screen's gate and by **nothing that runs without a screen** -- no receiver,
     * worker,
     * alarm or use case is given it (TC-LOCK-05).
     */
    val appLock: AppLock by lazy { AppLock(now = ::monotonicNowMillis) }

    /** Whether the phone can ask for a credential, asked each time (TC-LOCK-03). */
    val lockCapability: LockCapability by lazy { PlatformLockCapability(application) }

    /** FR-S12: what Android currently allows, for the Settings screen to read each time it opens. */
    val notificationCapability: NotificationCapability by lazy { PlatformNotificationCapability(application) }

    /**
     * FR-S12 (step 2.10): whether the channel this verdict would post on is one the user still
     * wants announced.
     *
     * The composition root is where this belongs, because it is the only place that can see both
     * halves: `MessageChannel.forIncoming` is `core:notifications`' mapping -- the one place a
     * classification becomes a channel -- and `SettingsRepository` is the domain's. `core:domain`
     * may see neither of those modules, so it takes this as a function (`ClassifyAndNotify`).
     *
     * `first()` and not a cached collection: a receive is a one-off that wants the preference as
     * it is now, and holding a subscription open for the life of the process to save a file read
     * per received message would be the wrong trade.
     */
    private suspend fun channelEnabled(classification: Classification): Boolean =
        channelAnnounces(classification, settingsRepository.disabledChannels.first())

    /**
     * The SIMs the phone can send on (FR-M4). Not private, because the
     * conversation screen's ViewModel reads the list itself: it is one
     * `suspend` read with no rule attached to it, and a use case wrapping it
     * would be a type that only forwarded a call.
     */
    val simRepository: SimRepository by lazy {
        PlatformSimRepository(application, Dispatchers.IO)
    }

    /**
     * For work that must outlive the thing that started it: a broadcast
     * receiver's own lifetime ends when `onReceive` returns, and a notification
     * action's write has to survive that (docs/02 §5).
     *
     * `SupervisorJob` so one failed action does not cancel the next: the
     * children here are unrelated pieces of work that happen to share a
     * lifetime, not steps of one task.
     */
    val applicationScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    val notifier: Notifier by lazy {
        SystemNotifier(
            context = application,
            // The one place that knows both the notification and the nav graph
            // (docs/03 §3.2): `core:notifications` cannot name `MainActivity`.
            conversationIntent = { threadId -> MainActivity.conversationIntent(application, threadId) },
        )
    }

    /** The plain SMS export (step 2.7a, FR-B1): the provider's messages, a page at a time, into SMS Backup &
     * Restore's XML. */
    val exportMessages: ExportMessages by lazy {
        ExportMessages(
            messageRepository,
            SmsBackupXmlWriterFactory(),
            System::currentTimeMillis,
            reportFailure = reportFailure,
        )
    }

    /** Import (step 2.7b, FR-B2, ADR-0025): the role gate, two passes, de-duplication, and labelling what it writes. */
    val backupCipher: BackupCipher by lazy { TinkBackupCipher() }

    val importMessages: ImportMessages by lazy {
        ImportMessages(
            defaultSmsApp = defaultSmsApp,
            reader = SmsBackupXmlReader(),
            messages = messageRepository,
            labels = labelRepository,
            organised = conversationMeta,
            blockedSenders = blockedSenderRepository,
            newLabeller = {
                MessageLabeller(
                    contactRepository,
                    classifier::classify,
                    labelRepository,
                    System::currentTimeMillis,
                    reportFailure,
                )
            },
            reportFailure = reportFailure,
        )
    }

    val markConversationRead: MarkConversationRead by lazy {
        MarkConversationRead(messageRepository, notifier)
    }

    /**
     * The bulk actions of selection mode (FR-M18, step 1.7d).
     *
     * [markAllRead] takes the notifier and the other two do not: *Mark
     * everything read* is about every thread, so every conversation
     * notification goes with it, while a selection is a handful of messages
     * inside one thread and cancelling would clear the badge for the ones still
     * unread.
     */
    val deleteMessages: DeleteMessages by lazy { DeleteMessages(messageRepository, forgetLabels) }

    val markRead: MarkRead by lazy { MarkRead(messageRepository) }

    val markAllRead: MarkAllRead by lazy { MarkAllRead(messageRepository, notifier) }

    /** The Archived folder (FR-M15, step 2.5a). */
    val observeArchived: ObserveArchived by lazy {
        ObserveArchived(messageRepository, contactRepository, blockedSenderRepository, conversationMeta)
    }

    /** Pin and archive (FR-M16, FR-M15), per conversation. */
    val pinConversation: PinConversation by lazy { PinConversation(conversationMeta, System::currentTimeMillis) }

    /** Mute (FR-M19), per conversation. */
    val muteConversation: MuteConversation by lazy { MuteConversation(conversationMeta) }

    val archiveConversation: ArchiveConversation by lazy {
        ArchiveConversation(conversationMeta, System::currentTimeMillis)
    }

    /**
     * Deleting a conversation (FR-M10, step 1.6c). It takes the notifier as well
     * as the provider because the notification id is the thread id, so a deleted
     * conversation's notification has to come down with it (docs/02 §3.4).
     */
    val deleteConversation: DeleteConversation by lazy {
        DeleteConversation(
            messageRepository,
            notifier,
            forgetLabels,
            conversationMeta,
            forgetScheduled::of,
            reportFailure,
        )
    }

    /**
     * The radio, and where it reports back to (docs/02 §4.2). Step 1.4b left
     * this unwired on purpose, because the receiver that answers the status
     * `PendingIntent`s did not exist until 1.4c; this is that wiring.
     *
     * The two intent factories come from `SmsStatusReceiver` rather than being
     * built here, so the whole scheme that keeps one part's result off another
     * part's row -- the data URI, the request code and the mutability -- stays in
     * one file next to the receiver that reads it.
     */
    private val smsGateway: SmsGateway by lazy {
        SmsSender(
            context = application,
            sentIntent = { messageId, part -> SmsStatusReceiver.sentIntent(application, messageId, part) },
            deliveredIntent = { messageId, part -> SmsStatusReceiver.deliveredIntent(application, messageId, part) },
        )
    }

    /** Whether a message may go to an address: false for a blocked contact (step 2.19, ADR-0047). */
    val recipientGuard: RecipientGuard by lazy { BlockedRecipientGuard(blockedSenderRepository, reportFailure) }

    /**
     * `System::currentTimeMillis` is named here for the reason `Dispatchers.IO`
     * is: the composition root is the one place allowed to know the real clock,
     * and the use case takes a function so a test can hand it a fixed one.
     */

    val sendMessage: SendMessage by lazy {
        SendMessage(messageRepository, smsGateway, recipientGuard, System::currentTimeMillis)
    }

    /**
     * The scheduled send (FR-M21, step 2.6, ADR-0024): the pending rows, the one-alarm-per-message clock, and the three
     * use cases over them. The repository is reached through a function, like the others, so a database that cannot be
     * opened costs the scheduled send and not the process.
     */
    private val scheduledMessages: ScheduledMessageRepository by lazy {
        RoomScheduledMessageRepository({ database }, Dispatchers.IO)
    }

    private val alarmScheduler: AlarmScheduler by lazy { AlarmManagerScheduler(application) }

    /** Senders whose delete is waiting out its undo window: held by the inbox, honoured by the fire path (2.18). */
    val deleteWindow: DeleteWindow by lazy { DeleteWindow() }

    /** A deleted conversation's scheduled messages go with it (step 2.18). */
    val forgetScheduled: ForgetScheduled by lazy { ForgetScheduled(scheduledMessages, scheduleMessage, reportFailure) }

    val scheduleMessage: ScheduleMessage by lazy {
        ScheduleMessage(scheduledMessages, alarmScheduler, recipientGuard, System::currentTimeMillis, reportFailure)
    }

    /** The Scheduled screen's list (step 2.6b): names resolved through contacts, an unreadable store said to be
     * unreadable. */
    val observeScheduled: ObserveScheduled by lazy {
        ObserveScheduled(
            scheduledMessages,
            contactRepository,
            reportFailure,
        )
    }

    /** What the user is told when a scheduled message does not go (step 2.6c), on the `send_failed` channel. */
    val scheduledNotifier: ScheduledNotifier by lazy {
        SystemScheduledNotifier(application) { MainActivity.scheduledIntent(application) }
    }

    private val scheduledProblems: ScheduledProblems by lazy {
        ScheduledProblems(scheduledNotifier, notifier, contactRepository, reportFailure)
    }

    val fireScheduledMessage: FireScheduledMessage by lazy {
        FireScheduledMessage(
            scheduledMessages,
            sendMessage,
            alarmScheduler,
            scheduledProblems,
            deleteWindow,
            System::currentTimeMillis,
            reportFailure,
        )
    }

    /** Retry, Send now and Send again (step 2.6c). */
    val sendScheduledNow: SendScheduledNow by lazy {
        SendScheduledNow(
            scheduledMessages,
            fireScheduledMessage,
            scheduledProblems,
            recipientGuard,
            System::currentTimeMillis,
        )
    }

    val discardScheduled: DiscardScheduled by lazy {
        DiscardScheduled(scheduledMessages, alarmScheduler, scheduledProblems, reportFailure)
    }

    val rearmScheduledMessages: RearmScheduledMessages by lazy {
        RearmScheduledMessages(
            scheduledMessages,
            alarmScheduler,
            fireScheduledMessage,
            scheduledProblems,
            System::currentTimeMillis,
            reportFailure,
        )
    }

    /**
     * Puts the scheduled messages back on the clock at process start (ADR-0024): idempotent, no poll. Not in the
     * `benchmark` build, which must not open the real database.
     */
    fun rearmScheduledMessagesOnStart() {
        if (overrides != null) return
        applicationScope.launch(Dispatchers.IO) { rearmScheduledMessages() }
    }

    val recordSendStatus: RecordSendStatus by lazy {
        RecordSendStatus(messageRepository, contactRepository, notifier)
    }

    val retrySend: RetrySend by lazy { RetrySend(messageRepository, smsGateway, notifier, recipientGuard) }

    /**
     * The Reply action on a conversation notification (step 1.4f). Built out of
     * the two use cases it orders rather than out of repositories: a reply is a
     * send like any other, and what it adds is that the conversation is read
     * afterwards.
     */
    val replyToConversation: ReplyToConversation by lazy {
        ReplyToConversation(sendMessage, markConversationRead)
    }

    private val classifier: Classifier by lazy { Classifier() }

    /**
     * The receive pipeline (docs/02 §4.1), reached by `SmsDeliverReceiver`
     * through [SmsOrganizerApp].
     *
     * `classify` is passed as a function, not as the `Classifier`: the use case
     * needs something that classifies, not that type, which is what keeps
     * `core:classifier` out of `core:domain`'s API.
     *
     * `reportFailure` is where a swallowed failure goes. `core:domain` is a pure
     * JVM module and cannot reach `android.util.Log` (docs/03 §1), so the
     * composition root supplies it -- stage and exception only, never a body or
     * an address (CLAUDE.md).
     */
    val processIncomingSms: ProcessIncomingSms by lazy {
        ProcessIncomingSms(
            messages = messageRepository,
            contacts = contactRepository,
            classify = classifier::classify,
            labels = labelRepository,
            now = System::currentTimeMillis,
            notifier = notifier,
            blockedSenders = blockedSenderRepository,
            reportFailure = { stage, failure -> Log.w("SmsOrg/Rx", "$stage failed", failure) },
            organised = conversationMeta,
            offerCopyOtp = { !otpMasking.isActive() },
            channelEnabled = ::channelEnabled,
        )
    }

    /**
     * The same pipeline for a message that arrived as a photo (step 1.5c-iii).
     * 1.5c-ii built it and deliberately left it unwired, because the receiver
     * that answers the download had not been written -- the bargain 1.4b made
     * with `SmsSender` until 1.4c.
     *
     * Reached by `MmsDownloadedReceiver` through [SmsOrganizerApp]. The WAP push
     * receiver reaches [storeMmsNotification] instead: a push is a notice that
     * something is waiting, and until the bytes arrive there is nothing to
     * classify or to notify about.
     */
    val processIncomingMms: ProcessIncomingMms by lazy {
        ProcessIncomingMms(
            messages = messageRepository,
            contacts = contactRepository,
            classify = classifier::classify,
            labels = labelRepository,
            now = System::currentTimeMillis,
            notifier = notifier,
            blockedSenders = blockedSenderRepository,
            reportFailure = { stage, failure -> Log.w("SmsOrg/Rx", "$stage failed", failure) },
            organised = conversationMeta,
            offerCopyOtp = { !otpMasking.isActive() },
            channelEnabled = ::channelEnabled,
        )
    }

    /**
     * The row that stands for a message still at the carrier (step 1.5d-i),
     * reached by `MmsWapPushReceiver` through [SmsOrganizerApp].
     *
     * No classifier and no notifier: nothing has arrived to classify, and the
     * user is told once, when it does.
     */
    val storeMmsNotification: StoreMmsNotification by lazy {
        StoreMmsNotification(messageRepository, blockedSenderRepository, conversationMeta, reportFailure)
    }

    /**
     * What a failed fetch leaves behind, reached by `MmsDownloadedReceiver`
     * (step 1.5d-i). One column on one row, and the difference between a
     * message the user can ask for again and a line in logcat.
     */
    val recordMmsDownloadFailure: RecordMmsDownloadFailure by lazy {
        RecordMmsDownloadFailure(messageRepository)
    }

    /**
     * The button on a waiting bubble (step 1.5d-ii).
     *
     * [PlatformMmsFetcher] is the only implementation of the port and is built
     * here rather than injected, like the rest of the Android edge in this
     * container: it is `SmsManager`, a `content://` uri and a `PendingIntent`,
     * and a test that swapped it would be testing nothing.
     */
    val downloadWaitingMms: DownloadWaitingMms by lazy {
        DownloadWaitingMms(messageRepository, PlatformMmsFetcher(application))
    }
}

private const val NANOS_PER_MS = 1_000_000L
