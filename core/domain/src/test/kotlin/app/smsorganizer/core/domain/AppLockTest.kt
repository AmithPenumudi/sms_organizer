package app.smsorganizer.core.domain

import app.smsorganizer.core.model.AppLockSettings
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * **TC-LOCK-02, TC-LOCK-01** (docs/07 §3.20): the state machine, on a clock the test sets. No test sleeps.
 *
 * The mutants this was written against are listed in docs/07 beside the claims (M1-M12).
 */
class AppLockTest {
    private var clock = 1_000_000L
    private val lock = AppLock(now = { clock })

    private fun enabled(grace: Int = 60) = AppLockSettings(enabled = true, graceSeconds = grace)

    /** Opens the app the way a user does: cold start, settings arrive, unlock. */
    private fun openWith(settings: AppLockSettings) {
        lock.updateSettings(settings)
        lock.unlock()
    }

    private fun awayFor(
        seconds: Long,
        millis: Long = 0,
    ) {
        lock.onBackgrounded()
        clock += seconds * 1000 + millis
        lock.onForegrounded()
    }

    // ---- TC-LOCK-01: off by default ----

    @Test
    fun `a fresh install is not locked and the default is off`() {
        assertThat(AppLockSettings().enabled).isFalse()

        lock.updateSettings(AppLockSettings())

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    @Test
    fun `with the lock off no absence, however long, ever locks`() {
        lock.updateSettings(AppLockSettings(enabled = false, graceSeconds = 0))

        awayFor(seconds = 100_000)

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    @Test
    fun `before the settings are read nothing is open`() {
        assertThat(lock.state.value).isEqualTo(LockState.UNKNOWN)
    }

    // ---- TC-LOCK-02: the grace period, both sides of the line ----

    @Test
    fun `cold start with the lock on is locked`() {
        lock.updateSettings(enabled())

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `away for less than the grace period stays open`() {
        openWith(enabled(grace = 30))

        awayFor(seconds = 29)

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    @Test
    fun `away for exactly the grace period stays open`() {
        openWith(enabled(grace = 30))

        awayFor(seconds = 30)

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    @Test
    fun `away for one millisecond past the grace period locks`() {
        openWith(enabled(grace = 30))

        awayFor(seconds = 30, millis = 1)

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `away for longer than the grace period locks`() {
        openWith(enabled(grace = 30))

        awayFor(seconds = 31)

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `the default sixty seconds is the line, both sides`() {
        openWith(enabled(grace = 60))
        awayFor(seconds = 59)
        assertThat(lock.state.value).isEqualTo(LockState.OPEN)

        awayFor(seconds = 61)
        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `every time locks on any absence, even one too short to measure`() {
        openWith(enabled(grace = 0))

        awayFor(seconds = 0)

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `every time locks after one second as well`() {
        openWith(enabled(grace = 0))

        awayFor(seconds = 1)

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `a grace period above zero does not lock on an absence of zero`() {
        openWith(enabled(grace = 30))

        awayFor(seconds = 0)

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    @Test
    fun `being away is measured from leaving, not from coming back`() {
        openWith(enabled(grace = 30))
        lock.onBackgrounded()
        clock += 20_000
        // Nothing happens while away: the check is on return, against the time of leaving.
        clock += 20_000

        lock.onForegrounded()

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `leaving a second time before coming back does not extend the grace period`() {
        openWith(enabled(grace = 30))
        lock.onBackgrounded()
        clock += 20_000
        lock.onBackgrounded()
        clock += 20_000

        lock.onForegrounded()

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `leaving while locked does not start a grace period that could open it`() {
        lock.updateSettings(enabled(grace = 30))
        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)

        awayFor(seconds = 1)

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `unlocking starts the next grace period afresh`() {
        openWith(enabled(grace = 30))
        awayFor(seconds = 31)
        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
        clock += 100_000
        lock.unlock()

        awayFor(seconds = 29)

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    /** M7: a late or duplicate answer from the prompt must not erase the time the app was left. */
    @Test
    fun `an unlock that arrives after leaving does not forgive the absence`() {
        openWith(enabled(grace = 30))
        lock.onBackgrounded()
        clock += 31_000

        lock.unlock() // a second callback from the prompt, arriving late
        lock.onForegrounded()

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `an absence that was cut short is not counted again at the next return`() {
        openWith(enabled(grace = 30))
        awayFor(seconds = 10)
        clock += 500_000

        lock.onForegrounded()

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    @Test
    fun `coming back without having gone does nothing`() {
        openWith(enabled(grace = 0))

        lock.onForegrounded()

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    // ---- settings changes while running ----

    @Test
    fun `turning the lock on does not throw the user out of the screen they are on`() {
        lock.updateSettings(AppLockSettings())
        assertThat(lock.state.value).isEqualTo(LockState.OPEN)

        lock.updateSettings(enabled())

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    @Test
    fun `a lock turned on mid-session then starts counting from the next departure`() {
        lock.updateSettings(AppLockSettings())
        lock.updateSettings(enabled(grace = 30))

        awayFor(seconds = 31)

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `turning the lock off opens a locked app`() {
        lock.updateSettings(enabled())
        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)

        lock.updateSettings(AppLockSettings())

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    @Test
    fun `a new grace period applies to the next absence`() {
        openWith(enabled(grace = 900))
        lock.updateSettings(enabled(grace = 30))

        awayFor(seconds = 31)

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    @Test
    fun `unlocking an app that is not locked changes nothing`() {
        lock.updateSettings(AppLockSettings())

        lock.unlock()

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    @Test
    fun `unlocking before the settings are known does not open anything`() {
        lock.unlock()

        assertThat(lock.state.value).isEqualTo(LockState.UNKNOWN)
    }
}
