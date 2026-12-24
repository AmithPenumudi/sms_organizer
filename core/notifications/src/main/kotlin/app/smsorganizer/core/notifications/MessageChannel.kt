package app.smsorganizer.core.notifications

import android.app.NotificationManager
import android.content.Context
import androidx.annotation.StringRes
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.MessageChannelId

/**
 * The five notification channels of `02-architecture.md` §3.4.
 *
 * A channel is the user's control, not ours. [importance] is only the value it
 * *starts* at, and the user's change to it is the setting that counts -- which
 * is exactly why Promotional gets its own channel rather than a quieter
 * notification (FR-S7): someone who wants offers to buzz can turn it up, and
 * nothing in the app has to know.
 *
 * **Precisely what Android allows afterwards**, because step 2.10 rests on it
 * and an earlier version of this comment overstated it. `createNotificationChannel`
 * on an id that already exists updates the name, the description and the group
 * (the group only if the channel is not in one yet), and **ignores every other
 * field**. Importance is the one with a condition rather than a flat refusal: it
 * is changed only if the new value is *lower* than the current one **and** the
 * user has not altered any setting on that channel -- so it can be lowered,
 * once, for someone who has never opened it, and it can **never be raised**.
 *
 * That is why FR-S12's switches are not built on importance, and why nothing in
 * this app writes importance after the first `createAll`. A switch built on it
 * would be one-way -- off might take, on never could -- and for any user who had
 * ever opened that channel in the system's settings, even the off would be
 * ignored. A control that fires once, in one direction, for some users is worse
 * than no control, because it fails silently and differently per user. A
 * notification the user does not want is suppressed by **not posting it**
 * (`ClassifyAndNotify`, ADR-0041).
 *
 * Source: `NotificationManager.createNotificationChannel` and
 * `NotificationChannelCompat` in the platform reference. The developer guide's
 * flat "you can't change the importance" is the same rule read loosely; the
 * reference is the one quoted here. Not asserted from a Robolectric test: a
 * shadow's behaviour is not Android's, and this is exactly the kind of platform
 * rule a shadow simplifies (docs/07 §3.9).
 *
 * [SEND_FAILED] also carries a scheduled message that did not go (step 2.6c): the user's own outgoing message not
 * going is what
 * that switch is for, so there is no sixth channel and the count stays five.
 *
 * [SEND_FAILED] had no caller until 1.4, unlike the interface methods this
 * project leaves undeclared until something calls them. A channel is different:
 * it is a row in the user's Settings, and the four that carry incoming messages
 * are created in one call. Creating the fifth later would mean a version where
 * send failures post to a channel that does not exist yet, and a notification
 * posted to a missing channel is dropped without a word.
 */
enum class MessageChannel(
    val key: MessageChannelId,
    @get:StringRes val nameRes: Int,
    val importance: Int,
) {
    PERSONAL(MessageChannelId.PERSONAL, R.string.channel_personal, NotificationManager.IMPORTANCE_HIGH),
    OTP(MessageChannelId.OTP, R.string.channel_otp, NotificationManager.IMPORTANCE_HIGH),
    TRANSACTIONAL(
        MessageChannelId.TRANSACTIONAL,
        R.string.channel_transactional,
        NotificationManager.IMPORTANCE_DEFAULT,
    ),
    PROMOTIONAL(MessageChannelId.PROMOTIONAL, R.string.channel_promotional, NotificationManager.IMPORTANCE_LOW),
    SEND_FAILED(MessageChannelId.SEND_FAILED, R.string.channel_send_failed, NotificationManager.IMPORTANCE_HIGH),
    ;

    /**
     * The string Android knows this channel by, which since step 2.10 is defined
     * once in [MessageChannelId] -- `core:datastore` stores which channels the
     * user switched off and `feature:settings` draws a row for each, and neither
     * may depend on this module (docs/03 §1).
     */
    val id: String get() = key.id

    companion object {
        /**
         * Which channel a received message belongs on.
         *
         * An OTP wins over the category it arrived with. `Category` has no OTP
         * value on purpose -- an OTP is a kind of transactional message, not a
         * separate place to look (docs/05 §1) -- so this is the one place the
         * distinction gets made, and it is made here because the *urgency*
         * differs even though the category does not: an expiring code is worth
         * a sound that a delivery update is not.
         */
        fun forIncoming(classification: Classification): MessageChannel =
            when {
                classification.otp != null -> {
                    OTP
                }

                else -> {
                    when (classification.category) {
                        Category.PERSONAL -> PERSONAL
                        Category.TRANSACTIONAL -> TRANSACTIONAL
                        Category.PROMOTIONAL -> PROMOTIONAL
                    }
                }
            }

        /**
         * Registers all five. Safe to call on every process start -- which is
         * what it is for -- because re-creating a channel with the values it
         * already has changes nothing: the name and description are rewritten
         * with the same strings, and [importance] is ignored, being neither
         * lower than what is stored nor permitted to rise. The user's own
         * changes survive it.
         *
         * Not idempotent in the sense of being inert: a channel whose name
         * changes with the app's locale is updated here, which is the one thing
         * this call is still allowed to do.
         */
        fun createAll(context: Context) {
            val manager = NotificationManagerCompat.from(context)
            entries.forEach { channel ->
                manager.createNotificationChannel(
                    NotificationChannelCompat
                        .Builder(channel.id, channel.importance)
                        .setName(context.getString(channel.nameRes))
                        .build(),
                )
            }
        }
    }
}
