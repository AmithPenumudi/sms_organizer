package app.smsorganizer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.MessageChannelId
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.notifications.MessageChannel
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.smsorganizer.feature.settings.R as SettingsR

/**
 * **TC-NOTIF-10 and TC-NOTIF-11** (FR-S12, step 2.10): the three modules that name the five
 * notification channels agree with each other.
 *
 * `:app` is the only module that may see all of them (docs/03 §1), so this is the only place the
 * agreement can be checked at all -- which is exactly why it is checked here rather than left to a
 * comment asking people to keep two lists in step.
 */
@RunWith(RobolectricTestRunner::class)
class NotificationChannelContractTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /**
     * **TC-NOTIF-10**: the Settings row says the same word as the channel in Android's own
     * settings. A user who turns "Promotional" off in this app and then goes looking for it in the
     * system's list has to find the same word, not a synonym -- and `feature:settings` cannot read
     * `core:notifications`' strings to share them, so they are duplicated and pinned here.
     */
    @Test
    fun `every Settings row label is word-for-word the channel name -- TC-NOTIF-10`() {
        for (channel in MessageChannel.entries) {
            assertThat(context.getString(settingsLabel(channel.key)))
                .isEqualTo(context.getString(channel.nameRes))
        }
    }

    @Test
    fun `every channel's Android id comes from the shared one -- TC-NOTIF-10`() {
        for (channel in MessageChannel.entries) {
            assertThat(channel.id).isEqualTo(channel.key.id)
        }
        // And the five are distinct: two channels sharing an id would silently merge in Android.
        assertThat(MessageChannel.entries.map { it.id }.toSet()).hasSize(MessageChannel.entries.size)
    }

    /**
     * **TC-NOTIF-11**: `SEND_FAILED` has no switch, and nothing in the notify path could suppress
     * it even if one were added by mistake -- the switch is consulted only for a message that has
     * *arrived*, and no arriving message maps to that channel.
     */
    @Test
    fun `send_failed is not switchable and no arriving message maps to it -- TC-NOTIF-11`() {
        assertThat(MessageChannelId.switchable).doesNotContain(MessageChannelId.SEND_FAILED)
        assertThat(MessageChannelId.switchable)
            .containsExactly(
                MessageChannelId.PERSONAL,
                MessageChannelId.OTP,
                MessageChannelId.TRANSACTIONAL,
                MessageChannelId.PROMOTIONAL,
            ).inOrder()

        for (verdict in everyVerdict()) {
            assertThat(MessageChannel.forIncoming(verdict).key).isNotEqualTo(MessageChannelId.SEND_FAILED)
        }
    }

    /**
     * The join `AppContainer` hands to `ClassifyAndNotify`: switching one channel off silences
     * exactly the verdicts that post on it and nothing else.
     */
    @Test
    fun `switching a channel off silences only that channel's verdicts -- TC-NOTIF-11`() {
        for (switchedOff in MessageChannelId.switchable) {
            for (verdict in everyVerdict()) {
                val postsOnIt = MessageChannel.forIncoming(verdict).key == switchedOff

                assertThat(channelAnnounces(verdict, setOf(switchedOff))).isEqualTo(!postsOnIt)
            }
        }
    }

    @Test
    fun `with nothing switched off every verdict is announced -- TC-NOTIF-11`() {
        for (verdict in everyVerdict()) {
            assertThat(channelAnnounces(verdict, emptySet())).isTrue()
        }
    }

    /** Every verdict an arriving message can carry: each category, with and without a code. */
    private fun everyVerdict(): List<Classification> =
        Category.entries.flatMap { category ->
            listOf(
                Classification(category, Reason.DEFAULT, confidence = 1f, otp = null),
                Classification(category, Reason.DEFAULT, confidence = 1f, otp = "123456"),
            )
        }

    private fun settingsLabel(channel: MessageChannelId): Int =
        when (channel) {
            MessageChannelId.PERSONAL -> SettingsR.string.settings_notifications_personal
            MessageChannelId.OTP -> SettingsR.string.settings_notifications_otp
            MessageChannelId.TRANSACTIONAL -> SettingsR.string.settings_notifications_transactional
            MessageChannelId.PROMOTIONAL -> SettingsR.string.settings_notifications_promotional
            MessageChannelId.SEND_FAILED -> SettingsR.string.settings_notifications_send_failed
        }
}
