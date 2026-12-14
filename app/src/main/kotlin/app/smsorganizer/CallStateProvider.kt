package app.smsorganizer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.designsystem.LocalCallInProgress
import app.smsorganizer.core.domain.CallStateRepository

/**
 * Hands every screen below it whether a call is in progress (FR-S10, step 2.3b), so
 * that the warning appears on any of them without five ViewModels asking the same
 * question. Collected only while the app is on screen (`WhileSubscribed` semantics
 * of `collectAsStateWithLifecycle`): nothing listens to the audio mode in the
 * background.
 */
@Composable
internal fun CallStateProvider(
    callState: CallStateRepository,
    content: @Composable () -> Unit,
) {
    val inCall by callState.inCall.collectAsStateWithLifecycle(initialValue = false)

    CompositionLocalProvider(LocalCallInProgress provides inCall, content = content)
}
