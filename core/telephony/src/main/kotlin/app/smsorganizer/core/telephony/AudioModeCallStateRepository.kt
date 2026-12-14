package app.smsorganizer.core.telephony

import android.media.AudioManager
import android.os.Build
import app.smsorganizer.core.domain.CallStateRepository
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * [CallStateRepository] over `AudioManager.getMode()` (FR-S10, step 2.3b).
 *
 * **Nothing here asks for a permission, and nothing here touches
 * `TelephonyManager`**: the audio mode is readable by anyone, and it is true for
 * an app-based call (`MODE_IN_COMMUNICATION`) as well as a cellular one
 * (`MODE_IN_CALL`), where `TelephonyCallback` needs `READ_PHONE_STATE` and sees
 * cellular calls only (`docs/06` §2.3). `TC-CALL-06` asserts the second half by
 * recording which system services the class asks for.
 *
 * **No polling (NFR-5).** From API 31 `OnModeChangedListener` pushes every change.
 * Below it nothing does, so the mode is re-read on [refresh] -- resume, and the
 * user touching the screen, which are the "user action" NFR-5 allows. Failing that
 * way is deliberate: a banner that lingers a few seconds after a call ends
 * over-warns, where one missing during a call would expose someone.
 *
 * @param audio the `AudioManager`, or null when the phone has none, which reads as "no call".
 * @param modeOf how the mode is read; a seam for the one failure a test cannot otherwise produce
 *   (`AudioManager` cannot be subclassed outside its package).
 */
class AudioModeCallStateRepository internal constructor(
    private val audio: AudioManager?,
    private val modeOf: (AudioManager) -> Int,
) : CallStateRepository {
    constructor(audio: AudioManager?) : this(audio, AudioManager::getMode)

    private val refreshes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override val inCall: Flow<Boolean> =
        callbackFlow {
            trySend(read())
            val rereads = launch { refreshes.collect { trySend(read()) } }

            val listener =
                if (audio != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    AudioManager.OnModeChangedListener { mode -> trySend(isCall(mode)) }.also {
                        audio.addOnModeChangedListener(Runnable::run, it)
                    }
                } else {
                    null
                }

            awaitClose {
                // The listener exists only from API 31, and lint cannot see that from here.
                if (Build.VERSION.SDK_INT >=
                    Build.VERSION_CODES.S
                ) {
                    listener?.let { audio?.removeOnModeChangedListener(it) }
                }
                rereads.cancel()
            }
        }.distinctUntilChanged()

    override fun refresh() {
        refreshes.tryEmit(Unit)
    }

    /** `getMode()` can throw on a phone whose audio service is dying; that is "no call", not a crash. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun read(): Boolean =
        try {
            audio?.let { isCall(modeOf(it)) } ?: false
        } catch (failure: RuntimeException) {
            false
        }

    private fun isCall(mode: Int) = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
}
