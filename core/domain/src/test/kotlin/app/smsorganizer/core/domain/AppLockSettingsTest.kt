package app.smsorganizer.core.domain

import app.smsorganizer.core.model.AppLockSettings
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** **TC-LOCK-02h** (docs/07 §3.20): the values on offer, and what a value nobody offered comes to. */
class AppLockSettingsTest {
    @Test
    fun `the default is one minute and the lock is off`() {
        assertThat(AppLockSettings()).isEqualTo(AppLockSettings(enabled = false, graceSeconds = 60))
        assertThat(AppLockSettings.DEFAULT_GRACE_SECONDS).isEqualTo(60)
    }

    @Test
    fun `the offered values are every time, 30 s, 1 min, 5 min and 15 min`() {
        assertThat(AppLockSettings.GRACE_CHOICES).containsExactly(0, 30, 60, 300, 900).inOrder()
    }

    @Test
    fun `every offered value is kept as it is`() {
        for (seconds in AppLockSettings.GRACE_CHOICES) {
            assertThat(AppLockSettings(true, seconds).coerced().graceSeconds).isEqualTo(seconds)
        }
    }

    @Test
    fun `a value nobody offered becomes the default, not every time and not never`() {
        for (odd in listOf(-1, 1, 45, 61, 301, 86_400, Int.MAX_VALUE, Int.MIN_VALUE)) {
            assertThat(AppLockSettings(true, odd).coerced().graceSeconds).isEqualTo(60)
        }
    }

    @Test
    fun `coercing does not turn the lock on or off`() {
        assertThat(AppLockSettings(false, 7).coerced().enabled).isFalse()
        assertThat(AppLockSettings(true, 7).coerced().enabled).isTrue()
    }

    @Test
    fun `an unreadable file means on`() {
        assertThat(AppLockSettings.UNREADABLE.enabled).isTrue()
    }

    @Test
    fun `the line is strict, in milliseconds`() {
        val thirty = AppLockSettings(true, 30)

        assertThat(thirty.hasExpiredAfter(29_999)).isFalse()
        assertThat(thirty.hasExpiredAfter(30_000)).isFalse()
        assertThat(thirty.hasExpiredAfter(30_001)).isTrue()
    }

    @Test
    fun `the line is in seconds, whatever the value`() {
        val fifteenMinutes = AppLockSettings(true, 900)

        assertThat(fifteenMinutes.hasExpiredAfter(900_000)).isFalse()
        assertThat(fifteenMinutes.hasExpiredAfter(900_001)).isTrue()
    }
}
