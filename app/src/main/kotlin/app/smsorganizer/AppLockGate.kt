package app.smsorganizer

import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.domain.AppLock
import app.smsorganizer.core.domain.DeviceLockCapability
import app.smsorganizer.core.domain.LockCapability
import app.smsorganizer.core.domain.LockState

/**
 * FR-P1 (ADR-0027): **the one place the lock is consulted**, in front of every screen the activity draws.
 *
 * While the app is not open this draws nothing of the app at all -- `content` is not in the composition, so
 * no screen is composed and no ViewModel starts, which is a stronger claim than a cover drawn over screens that
 * are still running underneath (TC-LOCK-04c). Before the settings are read ([LockState.UNKNOWN]) it draws a blank:
 * the first frame must not flash the inbox at a phone that has the lock on.
 *
 * A pending notification tap or shared text lives in the activity, outside `content`, so it survives this and
 * opens after the unlock (TC-LOCK-02j). What does not survive is where the user was *inside* the app: the
 * navigation state is part of `content`, so after an unlock it starts at the inbox. That is a cost and not an
 * accident (docs/07 §7, row 2.8-c).
 */
@Composable
internal fun AppLockGate(
    lock: AppLock,
    capability: LockCapability,
    authenticator: AppAuthenticator,
    content: @Composable () -> Unit,
) {
    val state by lock.state.collectAsStateWithLifecycle()
    when (state) {
        LockState.OPEN -> content()
        LockState.UNKNOWN -> Box(Modifier.fillMaxSize())
        LockState.LOCKED -> LockedScreen(capability, authenticator, onUnlocked = lock::unlock)
    }
}

/**
 * What the user sees while locked. With a way to answer, it asks at once and keeps a button for when the prompt was
 * dismissed. Without one (no screen lock, or the platform cannot say) it stays closed and says exactly what to do:
 * set a screen lock in Android's settings. **It never suggests clearing the app's data**, which would take the
 * user's labels, overrides, pins and scheduled messages with it (docs/04 §4).
 */
@Composable
private fun LockedScreen(
    capability: LockCapability,
    authenticator: AppAuthenticator,
    onUnlocked: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    val available = remember(attempt) { capability.check() }

    LaunchedEffect(attempt, available) {
        if (available == DeviceLockCapability.AVAILABLE) {
            authenticator.authenticate { result -> if (result == AuthResult.SUCCEEDED) onUnlocked() }
        }
    }

    Surface(modifier = Modifier.fillMaxSize().testTag(LockGateTestTags.LOCKED)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.headlineSmall)
            when (available) {
                DeviceLockCapability.AVAILABLE -> {
                    Button(onClick = { attempt++ }, modifier = Modifier.testTag(LockGateTestTags.UNLOCK)) {
                        Text(stringResource(R.string.lock_unlock))
                    }
                }

                DeviceLockCapability.NEEDS_SCREEN_LOCK -> {
                    Text(
                        stringResource(R.string.lock_needs_screen_lock),
                        modifier = Modifier.testTag(LockGateTestTags.NEEDS_SCREEN_LOCK),
                    )
                    Button(onClick = { attempt++ }, modifier = Modifier.testTag(LockGateTestTags.RETRY)) {
                        Text(stringResource(R.string.lock_try_again))
                    }
                }

                DeviceLockCapability.UNAVAILABLE -> {
                    Text(
                        stringResource(R.string.lock_unavailable),
                        modifier = Modifier.testTag(LockGateTestTags.UNAVAILABLE),
                    )
                    Button(onClick = { attempt++ }, modifier = Modifier.testTag(LockGateTestTags.RETRY)) {
                        Text(stringResource(R.string.lock_try_again))
                    }
                }
            }
        }
    }
}

/**
 * Keeps the recent-apps preview and screenshots from showing the app (TC-LOCK-04). Set whenever the lock is **on**,
 * not only while it is locked: the preview is taken as the app leaves, before any grace period has run out.
 */
internal fun Window.keepSecure(secure: Boolean) {
    if (secure) {
        addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    } else {
        clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

/** The clock the lock is given: monotonic, so changing the phone's date can neither lock nor open it. */
internal fun monotonicNowMillis(): Long = android.os.SystemClock.elapsedRealtime()
