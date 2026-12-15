package app.smsorganizer.core.domain

import app.smsorganizer.core.model.AppLockSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Whether the screens are open (FR-P1). [UNKNOWN] is before the settings have been read, and shows nothing. */
enum class LockState { UNKNOWN, LOCKED, OPEN }

/**
 * The app lock's state machine (FR-P1, ADR-0027). Pure: [now] is a **monotonic** clock handed in,
 * so a test sets the time and asks, and nobody changes the lock by changing the phone's clock.
 *
 * **Held in memory and nowhere else.** A new process starts [LockState.UNKNOWN] and becomes
 * [LockState.LOCKED] as soon as the settings say the lock is on, so a process that dies fails
 * closed; the price is one prompt for someone who comes back inside the grace period to a process
 * Android has killed in the meantime.
 *
 * **Nothing that runs without a screen may consult this**: receiving, notifying, scheduled sends,
 * auto-clean and import/export never see it (TC-LOCK-05, ADR-0027). It lives behind the one place
 * that draws screens.
 */
class AppLock(
    private val now: () -> Long,
) {
    private val mutableState = MutableStateFlow(LockState.UNKNOWN)
    val state: StateFlow<LockState> get() = mutableState

    private var settings: AppLockSettings? = null
    private var backgroundedAt: Long? = null

    /**
     * The settings as they now are. Off opens everything. On leaves an open app open -- turning the
     * lock on must not throw the user out of the screen they are standing on -- and locks one that
     * has not been opened yet, which is a cold start.
     */
    fun updateSettings(next: AppLockSettings) {
        settings = next
        if (!next.enabled) {
            mutableState.value = LockState.OPEN
        } else if (mutableState.value == LockState.UNKNOWN) {
            mutableState.value = LockState.LOCKED
        }
    }

    /** The app went out of sight. Only the **first** departure is timed, so a second does not extend the grace. */
    fun onBackgrounded() {
        if (mutableState.value == LockState.OPEN && backgroundedAt == null) backgroundedAt = now()
    }

    /** The app came back. Locks if it was away for longer than the grace period. */
    fun onForegrounded() {
        val away = backgroundedAt ?: return
        backgroundedAt = null
        val current = settings ?: return
        if (current.enabled && mutableState.value == LockState.OPEN && current.hasExpiredAfter(now() - away)) {
            mutableState.value = LockState.LOCKED
        }
    }

    /**
     * The user authenticated. Only a locked app is opened, and **nothing else is touched**: in particular not the time
     * the
     * app was left. A callback that arrives late, after the user has already gone again, must not forgive that absence
     * (a lock that was open and has been left is timed from the leaving, whatever else calls this).
     */
    fun unlock() {
        if (mutableState.value == LockState.LOCKED) mutableState.value = LockState.OPEN
    }
}

/**
 * Whether the phone can ask the user to prove who they are (FR-P1, TC-LOCK-03). Answered by the
 * platform in `:app`; the features see only this.
 */
enum class DeviceLockCapability {
    /** A biometric or a screen lock is set. */
    AVAILABLE,

    /** No screen lock: nothing could be answered, so the lock cannot be turned on, and one already on stays closed. */
    NEEDS_SCREEN_LOCK,

    /** The platform cannot say right now (hardware busy, security update pending). Closed, and retryable. */
    UNAVAILABLE,
}

/** Reads the capability at the moment it is asked, never cached. */
fun interface LockCapability {
    fun check(): DeviceLockCapability
}
