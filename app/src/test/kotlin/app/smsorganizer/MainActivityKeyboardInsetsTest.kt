package app.smsorganizer

import android.app.role.RoleManager
import android.graphics.Insets
import android.os.Process
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.feature.compose.ComposeTestTags
import app.smsorganizer.feature.inbox.InboxTestTags
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowRoleManager

/**
 * The keyboard resizes the app; it does not pan it. Panned, the title bar, Back and every message of a short thread
 * left the screen. Two halves, one per generation of Android: `adjustResize` is all that is needed before 15, and from
 * 15 (edge-to-edge) the keyboard arrives as an inset the app has to pad by.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityKeyboardInsetsTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<SmsOrganizerApp>()

    @Before
    fun initialiseWorkManager() {
        runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
    }

    // Deprecated for new window code, but still what the manifest's `adjustResize` is read back as.
    @Suppress("DEPRECATION")
    @Test
    fun `the activity asks to be resized for the keyboard`() {
        val info = app.packageManager.getActivityInfo(compose.activity.componentName, 0)

        assertThat(info.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST)
            .isEqualTo(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    @Test
    fun `a keyboard inset lifts the composer and leaves the top bar where it was`() {
        openNewMessage()
        val back = compose.onNodeWithTag(ComposeTestTags.BACK)
        val send = compose.onNodeWithTag(ComposerTestTags.SEND)
        val backBefore = back.fetchSemanticsNode().boundsInRoot
        val sendBefore = send.fetchSemanticsNode().boundsInRoot

        showKeyboard(KEYBOARD_PX)

        assertThat(back.fetchSemanticsNode().boundsInRoot).isEqualTo(backBefore)
        // Up by exactly the keyboard: padded once, not twice.
        assertThat(send.fetchSemanticsNode().boundsInRoot.bottom).isEqualTo(sendBefore.bottom - KEYBOARD_PX)
    }

    private fun openNewMessage() {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, app.packageName, Process.myUserHandle())
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(InboxTestTags.COMPOSE).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(InboxTestTags.COMPOSE).performClick()
        compose.onNodeWithTag(ComposeTestTags.RECIPIENT).assertExists()
    }

    /** Hands the composition the inset an edge-to-edge window gets when the keyboard opens. */
    private fun showKeyboard(height: Int) {
        compose.runOnUiThread {
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            val composeView: View = content.getChildAt(0)
            composeView.dispatchApplyWindowInsets(
                WindowInsets
                    .Builder()
                    .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, height))
                    .setVisible(WindowInsets.Type.ime(), true)
                    .build(),
            )
        }
        compose.waitForIdle()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val KEYBOARD_PX = 200
    }
}
