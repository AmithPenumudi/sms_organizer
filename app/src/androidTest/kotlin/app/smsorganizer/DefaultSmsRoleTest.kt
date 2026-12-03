package app.smsorganizer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.feature.onboarding.OnboardingTestTags
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TC-ROLE-02 and TC-ROLE-03 (docs/07 §3.5): read-only mode follows the real SMS
 * role, granted and revoked for real (FR-M1, FR-M13).
 *
 * These cannot be Robolectric tests. Granting the role is `cmd role`, a shell
 * command run against a live system, and what makes them worth having is
 * precisely the part Robolectric fakes: that Android really does hand the app
 * the SMS permissions with the role and really does take them away again.
 *
 * `cmd role` arrived with the role framework in Android 10, so these are
 * suppressed below API 29. The API 26 end of the range (NFR-6) is covered by the
 * manual check in docs/06 step 1.1 -- that the app appears in Settings → Default
 * apps on an API 26 emulator -- and by TC-ROLE-06, which exercises the pre-Q
 * detection branch on Robolectric.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.Q)
class DefaultSmsRoleTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetPackage: String get() = instrumentation.targetContext.packageName

    private var originalRoleHolder: String? = null

    @Before
    fun rememberOriginalRoleHolder() {
        originalRoleHolder =
            shell("cmd role get-role-holders $ROLE_SMS")
                .trim()
                .lines()
                .firstOrNull()
                ?.takeIf { it.isNotBlank() && !it.startsWith("Error") }
    }

    @After
    fun restoreOriginalRoleHolder() {
        // Leaving the device with this test's app as the SMS handler would break
        // every later test on the same emulator.
        shell("cmd role remove-role-holder $ROLE_SMS $targetPackage")
        originalRoleHolder
            ?.takeIf { it != targetPackage }
            ?.let { shell("cmd role add-role-holder $ROLE_SMS $it") }
    }

    /** TC-ROLE-02: granting the role takes the app out of read-only mode. */
    @Test
    fun grantingTheSmsRoleLeavesReadOnlyMode() {
        shell("cmd role remove-role-holder $ROLE_SMS $targetPackage")
        resumeActivity()
        composeRule.onNodeWithTag(OnboardingTestTags.READ_ONLY_BANNER).assertIsDisplayed()

        shell("cmd role add-role-holder $ROLE_SMS $targetPackage")
        resumeActivity()

        composeRule.waitUntilExactlyOneExists(hasTestTag(OnboardingTestTags.IS_DEFAULT_CONFIRMATION))
        composeRule.onNodeWithTag(OnboardingTestTags.IS_DEFAULT_CONFIRMATION).assertIsDisplayed()
        composeRule.onNodeWithTag(OnboardingTestTags.READ_ONLY_BANNER).assertDoesNotExist()

        // docs/10 §1.2: with the role, Android grants the SMS permissions itself.
        // The app never asks for them, so if this fails the role is not really
        // held and the UI above is lying.
        assertThat(isGranted(Manifest.permission.RECEIVE_SMS)).isTrue()
        assertThat(isGranted(Manifest.permission.READ_SMS)).isTrue()
    }

    /**
     * TC-ROLE-03: losing the role puts the app back into read-only mode.
     *
     * The catalog also asks for "send disabled" and "no SMS permission call
     * made". There is nothing to send until step 1.4, so sending is asserted
     * there, off the same `isReadOnly` flag. "No SMS permission call made" is
     * asserted here the only way it can be observed from outside: once the role
     * is gone, Android has revoked the SMS permissions, so any SMS API call the
     * app made would throw -- there is no permission left to use.
     */
    @Test
    fun losingTheSmsRoleReturnsToReadOnlyMode() {
        shell("cmd role add-role-holder $ROLE_SMS $targetPackage")
        resumeActivity()
        composeRule.waitUntilExactlyOneExists(hasTestTag(OnboardingTestTags.IS_DEFAULT_CONFIRMATION))

        shell("cmd role remove-role-holder $ROLE_SMS $targetPackage")
        resumeActivity()

        composeRule.waitUntilExactlyOneExists(hasTestTag(OnboardingTestTags.READ_ONLY_BANNER))
        composeRule.onNodeWithTag(OnboardingTestTags.READ_ONLY_BANNER).assertIsDisplayed()
        composeRule.onNodeWithTag(OnboardingTestTags.SET_DEFAULT_BUTTON).assertIsDisplayed()

        assertThat(isGranted(Manifest.permission.RECEIVE_SMS)).isFalse()
        assertThat(isGranted(Manifest.permission.READ_SMS)).isFalse()
    }

    /** Drives a real pause/resume, which is what docs/02 §4.5 re-checks on. */
    private fun resumeActivity() {
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()
    }

    private fun isGranted(permission: String): Boolean =
        instrumentation.targetContext.checkSelfPermission(permission) ==
            PackageManager.PERMISSION_GRANTED

    private fun shell(command: String): String =
        ParcelFileDescriptor
            .AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand(command),
            ).bufferedReader()
            .use { it.readText() }

    private companion object {
        const val ROLE_SMS = "android.app.role.SMS"
    }
}
