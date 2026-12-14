package app.smsorganizer.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * Whether the phone is in a call, for the warning that no genuine bank, delivery
 * service or company asks for a one-time code on one (FR-S10, step 2.3b).
 *
 * **"In a call" is the audio mode** (`MODE_IN_CALL` or `MODE_IN_COMMUNICATION`),
 * which needs no permission and is true of an app-based call as well as a
 * cellular one -- where much of this fraud actually happens. The app knows a call
 * is in progress, not who is calling or whether they are a fraud: what the user is
 * shown is advice and never an accusation (`docs/06` §2.3).
 *
 * **No polling (NFR-5).** From Android 12 the platform tells us when the mode
 * changes. Below that it does not, so the mode is re-read on [refresh], which the
 * activity calls on resume and on the user's own interaction with the screen.
 */
interface CallStateRepository {
    /**
     * True while a call is in progress; the current answer on collection, then each change.
     * Never fails: a mode that cannot be read is "no call", which shows no warning.
     */
    val inCall: Flow<Boolean>

    /**
     * Re-reads the mode now. For platforms that cannot say when it changes
     * (below API 31) and harmless on the ones that can.
     */
    fun refresh()
}
