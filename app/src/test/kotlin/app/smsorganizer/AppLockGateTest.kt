package app.smsorganizer

import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.domain.AppLock
import app.smsorganizer.core.domain.DeviceLockCapability
import app.smsorganizer.core.domain.LockCapability
import app.smsorganizer.core.model.AppLockSettings
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * **TC-LOCK-01..04** at the gate (docs/07 §3.20): what is on screen in each state, when the prompt is asked for, and
 * what each way of not being able to answer comes to. The platform prompt is a fake; what it would say is the test's.
 */
@RunWith(RobolectricTestRunner::class)
class AppLockGateTest {
    @get:Rule
    val compose = createComposeRule()

    private val lock = AppLock(now = { 0L })
    private var capability = DeviceLockCapability.AVAILABLE
    private var asked = 0
    private var answer: AuthResult? = null
    private var pending: ((AuthResult) -> Unit)? = null

    private fun show() {
        compose.setContent {
            AppLockGate(
                lock = lock,
                capability = LockCapability { capability },
                authenticator =
                    AppAuthenticator { onResult ->
                        asked++
                        val result = answer
                        if (result != null) onResult(result) else pending = onResult
                    },
            ) { Text("SECRET INBOX", modifier = Modifier.testTag("content")) }
        }
    }

    private fun hasContent() = compose.onAllNodesWithTag("content").fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `with the lock off the content is shown and nothing is ever asked -- TC-LOCK-01`() {
        lock.updateSettings(AppLockSettings())
        show()

        compose.onNodeWithTag("content").assertIsDisplayed()
        assertThat(asked).isEqualTo(0)
    }

    @Test
    fun `before the settings are read nothing of the app and no prompt -- TC-LOCK-01`() {
        show()

        assertThat(hasContent()).isFalse()
        compose.onNodeWithTag(LockGateTestTags.LOCKED).assertDoesNotExist()
        assertThat(asked).isEqualTo(0)
    }

    @Test
    fun `locked, the content is not in the composition at all, and the prompt is asked for once -- TC-LOCK-04c`() {
        lock.updateSettings(AppLockSettings(enabled = true))
        show()

        compose.onNodeWithTag(LockGateTestTags.LOCKED).assertIsDisplayed()
        assertThat(hasContent()).isFalse()
        assertThat(compose.onAllNodes(hasText("SECRET INBOX")).fetchSemanticsNodes()).isEmpty()
        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun `answering the prompt opens the app`() {
        lock.updateSettings(AppLockSettings(enabled = true))
        show()

        pending!!(AuthResult.SUCCEEDED)
        compose.waitForIdle()

        assertThat(hasContent()).isTrue()
    }

    @Test
    fun `a prompt that ends without an answer leaves the app locked, and the button asks again -- TC-LOCK-02`() {
        lock.updateSettings(AppLockSettings(enabled = true))
        show()

        pending!!(AuthResult.NOT_UNLOCKED)
        compose.waitForIdle()
        assertThat(hasContent()).isFalse()

        compose.onNodeWithTag(LockGateTestTags.UNLOCK).performClick()
        compose.waitForIdle()
        assertThat(asked).isEqualTo(2)
    }

    @Test
    fun `no screen lock set means closed, no prompt, and it names the remedy -- TC-LOCK-03`() {
        capability = DeviceLockCapability.NEEDS_SCREEN_LOCK
        lock.updateSettings(AppLockSettings(enabled = true))
        show()

        compose.onNodeWithTag(LockGateTestTags.NEEDS_SCREEN_LOCK).assertIsDisplayed()
        compose
            .onNodeWithTag(
                LockGateTestTags.NEEDS_SCREEN_LOCK,
            ).assertTextContains("Set a screen lock in Android's settings", substring = true)
        assertThat(hasContent()).isFalse()
        assertThat(asked).isEqualTo(0)
    }

    /** A lockout message that invites data loss is worse than the lockout (the coordinator's ruling, docs/04 §4). */
    @Test
    fun `the lockout message never suggests clearing the app's data`() {
        val strings =
            androidx.test.core.app.ApplicationProvider
                .getApplicationContext<android.app.Application>()
                .resources
        val text =
            listOf(
                strings.getString(R.string.lock_needs_screen_lock),
                strings.getString(R.string.lock_unavailable),
                strings.getString(R.string.lock_title),
            ).joinToString(" ").lowercase()
        for (word in listOf("clear", "data", "storage", "reinstall", "uninstall", "reset", "wipe")) {
            assertThat(text).doesNotContain(word)
        }
    }

    @Test
    fun `a screen lock set meanwhile is picked up by try again -- TC-LOCK-03`() {
        capability = DeviceLockCapability.NEEDS_SCREEN_LOCK
        lock.updateSettings(AppLockSettings(enabled = true))
        show()
        assertThat(asked).isEqualTo(0)

        capability = DeviceLockCapability.AVAILABLE
        compose.onNodeWithTag(LockGateTestTags.RETRY).performClick()
        compose.waitForIdle()

        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun `a platform that cannot say stays closed and says so, without a prompt`() {
        capability = DeviceLockCapability.UNAVAILABLE
        lock.updateSettings(AppLockSettings(enabled = true))
        show()

        compose.onNodeWithTag(LockGateTestTags.UNAVAILABLE).assertIsDisplayed()
        assertThat(hasContent()).isFalse()
        assertThat(asked).isEqualTo(0)
    }
}
