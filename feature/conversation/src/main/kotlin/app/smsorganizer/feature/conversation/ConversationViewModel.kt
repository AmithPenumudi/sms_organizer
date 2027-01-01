package app.smsorganizer.feature.conversation

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.domain.BlockSender
import app.smsorganizer.core.domain.DeleteMessages
import app.smsorganizer.core.domain.DownloadWaitingMms
import app.smsorganizer.core.domain.ExplainCategory
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.MarkRead
import app.smsorganizer.core.domain.MarkUnread
import app.smsorganizer.core.domain.MessageNotStoredException
import app.smsorganizer.core.domain.MuteConversation
import app.smsorganizer.core.domain.ObserveConversation
import app.smsorganizer.core.domain.PinConversation
import app.smsorganizer.core.domain.RecipientBlockedException
import app.smsorganizer.core.domain.RetrySend
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.domain.SimRepository
import app.smsorganizer.core.model.CategoryExplanation
import app.smsorganizer.core.model.ConversationDetail
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.ScheduleNotice
import app.smsorganizer.core.model.Sim
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Holds one conversation's state (docs/03 §2), and sends from it.
 *
 * Four sources, combined: the thread itself, the draft, the SIMs the phone has,
 * and which one the user picked. The last two are state rather than something
 * derived from the thread on every emission, which is the whole reason the
 * combine is here -- a picked SIM has to survive the next message arriving.
 *
 * Deleting a whole conversation is the inbox's, from a long press on its row
 * (step 1.6c). Deleting *messages* from inside a thread is step 1.7d, and it
 * lives in [MessageSelection] rather than here: it is a self-contained piece of
 * state with a timer in it, and this class's other job shares nothing with it.
 *
 * `LongParameterList` is suppressed, and the rule is counting what the
 * composition root hands this class: seven use cases, the SIM list, and which
 * thread it is. The parameter object it asks for would be the same seven things
 * in a bag, with a type nobody else has a use for -- the wiring here is manual
 * and lives in `AppContainer` (ADR-0003).
 */
@Suppress("LongParameterList", "TooManyFunctions")
class ConversationViewModel(
    observeConversation: ObserveConversation,
    private val sendMessage: SendMessage,
    private val retrySend: RetrySend,
    private val downloadWaitingMms: DownloadWaitingMms,
    blockSender: BlockSender,
    blockImpact: suspend (String) -> AutoClean.BlockImpact?,
    deleteMessages: DeleteMessages,
    markRead: MarkRead,
    markUnread: MarkUnread,
    probe: Int,
    markConversationRead: MarkConversationRead,
    simRepository: SimRepository,
    private val explainCategory: ExplainCategory,
    pinConversation: PinConversation,
    scheduleMessage: ScheduleMessage,
    muteConversation: MuteConversation,
    archiveConversation: ArchiveConversation,
    threadId: Long,
) : ViewModel() {
    private val draft = MutableStateFlow("")

    /** A reply the provider would not store, until the next edit or send (step 2.46). */
    private val replyNotStored = MutableStateFlow(false)

    private val sims = MutableStateFlow<List<Sim>>(emptyList())

    /**
     * The SIM the user chose, or null while nobody has chosen one.
     *
     * Null is not "the default SIM": it means the default is still whatever the
     * thread's own history says, which is a different answer every time the
     * thread changes. Collapsing the two would make the first message arriving
     * after a choice undo it.
     */
    private val chosenSubscriptionId = MutableStateFlow<Int?>(null)

    init {
        // Once per open thread. A SIM changing while a conversation is on screen
        // means the user opened the SIM tray, which they cannot do from here
        // (`SimRepository`).
        viewModelScope.launch { sims.value = simRepository.activeSims() }

        // Opening a conversation marks the whole thread read and takes its notification down (FR-M10, ADR-0032): once,
        // here, when the view model for this thread is created, not on scroll and not again for a message that arrives
        // while it is open (a deliberate non-goal, ADR-0032). `launchReporting` because a provider that refuses the
        // write (the app is not the default) must cost the badge and never the screen.
        launchReporting("markRead") { markConversationRead(threadId) }
    }

    /** Block, and the warning that may come first (step 2.29). */
    internal val blocking = BlockWithWarning(viewModelScope, blockSender, blockImpact)

    /** The answer to "Why this category?" while the dialog is open, else null (step 2.2d). */
    internal val why = WhyCategory()

    /** Pin and archive this thread (step 2.5a): per conversation, unlike Block, which is the sender's. */
    internal val organise =
        ConversationOrganise(viewModelScope, pinConversation, muteConversation, archiveConversation, threadId)

    /** Schedule the draft for later (FR-M21, step 2.6b). */
    internal val scheduling = ScheduleFromDraft(viewModelScope, scheduleMessage)

    /** Selection mode inside the thread (step 1.7d). */
    internal val selection = MessageSelection(deleteMessages, markRead, markUnread, viewModelScope)

    val uiState: StateFlow<ConversationUiState> =
        combine(
            observeConversation(threadId),
            draft,
            sims,
            chosenSubscriptionId,
            // The selection and the explanation are the two that change what the
            // screen *shows* rather than what the thread holds; `combine` has
            // typed overloads up to five flows.
            combine(
                selection.state,
                why.state,
                combine(scheduling.notice, blocking.refused, replyNotStored, ::Triple),
                ::Triple,
            ),
            ::stateFrom,
        ).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
            initialValue = ConversationUiState(),
        )

    /**
     * "Why this category?" (step 2.2d): reads what was recorded for the newest
     * message and opens the dialog with it. A read that fails shows nothing
     * (logged): the dialog must not claim "not sorted yet" for a database it
     * could not read.
     */
    fun onWhyThisCategory() {
        val state = uiState.value
        // The newest **received** message, not the newest: the user's own reply, sent last, can never have a label, so
        // asking about it would say "not sorted yet" of a thread that is sorted (step 2.34). None received is null.
        val latest = state.messages.lastOrNull { it.box == MessageBox.INBOX }?.let { MessageRef(it.id, it.kind) }
        val isGroup = state.senderNames.isNotEmpty()
        launchReporting("explain") { why.show(explainCategory(latest, isGroup)) }
    }

    fun onDraftChange(text: String) {
        replyNotStored.value = false
        draft.value = text
    }

    fun onSelectSim(subscriptionId: Int) {
        chosenSubscriptionId.value = subscriptionId
    }

    /**
     * Sends what has been typed, to whoever this thread is with, on the SIM the
     * picker is showing.
     *
     * The draft is cleared first, not after: the message is in the thread from
     * the moment `SendMessage` has written the row, so leaving the text in the
     * box would show it twice and invite a second send of the same words. If
     * the radio refuses, the row is already marked failed and the bubble says
     * so -- the words are not lost, they are in the thread with a Retry on them.
     */
    fun onSend() {
        val state = uiState.value
        if (!state.canSend) return

        val body = state.draft
        val recipient = state.recipient
        val subscriptionId = state.sendingSubscriptionId
        draft.value = ""
        replyNotStored.value = false

        launchReporting("send") {
            try {
                sendMessage(recipient, body, subscriptionId)
            } catch (_: RecipientBlockedException) {
                // Refused before anything was stored (step 2.19): the words come back, and the screen says why.
                draft.value = body
                scheduling.recipientBlocked()
            } catch (failure: MessageNotStoredException) {
                // Stage and exception only (CLAUDE.md). The words come back, ahead of anything typed since.
                Log.w(TAG, "send not stored", failure)
                draft.update { typed -> if (typed.isEmpty()) body else "$body\n$typed" }
                replyNotStored.value = true
            }
        }
    }

    /**
     * The clock beside send (FR-M21, step 2.6b): the draft is stored to be sent at [fireAt] and the box is cleared
     * once it is
     * stored. Refused, like a send, when there is nothing to send or nobody to send it to.
     */
    fun onSchedule(fireAt: Long) {
        val state = uiState.value
        if (!state.canSend) return

        scheduling.schedule(state.recipient, state.draft, state.sendingSubscriptionId, fireAt) { draft.value = "" }
    }

    /** The Retry on a failed bubble, which is step 1.4c's `RetrySend`. */
    fun onRetry(messageId: Long) {
        launchReporting("retry") {
            try {
                retrySend(messageId)
            } catch (_: RecipientBlockedException) {
                scheduling.recipientBlocked()
            }
        }
    }

    /**
     * The button on a bubble whose message is still at the carrier
     * (step 1.5d-ii).
     *
     * Nothing is held here about the tap. Whether the message is still worth
     * asking for is a question for the provider, and what the user sees
     * afterwards is the row changing -- which arrives through the same Flow as
     * everything else on this screen.
     */
    fun onDownload(messageId: Long) {
        launchReporting("download") { downloadWaitingMms(messageId) }
    }

    /**
     * Blocks whoever this thread is with (FR-M12, step 1.6d).
     *
     * The address comes from the newest message, which is the same address a
     * reply would go to (`ConversationUiState.recipient`) -- the one answer this
     * screen already treats as "the other party". Which sender that is, and
     * what blocking them means, is `BlockSender`'s: this is a tap, not a rule.
     *
     * Nothing changes on this screen afterwards, and nothing is meant to: the
     * thread's messages are still there to read. What changes is the inbox,
     * which the thread has left, and that is why the route leaves the screen
     * with it.
     */
    fun onBlockSender(onBlocked: () -> Unit = {}) {
        val state = uiState.value
        if (!state.canBlockSender) return

        blocking.ask(state.recipient, onBlocked)
    }

    /** The refusal dialog was acknowledged (step 2.19). */
    fun onBlockRefusedDismissed() {
        blocking.dismissRefused()
    }

    /**
     * Runs [work] and swallows what it threw, after logging the stage.
     *
     * `SendMessage` and `RetrySend` both rethrow deliberately: their other
     * callers are a receiver and a service that have to log the failure. Here
     * there is nothing above to catch it -- an exception escaping a
     * `viewModelScope` coroutine takes the process down -- and the provider row
     * already carries the failure, which is what the user acts on.
     *
     * The stage and the exception, and nothing else: never a body, an address or
     * a SIM (CLAUDE.md).
     */
    @Suppress("TooGenericExceptionCaught")
    private fun launchReporting(
        stage: String,
        work: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            try {
                work()
            } catch (failure: Exception) {
                Log.w(TAG, "$stage failed", failure)
            }
        }
    }

    private fun stateFrom(
        detail: ConversationDetail,
        draft: String,
        sims: List<Sim>,
        chosen: Int?,
        shown: Triple<MessageSelection.State, CategoryExplanation?, Triple<ScheduleNotice?, Boolean, Boolean>>,
    ) = ConversationUiState(
        canFetchMms = downloadWaitingMms.canDownload(),
        title = detail.displayName,
        // A message waiting out its undo window is off the screen, exactly as a
        // conversation pending deletion is off the inbox.
        messages = detail.messages.filterNot { MessageRef(it.id, it.kind) in shown.first.hidden },
        isLoading = false,
        draft = draft,
        sims = sims,
        sendingSubscriptionId = sendingSubscription(chosen, sims, detail.messages),
        senderNames = detail.senderNames,
        selected = shown.first.chosen - shown.first.hidden,
        pendingCount = shown.first.hidden.size,
        explanation = shown.second,
        scheduleNotice = shown.third.first,
        blockRefused = shown.third.second,
        replyNotStored = shown.third.third,
        // Straight through: what the contacts app can be asked about this
        // sender is `ObserveConversation`'s answer (FR-M17, step 1.7c), and
        // nothing here adds to it.
        contactTarget = detail.contactTarget,
        // Straight through, like the contact target above: the chip is `ObserveConversation`'s answer.
        otps = detail.otps,
        isPinned = detail.isPinned,
        isMuted = detail.isMuted,
    )

    /**
     * Which SIM the next message goes out on (FR-M4).
     *
     * With fewer than two SIMs there is nothing to choose and nothing to say:
     * [Message.UNKNOWN_SUBSCRIPTION] lets the platform use its own default,
     * which is the right answer on a single-SIM phone and the only possible one
     * when `READ_PHONE_STATE` was refused and the list came back empty.
     *
     * With two, the default is the SIM this thread last used -- readable from
     * `sub_id` on its newest message, and right in almost every case.
     * Remembering a choice the user made and then navigated away from needs
     * somewhere to persist it, which is step 1.8. A remembered id that is not in
     * the phone any more falls through to the first SIM, because a picker that
     * offers a choice has to be showing one of the options.
     */
    private fun sendingSubscription(
        chosen: Int?,
        sims: List<Sim>,
        messages: List<Message>,
    ): Int =
        when {
            sims.size < 2 -> {
                Message.UNKNOWN_SUBSCRIPTION
            }

            else -> {
                val wanted = chosen ?: messages.lastOrNull()?.subscriptionId
                sims.firstOrNull { it.subscriptionId == wanted }?.subscriptionId
                    ?: sims.first().subscriptionId
            }
        }

    private companion object {
        /** The same five seconds as the inbox (docs/03 §3.3). */
        const val SUBSCRIPTION_GRACE_MS = 5_000L

        const val TAG = "SmsOrg/Tx"
    }
}
