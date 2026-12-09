package app.smsorganizer.core.designsystem

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * [copyToClipboard], against a real `ClipboardManager` (TC-FWD-02, step 1.7a).
 *
 * Here and not only through the screen that calls it, for the reason step 1.6a
 * wrote down about its cursor caps: **a guard applied at one layer is invisible
 * from above when an outer layer repeats it.** The screen's own test can see
 * that an OTP message is flagged and a plain one is not, because it runs at one
 * API level; whether the version check below exists at all is only visible from
 * a test that chooses the level it runs at, which is what `@Config` does here.
 *
 * Every body is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 36])
class SensitiveClipboardTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private val clipboard: ClipboardManager
        get() = context.getSystemService(ClipboardManager::class.java)

    @Test
    fun `the clipboard holds exactly the text it was given`() {
        copyToClipboard(context, text = "Dinner at 7?", isSensitive = false)

        // Exactly, not "contains": the whole of TC-FWD-02's first half is that
        // nothing is added -- no sender in front, no time after, no trailing
        // newline.
        assertThat(
            clipboard.primaryClip
                ?.getItemAt(0)
                ?.text
                .toString(),
        ).isEqualTo("Dinner at 7?")
        assertThat(clipboard.primaryClip?.itemCount).isEqualTo(1)
    }

    /**
     * The label is the other string a clip carries and some paste UIs show it.
     * The only labels worth having would name the sender, which is an address on
     * screen for the sake of a caption (NFR-1).
     */
    @Test
    fun `the clip carries no label of its own`() {
        copyToClipboard(context, text = "Dinner at 7?", isSensitive = false)

        assertThat(
            clipboard.primaryClip
                ?.description
                ?.label
                .isNullOrEmpty(),
        ).isTrue()
    }

    @Test
    @Config(sdk = [33, 36])
    fun `a sensitive copy is flagged so the clipboard hides it`() {
        copyToClipboard(context, text = "482913", isSensitive = true)

        val extras = clipboard.primaryClip?.description?.extras
        assertThat(extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE)).isTrue()
    }

    @Test
    @Config(sdk = [33, 36])
    fun `an ordinary copy is not flagged`() {
        copyToClipboard(context, text = "Dinner at 7?", isSensitive = false)

        val extras = clipboard.primaryClip?.description?.extras
        // Null or false, not "whatever was there last": a flag left on from a
        // previous copy would hide the next message the user pasted.
        assertThat(extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) ?: false).isFalse()
    }

    /**
     * The guard itself. `EXTRA_IS_SENSITIVE` is API 33 and this app's minSdk is
     * 26 (NFR-6), so on most of the phones this will run on there is nothing to
     * set -- and what must still happen is the copy. Deleting the version check
     * would throw here rather than on a user's phone.
     */
    @Test
    @Config(sdk = [26, 32])
    fun `an Android too old for the flag still gets the text`() {
        copyToClipboard(context, text = "482913", isSensitive = true)

        assertThat(
            clipboard.primaryClip
                ?.getItemAt(0)
                ?.text
                .toString(),
        ).isEqualTo("482913")
        assertThat(clipboard.primaryClip?.description?.extras).isNull()
    }
}
