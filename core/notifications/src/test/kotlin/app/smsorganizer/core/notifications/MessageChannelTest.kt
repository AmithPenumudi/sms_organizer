package app.smsorganizer.core.notifications

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Reason
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The five channels of `02-architecture.md` §3.4, and which one a verdict picks.
 *
 * Importance is the whole point of the table: it is what decides whether the
 * phone makes a sound, and the user can change it afterwards but not what it
 * starts as.
 */
@RunWith(RobolectricTestRunner::class)
class MessageChannelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(NotificationManager::class.java)

    @Test
    fun `every channel in the design is created, with the importance it specifies`() {
        MessageChannel.createAll(context)

        val created = manager.notificationChannels.associate { it.id to it.importance }

        assertThat(created)
            .containsExactlyEntriesIn(
                mapOf(
                    "personal" to NotificationManager.IMPORTANCE_HIGH,
                    "otp" to NotificationManager.IMPORTANCE_HIGH,
                    "transactional" to NotificationManager.IMPORTANCE_DEFAULT,
                    "promotional" to NotificationManager.IMPORTANCE_LOW,
                    "send_failed" to NotificationManager.IMPORTANCE_HIGH,
                ),
            )
    }

    @Test
    fun `every channel is created with a name the user can read in Settings`() {
        MessageChannel.createAll(context)

        val names = manager.notificationChannels.map { it.name.toString() }

        assertThat(names).containsNoneOf("", "null")
        assertThat(names).hasSize(MessageChannel.entries.size)
    }

    @Test
    fun `creating the channels twice leaves five, not ten`() {
        MessageChannel.createAll(context)
        MessageChannel.createAll(context)

        assertThat(manager.notificationChannels).hasSize(MessageChannel.entries.size)
    }

    @Test
    fun `a personal message goes to the personal channel`() {
        assertThat(MessageChannel.forIncoming(verdict(Category.PERSONAL))).isEqualTo(MessageChannel.PERSONAL)
    }

    @Test
    fun `a transactional message goes to the transactional channel`() {
        assertThat(MessageChannel.forIncoming(verdict(Category.TRANSACTIONAL)))
            .isEqualTo(MessageChannel.TRANSACTIONAL)
    }

    @Test
    fun `a promotional message goes to the promotional channel, which is the silent one`() {
        assertThat(MessageChannel.forIncoming(verdict(Category.PROMOTIONAL))).isEqualTo(MessageChannel.PROMOTIONAL)
        assertThat(MessageChannel.PROMOTIONAL.importance).isEqualTo(NotificationManager.IMPORTANCE_LOW)
    }

    @Test
    fun `an OTP outranks the category it came in on`() {
        // `Category` has no OTP value on purpose -- an OTP is a flag on a
        // transactional message (docs/05 §1) -- so the channel is the one place
        // the distinction has to be made.
        val otp = verdict(Category.TRANSACTIONAL).copy(otp = "483921")

        assertThat(MessageChannel.forIncoming(otp)).isEqualTo(MessageChannel.OTP)
    }

    @Test
    fun `send_failed is not something an incoming message can land on`() {
        val everyIncoming =
            Category.entries.flatMap { category ->
                listOf(verdict(category), verdict(category).copy(otp = "483921"))
            }

        assertThat(everyIncoming.map(MessageChannel::forIncoming))
            .doesNotContain(MessageChannel.SEND_FAILED)
    }

    private fun verdict(category: Category) = Classification(category, Reason.DEFAULT, confidence = 1f)
}
