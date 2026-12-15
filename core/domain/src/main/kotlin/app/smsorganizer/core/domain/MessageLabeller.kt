package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.CLASSIFIER_VERSION
import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SmsInput
import app.smsorganizer.core.model.ref

/**
 * What a received message's label is, **by the same rules the scan and an import both use** (FR-S6, steps 2.2 and
 * 2.7b).
 *
 * One class so that a message the scan labels and a message an import labels cannot be given different answers by
 * two copies of the same code. A labeller is made per run: it remembers a sender's override and whether an address is
 * a saved contact for as long as it lives, which saves a query a message on an inbox of a few senders.
 *
 * A message that was not received, or is only a notice of one waiting at the carrier, has no label. A message the
 * classifier cannot read has none either and the failure is reported, like the receive path (TC-UC-02).
 */
class MessageLabeller(
    private val contacts: ContactRepository,
    private val classify: (SmsInput) -> Classification,
    private val labels: LabelRepository,
    private val now: () -> Long,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    private val overrides = HashMap<SenderBlockKey, Category?>()
    private val contactAddresses = HashMap<String, Boolean>()

    suspend fun labelOf(message: Message): LabelWrite? {
        val skipped = message.box != MessageBox.INBOX || message.waiting != null
        return if (skipped) null else classified(message)
    }

    private suspend fun classified(message: Message): LabelWrite? {
        val sender = SenderParser.blockKey(message.address)
        // `getOrPut` would remember a null override as "not asked yet".
        val override =
            if (sender in overrides) {
                overrides.getValue(sender)
            } else {
                labels.senderOverride(sender).also { overrides[sender] = it }
            }
        val isContact = contactAddresses.getOrPut(message.address) { contacts.lookup(message.address) != null }
        val verdict =
            runCatching { classify(SmsInput(message.address, message.body, isContact, override)) }
                .onFailure { reportFailure("classify", it) }
                .getOrNull()
        return verdict?.let {
            LabelWrite(
                label =
                    MessageLabel(
                        message = message.ref,
                        threadId = message.threadId,
                        sender = sender,
                        classification = it,
                        classifierVersion = CLASSIFIER_VERSION,
                        classifiedAt = now(),
                    ),
                messageDate = message.timestamp,
            )
        }
    }
}
