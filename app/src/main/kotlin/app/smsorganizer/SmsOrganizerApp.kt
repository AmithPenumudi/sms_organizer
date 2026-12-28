package app.smsorganizer

import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import app.smsorganizer.core.designsystem.copyToClipboard
import app.smsorganizer.core.domain.DiscardScheduled
import app.smsorganizer.core.domain.FireScheduledMessage
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.ProcessIncomingMms
import app.smsorganizer.core.domain.ProcessIncomingSms
import app.smsorganizer.core.domain.RearmScheduledMessages
import app.smsorganizer.core.domain.RecordMmsDownloadFailure
import app.smsorganizer.core.domain.RecordSendStatus
import app.smsorganizer.core.domain.RefuseComposeWhileLocked
import app.smsorganizer.core.domain.ReplyToConversation
import app.smsorganizer.core.domain.RetrySend
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.domain.SendScheduledNow
import app.smsorganizer.core.domain.StoreMmsNotification
import app.smsorganizer.core.notifications.MessageChannel
import app.smsorganizer.core.notifications.NotificationActionHost
import app.smsorganizer.core.telephony.MmsReceiveHost
import app.smsorganizer.core.telephony.ScheduledSendHost
import app.smsorganizer.core.telephony.SmsReceiveHost
import app.smsorganizer.core.telephony.SmsSendHost
import app.smsorganizer.core.telephony.SmsStatusHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Owns the [AppContainer] for the life of the process (docs/03 §3.2). Receivers
 * and workers run with no activity alive, so the graph has to hang off the
 * `Application` rather than off a screen.
 *
 * It implements the host interfaces because Android builds a manifest
 * receiver -- or a started service -- itself, with no arguments, and neither
 * `core:notifications` nor `core:telephony` can name this class -- each may depend on `core:model`
 * and `core:domain` and nothing else (docs/03 §1). So a receiver asks the
 * `Application` for its work through an interface its own module declares, and
 * the composition root is the only thing that knows both sides.
 */
class SmsOrganizerApp :
    Application(),
    NotificationActionHost,
    MmsReceiveHost,
    SmsReceiveHost,
    SmsStatusHost,
    ScheduledSendHost,
    SmsSendHost {
    lateinit var container: AppContainer
        private set

    override val markConversationRead: MarkConversationRead get() = container.markConversationRead

    override val processIncomingMms: ProcessIncomingMms get() = container.processIncomingMms

    override val processIncomingSms: ProcessIncomingSms get() = container.processIncomingSms

    override val recordMmsDownloadFailure: RecordMmsDownloadFailure get() = container.recordMmsDownloadFailure

    override val recordSendStatus: RecordSendStatus get() = container.recordSendStatus

    override val replyToConversation: ReplyToConversation get() = container.replyToConversation

    override val refuseComposeWhileLocked: RefuseComposeWhileLocked get() = container.refuseComposeWhileLocked

    override val retrySend: RetrySend get() = container.retrySend

    override val sendScheduledNow: SendScheduledNow get() = container.sendScheduledNow

    override val discardScheduled: DiscardScheduled get() = container.discardScheduled

    /**
     * Copy OTP (FR-S4): the clipboard is a `Context`, and the one function that
     * marks a clip sensitive is `core:designsystem`'s. Below Android 13 the system
     * says nothing when a clip is set, so the user is told; from 13 it does.
     */
    override suspend fun copyOtp(code: String) {
        // The notification may have been posted before the call began (FR-S11,
        // ADR-0020): a tap during a call with masking on copies nothing.
        if (container.otpMasking.isActive()) {
            toast(R.string.otp_not_copied_during_call)
            return
        }
        copyToClipboard(this, code, isSensitive = true)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast(R.string.otp_copied)
    }

    private fun toast(message: Int) {
        Handler(Looper.getMainLooper()).post { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    override val sendMessage: SendMessage get() = container.sendMessage

    override val storeMmsNotification: StoreMmsNotification get() = container.storeMmsNotification

    override val applicationScope: CoroutineScope get() = container.applicationScope

    override val fireScheduledMessage: FireScheduledMessage get() = container.fireScheduledMessage

    override val rearmScheduledMessages: RearmScheduledMessages get() = container.rearmScheduledMessages

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        // Here rather than at the first notification, so the five channels are
        // in Android's Settings for the user to configure before any message
        // arrives (docs/02 §3.4). Idempotent, and the notifier creates them
        // again anyway: a notification posted to a channel that does not exist
        // is dropped without a word, which is not a failure worth risking on
        // one call site.
        MessageChannel.createAll(this)

        // On every launch and not only the first (ADR-0016): the rule is "no
        // completed scan", and a database recreated on a later launch has none.
        // Off the main thread because it reads the database.
        container.applicationScope.launch(Dispatchers.IO) { container.scheduleInboxScan() }

        // Nightly, and once now if the scan has finished (ADR-0019). Process start only,
        // not every resume: it reads the whole label table.
        container.applicationScope.launch(Dispatchers.IO) { container.scheduleReconcile() }

        // The daily clean-up exists only while a switch is on (FR-S8, ADR-0021).
        container.scheduleAutoClean()

        // Every scheduled message back on the clock (FR-M21, ADR-0024). A process start is one of the things that
        // forgets alarms, and re-arming is idempotent and not a poll.
        container.rearmScheduledMessagesOnStart()
    }
}
