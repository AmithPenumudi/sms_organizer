package app.smsorganizer.core.notifications

import android.app.NotificationManager
import android.content.Context
import androidx.annotation.StringRes
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification

/**
 * The five notification channels of `02-architecture.md` §3.4.
 *
 * A channel is the user's control, not ours: once it exists, Android owns its
 * importance and sound and ignores anything we say about them afterwards. So
 * [importance] is only the value it *starts* at, and the user's change to it is
 * the setting that counts -- which is exactly why Promotional gets its own
 * channel rather than a quieter notification (FR-S7): someone who wants offers
 * to buzz can turn it up, and nothing in the app has to know.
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
    val id: String,
    @get:StringRes val nameRes: Int,
    val importance: Int,
) {
    PERSONAL("personal", R.string.channel_personal, NotificationManager.IMPORTANCE_HIGH),
    OTP("otp", R.string.channel_otp, NotificationManager.IMPORTANCE_HIGH),
    TRANSACTIONAL("transactional", R.string.channel_transactional, NotificationManager.IMPORTANCE_DEFAULT),
    PROMOTIONAL("promotional", R.string.channel_promotional, NotificationManager.IMPORTANCE_LOW),
    SEND_FAILED("send_failed", R.string.channel_send_failed, NotificationManager.IMPORTANCE_HIGH),
    ;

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
         * Registers all five. Idempotent, because Android merges a channel with
         * an existing one of the same id and keeps the user's settings, so this
         * is safe to call on every process start -- which is what it is for.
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
