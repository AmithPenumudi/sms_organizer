package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.OtpExtractor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/**
 * Whether one-time codes are to be masked right now (FR-S11, step 2.3b): a call is
 * in progress **and** the user has switched it on. Either alone is "no".
 *
 * One definition for every place that asks -- the screens that draw a code and the
 * notification that would offer to copy it -- so that "masked" cannot mean one
 * thing in the chip and another in the shade.
 */
class OtpMasking(
    private val callState: CallStateRepository,
    private val settings: SettingsRepository,
) {
    /** The answer now and each change, for the screens. */
    val active: Flow<Boolean> =
        combine(callState.inCall, settings.maskOtpDuringCall) { inCall, enabled -> inCall && enabled }
            .distinctUntilChanged()

    /**
     * The answer **now**, read fresh -- for a notification that arrives with no screen
     * open and for a button tapped in the shade. A fresh read of the audio mode, not
     * a remembered one: below Android 12 nothing else would have updated it.
     */
    suspend fun isActive(): Boolean = active.first()
}

/**
 * [body] with every occurrence of its one-time code hidden (FR-S11), or unchanged
 * if it holds none. The same extractor `holdsOneTimeCode` uses, so what is hidden is
 * exactly what the Copy OTP chip would offer.
 */
fun maskOneTimeCode(body: String): String {
    val code = OtpExtractor.extract(body) ?: return body
    return body.replace(code, MASK)
}

/** What stands in for a hidden code. A fixed length: how many digits it had is not a hint. */
const val MASK = "\u2022\u2022\u2022\u2022\u2022\u2022"
