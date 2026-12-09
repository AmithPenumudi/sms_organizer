package app.smsorganizer.core.designsystem

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

/**
 * Puts [text] on the clipboard, marked sensitive where it is (TC-FWD-02,
 * step 1.7a).
 *
 * Here rather than in either screen for the reason [components.simLabel] is
 * here: two screens copy a message's words -- a bubble's Copy from step 1.7a and
 * the OTP chip's own button in 2.3 (TC-OTPUI-01) -- a feature may not import
 * another feature (docs/03 §1), and the flag below is the kind of thing that
 * gets set in one copy of this code and forgotten in the other.
 *
 * **Exactly [text], and nothing with it.** No sender, no timestamp, no trailing
 * newline: what the user asked for is the message, and a pasted "From
 * +919876500000 at 12:15 -- ..." is both wrong and a phone number pasted into
 * whatever they were typing in.
 *
 * **The clip's label is null on purpose.** It is the only other string a clip
 * carries, some paste UIs show it, and the only labels worth having here --
 * "Message from ..." -- would put an address on screen for the sake of a caption
 * (NFR-1).
 *
 * @param isSensitive whether the clipboard should hide the text until the user
 *   asks to see it. Decided by `holdsOneTimeCode` in `core:domain`, never here:
 *   this module may not see the classifier, and the question is not a UI
 *   question.
 */
fun copyToClipboard(
    context: Context,
    text: String,
    isSensitive: Boolean,
) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(null, text)

    // `EXTRA_IS_SENSITIVE` is API 33 and this app's minSdk is 26 (NFR-6), so the
    // guard is the feature on two thirds of the phones it will run on rather
    // than defensiveness. Older versions get the body on the clipboard and no
    // flag: there is no equivalent to fall back to, and refusing to copy would
    // take the feature away from the user to protect them from their own paste.
    //
    // What the flag does and does not do is worth being honest about: Android
    // documents it as a rendering hint asking the clipboard UI to redact the
    // text until it is pasted. It adds no security of its own, and what it
    // stops is the preview toast and the clipboard history showing somebody's
    // bank OTP to whoever is looking at the screen.
    if (isSensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras =
            PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }

    clipboard.setPrimaryClip(clip)
}
