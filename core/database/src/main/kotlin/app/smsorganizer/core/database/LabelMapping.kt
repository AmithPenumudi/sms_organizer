package app.smsorganizer.core.database

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.ScanState
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind

/** The row for [this] label. Enums go in by name. */
fun MessageLabel.toEntity(): MessageLabelEntity =
    MessageLabelEntity(
        kind = message.kind.name,
        providerId = message.id,
        threadId = threadId,
        senderKind = sender.kind.name,
        senderKey = sender.value,
        category = classification.category.name,
        reason = classification.reason.name,
        confidence = classification.confidence,
        otp = classification.otp,
        classifierVersion = classifierVersion,
        classifiedAt = classifiedAt,
    )

/** The `sender_profile` key for [this] sender: the pair, not the bare value. */
val SenderBlockKey.profileKey: Pair<String, String> get() = kind.name to value

/**
 * The category a stored name means, or null for a name nothing answers to --
 * which reads as "no override", the same as no row. A name written by a later
 * version of the app and read by an earlier one is not a reason to fail a
 * receive.
 */
fun categoryOrNull(name: String?): Category? = Category.entries.firstOrNull { it.name == name }

/** The row for [this] write: the label, and the date its conversation's cache is ordered by. */
fun LabelWrite.toEntity(): DatedLabelEntity = DatedLabelEntity(label.toEntity(), messageDate)

fun ScanState.toEntity(): ScanStateEntity =
    ScanStateEntity(
        lastSmsId = lastSmsId,
        lastMmsId = lastMmsId,
        classifierVersion = classifierVersion,
        completedAt = completedAt,
    )

fun ScanStateEntity.toModel(): ScanState =
    ScanState(
        lastSmsId = lastSmsId,
        lastMmsId = lastMmsId,
        classifierVersion = classifierVersion,
        completedAt = completedAt,
    )

/** The label a stored row describes. Unknown enum names are not expected here: the row was written by this code. */
fun MessageLabelEntity.toModel(): MessageLabel =
    MessageLabel(
        message = MessageRef(providerId, MessageKind.valueOf(kind)),
        threadId = threadId,
        sender = SenderBlockKey(SenderBlockKind.valueOf(senderKind), senderKey),
        classification = Classification(Category.valueOf(category), Reason.valueOf(reason), confidence, otp),
        classifierVersion = classifierVersion,
        classifiedAt = classifiedAt,
    )
