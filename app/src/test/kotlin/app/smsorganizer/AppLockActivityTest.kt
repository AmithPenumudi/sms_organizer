package app.smsorganizer

import android.os.Looper
import android.view.WindowManager
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.LockState
import app.smsorganizer.core.model.AppLockSettings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * **TC-LOCK-02 and TC-LOCK-04** through the real activity and the real container (docs/07 §3.20): the joins no lower
 * test
 * crosses -- that the activity feeds the lock its settings, that leaving and coming back reach the lock, that a
 * rotation is not
 * leaving, and that `FLAG_SECURE` follows the setting live. The settings go through the real DataStore, in
 * Robolectric's
 * own directory, so "turned on in Settings" is the same write the Settings screen makes.
 */
@RunWith(RobolectricTestRunner::class)
class AppLockActivityTest {
    private val app get() = ApplicationProvider.getApplicationContext<SmsOrganizerApp>()
    private val lock get() = app.container.appLock

    private fun store(settings: AppLockSettings) = runBlocking { app.container.settingsRepository.setAppLock(settings) }

    /** Lets the DataStore's own thread and the main looper run until [condition] holds. */
    private fun await(
        what: String,
        condition: () -> Boolean,
    ) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("never became true: $what")
    }

    private fun open(): ActivityScenario<MainActivity> = ActivityScenario.launch(MainActivity::class.java)

    private fun ActivityScenario<MainActivity>.secure(): Boolean {
        var flags = 0
        onActivity { flags = it.window.attributes.flags }
        return flags and WindowManager.LayoutParams.FLAG_SECURE != 0
    }

    /** The app goes out of sight: onPause, onStop. */
    private fun leave(scenario: ActivityScenario<MainActivity>) {
        scenario.moveToState(Lifecycle.State.CREATED)
    }

    private fun back(scenario: ActivityScenario<MainActivity>) {
        scenario.moveToState(Lifecycle.State.RESUMED)
    }

    // ---- TC-LOCK-04: FLAG_SECURE ----

    @Test
    fun `the window is secure while the lock is on -- TC-LOCK-04a`() {
        store(AppLockSettings(enabled = true))
        val scenario = open()

        await("settings read") { lock.state.value != LockState.UNKNOWN }

        assertThat(scenario.secure()).isTrue()
    }

    @Test
    fun `the window is not secure while the lock is off, so screenshots work for everyone else -- TC-LOCK-04a`() {
        val scenario = open()

        await("settings read") { lock.state.value != LockState.UNKNOWN }

        assertThat(scenario.secure()).isFalse()
    }

    @Test
    fun `turning the lock off clears it, live -- TC-LOCK-04b`() {
        store(AppLockSettings(enabled = true))
        val scenario = open()
        await("secure") { scenario.secure() }

        store(AppLockSettings(enabled = false))

        await("secure cleared") { !scenario.secure() }
    }

    @Test
    fun `turning the lock on sets it, live -- TC-LOCK-04b`() {
        val scenario = open()
        await("settings read") { lock.state.value == LockState.OPEN }
        await("insecure") { !scenario.secure() }

        store(AppLockSettings(enabled = true))

        await("secure set") { scenario.secure() }
    }

    // ---- TC-LOCK-02: the lifecycle reaches the lock ----

    @Test
    fun `a cold start with the lock on is locked -- TC-LOCK-02e`() {
        store(AppLockSettings(enabled = true))
        open()

        await("locked") { lock.state.value == LockState.LOCKED }
    }

    @Test
    fun `with the lock off the app stays open however long it is away -- TC-LOCK-01`() {
        val scenario = open()
        await("open") { lock.state.value == LockState.OPEN }

        leave(scenario)
        ShadowSystemClock.advanceBy(Duration.ofHours(5))
        back(scenario)

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    @Test
    fun `away for less than the grace period, coming back is open and for longer it is locked -- TC-LOCK-02`() {
        store(AppLockSettings(enabled = true, graceSeconds = 30))
        val scenario = open()
        await("locked") { lock.state.value == LockState.LOCKED }
        lock.unlock()

        leave(scenario)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(29))
        back(scenario)
        assertThat(lock.state.value).isEqualTo(LockState.OPEN)

        leave(scenario)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        back(scenario)
        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }

    /** A rotation stops and restarts the activity and is not the user leaving. */
    @Test
    fun `turning the phone over is not leaving, even with every time chosen -- TC-LOCK-02d`() {
        store(AppLockSettings(enabled = true, graceSeconds = 0))
        val scenario = open()
        await("locked") { lock.state.value == LockState.LOCKED }
        lock.unlock()

        scenario.recreate()

        assertThat(lock.state.value).isEqualTo(LockState.OPEN)
    }

    @Test
    fun `with every time chosen, leaving does lock -- TC-LOCK-02d`() {
        store(AppLockSettings(enabled = true, graceSeconds = 0))
        val scenario = open()
        await("locked") { lock.state.value == LockState.LOCKED }
        lock.unlock()

        leave(scenario)
        back(scenario)

        assertThat(lock.state.value).isEqualTo(LockState.LOCKED)
    }
}
