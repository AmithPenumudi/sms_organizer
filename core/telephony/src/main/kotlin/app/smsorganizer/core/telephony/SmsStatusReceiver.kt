package app.smsorganizer.core.telephony

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsMessage
import androidx.core.net.toUri
import app.smsorganizer.core.model.SendOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * What the radio reports back about a message this app sent
 * (`02-architecture.md` §4.2).
 *
 * `SmsManager` answers per *part*, twice: once when the part reaches the network
 * and again, if a delivery report was asked for, when the network says it
 * arrived. Both answers come back through a `PendingIntent` this class hands out
 * and then receives.
 *
 * **Which part, and which message, is in the intent's data URI** --
 * `smsorganizer://send-status/{sent|delivered}/{messageId}/{partIndex}` -- and
 * not only in extras, because `PendingIntent` decides whether two intents are
 * the same thing without looking at extras (action, data, type, package,
 * component and categories, per `Intent.filterEquals`). Two parts whose intents
 * differed only in an extra would be one `PendingIntent`, and part 1's result
 * would be written as part 0's.
 *
 * Nothing is counted here. Each report is one guarded `UPDATE`, which is what
 * makes the order the parts report in irrelevant -- see [RecordSendStatus] and
 * `TelephonySmsDataSource.recordSendOutcome`.
 *
 * Not exported: the only holders of these `PendingIntent`s are the platform's
 * own SMS stack, and a `PendingIntent` is sent with this app's identity, so the
 * receiver does not need to be reachable by anyone else.
 */
class SmsStatusReceiver : BroadcastReceiver() {
    /**
     * `Exception` is caught whole, which `detekt.yml` allows at exactly this
     * kind of boundary (docs/10 §3.7): the work runs on an application-scoped
     * `CoroutineScope`, so an exception that escapes reaches the scope's handler
     * and takes the process down. A provider that refuses one status write must
     * not be able to crash the app.
     */
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val report = Report.from(intent.data)
        val host = context.applicationContext as? SmsStatusHost
        if (report == null || host == null) {
            TelephonyLog.warn(TelephonyLog.TX, "send status ignored (data=${intent.data}, host=${host != null})")
            return
        }

        // Null where there is nothing to write: a status report saying the
        // service centre is still trying, which will be followed by another.
        val outcome = outcomeFor(report.kind, resultCode, deliveryStatus(intent)) ?: return

        // `goAsync` keeps the process alive while the write happens; without it
        // the work can be killed the moment `onReceive` returns (docs/02 §5).
        // Null when the receiver is invoked directly rather than dispatched by
        // the system.
        val pendingResult = goAsync()
        host.applicationScope.launch {
            try {
                host.recordSendStatus(report.messageId, outcome)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                // Nothing to undo and nothing to retry: the report is gone once
                // this returns, and the row keeps whatever it last said.
                TelephonyLog.warn(TelephonyLog.TX, "send status write failed for message=${report.messageId}", failure)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    /** Which message, and which half of the answer, one broadcast is about. */
    private data class Report(
        val kind: String,
        val messageId: Long,
    ) {
        companion object {
            fun from(data: Uri?): Report? {
                if (data?.scheme != SCHEME || data.authority != AUTHORITY) return null

                // {kind}/{messageId}/{partIndex}. The part index is not read: it
                // is in the URI to keep the `PendingIntent`s apart, and the
                // write it leads to is per message.
                val kind = data.pathSegments.getOrNull(0)
                val messageId = data.pathSegments.getOrNull(1)?.toLongOrNull()
                return if (kind == null || messageId == null) null else Report(kind, messageId)
            }
        }
    }

    companion object {
        /**
         * On the intent as well as its component, so the broadcast says what it
         * is. The component is what actually routes it.
         */
        const val ACTION_SEND_STATUS = "app.smsorganizer.action.SEND_STATUS"

        private const val SCHEME = "smsorganizer"
        private const val AUTHORITY = "send-status"
        private const val KIND_SENT = "sent"
        private const val KIND_DELIVERED = "delivered"

        /** Where the platform puts the raw status report, and its format. */
        private const val EXTRA_PDU = "pdu"
        private const val EXTRA_FORMAT = "format"

        /**
         * What `SmsManager` should report to when part [partIndex] of message
         * [messageId] reaches the network, or does not.
         *
         * Immutable: the answer is the broadcast's result code, which is not part
         * of the intent, so there is nothing for the sender to fill in.
         */
        fun sentIntent(
            context: Context,
            messageId: Long,
            partIndex: Int,
        ): PendingIntent =
            pendingIntent(
                context,
                KIND_SENT,
                messageId,
                partIndex,
                PendingIntent.FLAG_IMMUTABLE,
            )

        /**
         * What the network's delivery report comes back through.
         *
         * **Mutable, unlike every other `PendingIntent` in this app** (ADR-0008,
         * and a correction to docs/02 §4.2). The delivered-or-not answer is a raw
         * status-report PDU that the platform *fills in* as an extra, and a
         * fill-in on an immutable `PendingIntent` is ignored -- so an immutable
         * one would turn every delivery report into "it arrived", including the
         * ones saying it never did.
         *
         * What that opens up is narrow: the action, data and component are all
         * set, and a fill-in can only add extras, never replace a property that
         * is already there or redirect the intent. Below API 31 there is no flag
         * for it either way -- a `PendingIntent` is mutable unless asked not to
         * be -- so this is the behaviour the whole supported range has.
         */
        fun deliveredIntent(
            context: Context,
            messageId: Long,
            partIndex: Int,
        ): PendingIntent =
            pendingIntent(
                context,
                KIND_DELIVERED,
                messageId,
                partIndex,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0,
            )

        private fun pendingIntent(
            context: Context,
            kind: String,
            messageId: Long,
            partIndex: Int,
            mutability: Int,
        ): PendingIntent {
            val uri = "$SCHEME://$AUTHORITY/$kind/$messageId/$partIndex"
            val intent =
                Intent(context, SmsStatusReceiver::class.java)
                    .setAction(ACTION_SEND_STATUS)
                    .setData(uri.toUri())

            return PendingIntent.getBroadcast(
                context,
                // docs/02 §4.2 wants the request code derived from the message id
                // and the part index, and this is derived from both and from the
                // kind. `String.hashCode` is specified by the language, so it is
                // the same number in a later process -- which matters, because
                // FLAG_UPDATE_CURRENT and cancellation match on it. A collision
                // would be harmless anyway: the data URIs still differ, and a
                // `PendingIntent` is the pair.
                uri.hashCode(),
                intent,
                mutability or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        /**
         * Which outcome a report means, or null for one that says nothing yet.
         *
         * A sent result is the broadcast's own result code. A delivery result is
         * the TP-Status byte out of the status report: below
         * [Telephony.Sms.STATUS_PENDING] the transaction completed, from there
         * to [Telephony.Sms.STATUS_FAILED] the service centre is still trying,
         * and above it has given up (3GPP TS 23.040 §9.2.3.15, which is where
         * the provider's own three constants come from).
         */
        private fun outcomeFor(
            kind: String,
            resultCode: Int,
            deliveryStatus: Int?,
        ): SendOutcome? =
            when (kind) {
                KIND_SENT -> {
                    when {
                        resultCode == Activity.RESULT_OK -> {
                            SendOutcome.Sent
                        }

                        // Every RESULT_ERROR_* is positive. A failure reported
                        // with 0 -- RESULT_CANCELED, say -- would be written to
                        // `error_code`, where 0 means nothing went wrong.
                        resultCode > 0 -> {
                            SendOutcome.Failed(resultCode)
                        }

                        else -> {
                            SendOutcome.Failed(SendOutcome.Failed.GENERIC_FAILURE)
                        }
                    }
                }

                KIND_DELIVERED -> {
                    when {
                        // No report attached: some modems send none. The
                        // broadcast only happens because the network answered,
                        // and dropping it would lose every delivery tick there.
                        deliveryStatus == null -> {
                            SendOutcome.Delivered
                        }

                        deliveryStatus >= Telephony.Sms.STATUS_FAILED -> {
                            SendOutcome.NotDelivered
                        }

                        // Still being retried, so there is nothing to write yet.
                        deliveryStatus >= Telephony.Sms.STATUS_PENDING -> {
                            null
                        }

                        else -> {
                            SendOutcome.Delivered
                        }
                    }
                }

                // A report this version does not know about: no reason to
                // guess at either column.
                else -> {
                    null
                }
            }

        private fun deliveryStatus(intent: Intent): Int? {
            val pdu = intent.getByteArrayExtra(EXTRA_PDU) ?: return null
            // A PDU this phone's modem built and we only parse: anything
            // unexpected in it is a report we cannot read, not a crash.
            return runCatching {
                SmsMessage.createFromPdu(pdu, intent.getStringExtra(EXTRA_FORMAT)).status
            }.getOrNull()
        }
    }
}
