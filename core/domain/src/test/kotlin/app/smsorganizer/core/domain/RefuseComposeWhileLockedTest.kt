package app.smsorganizer.core.domain

import app.smsorganizer.core.model.AppLockSettings
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeSettingsRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** TC-LOCK-07/08's rule on its own (ADR-0049): refused only when **both** the lock is on and the phone is locked. */
class RefuseComposeWhileLockedTest {
    private val settings = FakeSettingsRepository()
    private val notifier = FakeNotifier()

    private suspend fun refused(
        lockOn: Boolean,
        deviceLocked: Boolean,
        threadId: Long? = 7,
    ): Boolean {
        settings.setAppLock(AppLockSettings(enabled = lockOn))
        return RefuseComposeWhileLocked({ deviceLocked }, settings, notifier)("+919876500000", "On my way", threadId)
    }

    @Test
    fun `lock on and phone locked refuses, says so and takes the reply notification down`() =
        runTest {
            assertThat(refused(lockOn = true, deviceLocked = true)).isTrue()

            assertThat(notifier.unlockToSend).containsExactly("+919876500000" to "On my way")
            assertThat(notifier.cancelled).containsExactly(7L)
        }

    @Test
    fun `an unlocked phone sends even with the lock on`() =
        runTest {
            assertThat(refused(lockOn = true, deviceLocked = false)).isFalse()

            assertThat(notifier.unlockToSend).isEmpty()
            assertThat(notifier.cancelled).isEmpty()
        }

    @Test
    fun `without the app lock a locked phone sends, as before`() =
        runTest {
            assertThat(refused(lockOn = false, deviceLocked = true)).isFalse()

            assertThat(notifier.unlockToSend).isEmpty()
        }

    @Test
    fun `a refusal with no conversation notification cancels nothing`() =
        runTest {
            assertThat(refused(lockOn = true, deviceLocked = true, threadId = null)).isTrue()

            assertThat(notifier.cancelled).isEmpty()
        }
}
