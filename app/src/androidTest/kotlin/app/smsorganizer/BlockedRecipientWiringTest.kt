package app.smsorganizer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.core.domain.BlockResult
import app.smsorganizer.core.domain.RecipientBlockedException
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Step 2.19, ADR-0047, **through the real composition root** (TC-BLK-04..08): the guards are only worth what they are
 * wired to. Every JVM test of this rule builds its own `SendMessage`, `ScheduleMessage` and `BlockSender` with a fake
 * guard or a fake store, so a door left unwired in `AppContainer` (a `RecipientGuard { true }` copied from a test, say)
 * would pass all of them. This asks the **container** for them, over the **real** Room block list and the real
 * scheduled store (the real Keystore, which Robolectric does not have), so it can only run where the app really runs.
 *
 * Synthetic numbers only. Refused sends never reach the provider, so no role is needed.
 */
@RunWith(AndroidJUnit4::class)
class BlockedRecipientWiringTest {
    private val container get() =
        (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as SmsOrganizerApp).container

    @Test
    fun theContainersSendAndScheduleRefuseABlockedContact() =
        runBlocking {
            assertThat(container.blockSender(BLOCKED)).isEqualTo(BlockResult.Blocked)

            val send = runCatching { container.sendMessage(BLOCKED, "hello", -1) }
            val schedule = runCatching { container.scheduleMessage.schedule(BLOCKED, "hello", -1, FAR_FUTURE) }

            assertThat(send.exceptionOrNull()).isInstanceOf(RecipientBlockedException::class.java)
            assertThat(schedule.exceptionOrNull()).isInstanceOf(RecipientBlockedException::class.java)
            container.unblockSenders(
                listOf(
                    app.smsorganizer.core.classifier.SenderParser
                        .blockKey(BLOCKED),
                ),
            )
        }

    @Test
    fun theContainersBlockRefusesWhileAMessageIsScheduledAndAllowsItOnceCancelled() =
        runBlocking {
            val id = container.scheduleMessage.schedule(OTHER, "hello", -1, FAR_FUTURE)!!

            assertThat(container.blockSender(OTHER)).isEqualTo(BlockResult.RefusedPending)

            assertThat(container.scheduleMessage.cancel(id)).isTrue()
            assertThat(container.blockSender(OTHER)).isEqualTo(BlockResult.Blocked)
            container.unblockSenders(
                listOf(
                    app.smsorganizer.core.classifier.SenderParser
                        .blockKey(OTHER),
                ),
            )
        }

    private companion object {
        const val BLOCKED = "+919876500010"
        const val OTHER = "+919876500011"
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
