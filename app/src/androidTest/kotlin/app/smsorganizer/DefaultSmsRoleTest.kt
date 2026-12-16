package app.smsorganizer

import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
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
import app.smsorganizer.feature.inbox.InboxTestTags
import app.smsorganizer.feature.onboarding.OnboardingTestTags
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith

/**
 * TC-ROLE-02 and TC-ROLE-03 (docs/07 §3.5): read-only mode follows the real SMS
 * role, granted and revoked for real (FR-M1, FR-M13).
 *
 * These cannot be Robolectric tests. Granting the role is `cmd role`, a shell
 * command run against a live system, and what makes them worth having is
 * precisely the part Robolectric fakes: that the role really changes hands in
 * the platform, and that the UI follows it across a real pause/resume.
 *
 * What they deliberately do *not* assert is the runtime permission state, even
 * though the design rests on Android granting the SMS permissions along with
 * the role (docs/10 §1.2). That half of the contract cannot be observed from
 * inside an instrumented test. Losing the role revokes the permissions the role
 * granted, and Android kills a process whose permissions are revoked:
 *
 *     I/ActivityManager: Killing 3808:app.smsorganizer.debug (adj 0):
 *                        permissions revoked
 *     W/ActivityManager: Crash of app app.smsorganizer.debug running
 *                        instrumentation
 *
 * The process killed is the app under test, which is the same process the test
 * runs in, so the run dies with "Process crashed" before it can assert anything.
 * [deviceState] works around this by granting those permissions up front while
 * the app holds no role -- granted that way they carry no `GRANTED_BY_ROLE` flag,
 * so taking the role away neither revokes them nor kills the test. The permission
 * half is a recorded manual check in docs/06 step 1.1 instead.
 *
 * The cost of that workaround is that these tests would not notice the app
 * touching an SMS API it had no permission for, and nothing else covers that
 * either -- TC-ROLE-04 only asserts the manifest has no `INTERNET` permission.
 * It is a real gap, narrowed only by read-only mode keying off the role rather
 * than off permissions (docs/02 §4.5).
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
    private val composeRule = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetPackage: String get() = instrumentation.targetContext.packageName

    private var originalRoleHolder: String? = null

    /**
     * Puts the device into a known state *before* the activity is launched, and
     * puts it back afterwards.
     *
     * The ordering is why this is a rule chain rather than `@Before`:
     * `createAndroidComposeRule` launches [MainActivity] as its own `before`, so a
     * `@Before` method would run with the activity already on screen, having
     * already decided whether to show the read-only banner. As the outer rule,
     * this settles the role first, while there is no activity to mislead.
     *
     * The permission grants have to happen here too, and in this order: granting
     * a permission the role has already granted is a no-op that leaves the role's
     * own flag in place, so the grants only survive the role being taken away if
     * the app holds no role when they are made.
     */
    private val deviceState =
        object : ExternalResource() {
            override fun before() {
                originalRoleHolder = currentRoleHolder()

                // This assumes the app does not already hold the role, which is
                // true of the fresh install AGP makes for every connected run and
                // of anything `after()` below has cleaned up. If it ever is not --
                // a hand-run `am instrument` after an aborted run, say -- the
                // removal here revokes the role's permissions and kills this
                // process, and the only symptom is "Process crashed". There is no
                // way around it: the permissions cannot be pinned while the role
                // holds them, so leaving that state always costs one revocation.
                shell("cmd role remove-role-holder $ROLE_SMS $targetPackage")
                // Not undone afterwards: revoking is what kills the process, so
                // the grants outlive the run and the app is left holding them
                // until it is uninstalled. That is why the manual permission check
                // in docs/06 §1.1 has to start from a fresh install.
                dangerousPermissionsOfAppUnderTest().forEach {
                    shell("pm grant $targetPackage $it")
                }
            }

            override fun after() {
                // Leaving the device with this test's app as the SMS handler would
                // break every later test on the same emulator.
                shell("cmd role remove-role-holder $ROLE_SMS $targetPackage")
                originalRoleHolder
                    ?.takeIf { it != targetPackage }
                    ?.let { shell("cmd role add-role-holder $ROLE_SMS $it") }
            }
        }

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(deviceState).around(composeRule)

    /**
     * Reads the current SMS role holder, so [deviceState] can hand the role back
     * to whatever held it (`com.android.fakesystemapp` on an AOSP image).
     *
     * `dumpsys` is an unattractive thing to parse, but it is the only reader
     * available. `cmd role` can add, remove and clear holders and nothing else:
     * there is no `get-role-holders` subcommand, and asking for one returns the
     * string "Unknown command: get-role-holders", which an earlier version of this
     * test stored and then tried to restore as a package name. `settings get secure
     * sms_default_application` is no good either -- it is the pre-Q mechanism and
     * reads null on API 29+ even while a holder is set. `RoleManager.getRoleHolders`
     * is the real answer but it is a `@SystemApi`, so it will not compile here.
     * Restoring is a courtesy to later tests rather than part of what TC-ROLE-02
     * and TC-ROLE-03 assert, so a parse that finds nothing simply skips it.
     */
    private fun currentRoleHolder(): String? =
        HOLDERS_OF_SMS_ROLE
            .find(shell("dumpsys role"))
            ?.groupValues
            ?.get(1)
            ?.split(",")
            ?.firstOrNull { it.isNotBlank() }

    /** TC-ROLE-02: granting the role takes the app out of read-only mode. */
    @Test
    fun grantingTheSmsRoleLeavesReadOnlyMode() {
        shell("cmd role remove-role-holder $ROLE_SMS $targetPackage")
        resumeActivity()
        composeRule.waitUntilExactlyOneExists(hasTestTag(OnboardingTestTags.READ_ONLY_BANNER), UI_TIMEOUT_MS)
        composeRule.onNodeWithTag(OnboardingTestTags.READ_ONLY_BANNER).assertIsDisplayed()

        grantRole()
        resumeActivity()

        composeRule.waitUntilExactlyOneExists(hasTestTag(INBOX_SHOWN), UI_TIMEOUT_MS)
        composeRule.onNodeWithTag(INBOX_SHOWN).assertIsDisplayed()
        composeRule.onNodeWithTag(OnboardingTestTags.READ_ONLY_BANNER).assertDoesNotExist()

        // If this fails, the UI above is lying: it would be showing the
        // confirmation while something else holds the role.
        assertThat(currentRoleHolder()).isEqualTo(targetPackage)
    }

    /**
     * TC-ROLE-03: losing the role puts the app back into read-only mode.
     *
     * The catalog also asks for "send disabled" and "no SMS permission call
     * made". There is nothing to send until step 1.4, so sending is asserted
     * there, off the same `isReadOnly` flag. "No SMS permission call made" is
     * not observable here for the reason given on the class: the permissions are
     * pinned so that losing the role does not kill the test process. What this
     * test can show is that the app no longer *holds* the role, which is what
     * read-only mode keys off.
     */
    @Test
    fun losingTheSmsRoleReturnsToReadOnlyMode() {
        grantRole()
        resumeActivity()
        composeRule.waitUntilExactlyOneExists(hasTestTag(INBOX_SHOWN), UI_TIMEOUT_MS)

        // Asserted before the removal as well as after, so that the assertion at
        // the end cannot pass by reading nothing at all: `currentRoleHolder` is
        // null both when no one holds the role and when its `dumpsys` parse
        // breaks, and null satisfies "is not this package" either way.
        assertThat(currentRoleHolder()).isEqualTo(targetPackage)

        shell("cmd role remove-role-holder $ROLE_SMS $targetPackage")
        resumeActivity()

        composeRule.waitUntilExactlyOneExists(hasTestTag(OnboardingTestTags.READ_ONLY_BANNER), UI_TIMEOUT_MS)
        composeRule.onNodeWithTag(OnboardingTestTags.READ_ONLY_BANNER).assertIsDisplayed()
        composeRule.onNodeWithTag(OnboardingTestTags.SET_DEFAULT_BUTTON).assertIsDisplayed()

        assertThat(currentRoleHolder()).isNotEqualTo(targetPackage)
    }

    /**
     * Every runtime permission the app under test declares, read from the app
     * rather than listed here so that a permission added to the manifest later is
     * pinned too -- miss one and it is still the role that grants it, so removing
     * the role kills the test process again.
     */
    private fun dangerousPermissionsOfAppUnderTest(): List<String> {
        val packageManager = instrumentation.targetContext.packageManager
        return packageManager
            .getPackageInfo(targetPackage, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            .orEmpty()
            .filter { permission ->
                runCatching { packageManager.getPermissionInfo(permission, 0) }
                    .getOrNull()
                    ?.protection == PermissionInfo.PROTECTION_DANGEROUS
            }
    }

    /** Drives a real pause/resume, which is what docs/02 §4.5 re-checks on. */
    private fun resumeActivity() {
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()
    }

    /**
     * Gives the role to the app under test and WAITS until the platform says it holds it, asking again if it does not.
     *
     * `cmd role add-role-holder` has been seen to print a `TimeoutException` whether or not it worked, and on a CI
     * emulator `losingTheSmsRoleReturnsToReadOnlyMode` timed out for 30 s waiting for the inbox in about two runs of
     * five. **That the grant had not landed is a suspicion, not an observation**: nothing logged the holder at the time.
     * This makes a late grant impossible to confuse with an app that ignores the role, and if the holder is what is wrong
     * the failure now says so (the error names the holder it found) instead of looking like a screen problem.
     *
     * **This retries the SETUP, never the assertion.** Polling until the role is held establishes the precondition the
     * test is about; polling until an assertion passes would hide a defect. Do not wrap a wait or an `assert` in this.
     */
    private fun grantRole() {
        repeat(GRANT_ATTEMPTS) {
            shell("cmd role add-role-holder $ROLE_SMS $targetPackage")
            val deadline = System.currentTimeMillis() + GRANT_POLL_MS
            while (System.currentTimeMillis() < deadline) {
                if (currentRoleHolder() == targetPackage) return
                Thread.sleep(POLL_INTERVAL_MS)
            }
        }
        error("the SMS role holder is still ${currentRoleHolder()} after $GRANT_ATTEMPTS grants, not $targetPackage")
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor
            .AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand(command),
            ).bufferedReader()
            .use { it.readText() }

    private companion object {
        const val ROLE_SMS = "android.app.role.SMS"

        /**
         * What "the app holds the role" looks like on screen: the inbox. `MainActivity` shows the inbox when the role is
         * held and `OnboardingRoute` only when it is not, so the onboarding "you are the default" confirmation these
         * tests used to wait for cannot appear in a shipped build. A semantics dump taken when they timed out showed the
         * inbox (`inbox:empty`, `inbox:tabs`) on screen with the role held.
         */
        const val INBOX_SHOWN = InboxTestTags.TAB_ROW

        /**
         * A ceiling, not a delay: `waitUntil` returns the moment the node exists. Compose's own default is 1 s, which
         * these tests missed on a CI emulator even with the right tags (the inbox, then the banner), so a screen
         * following a role change is given time in general.
         */
        const val UI_TIMEOUT_MS = 30_000L
        const val GRANT_ATTEMPTS = 3
        const val GRANT_POLL_MS = 10_000L
        const val POLL_INTERVAL_MS = 250L

        /**
         * The `holders=` line of the `name=android.app.role.SMS` block of
         * `dumpsys role`.
         *
         * The two lines are not adjacent on every release -- API 36 puts
         * `fallback_enabled=true` between them, and requiring adjacency made this
         * read return null there, failing both tests. So any number of property
         * lines may sit in between, but `[^\n}]` stops the match at the block's
         * closing brace: without that bound, a release that omits `holders=`
         * entirely would report the *next* role's holder as the SMS role's.
         */
        val HOLDERS_OF_SMS_ROLE =
            Regex("""name=\Qandroid.app.role.SMS\E\s*\n(?:[^\n}]*\n)*?\s*holders=(\S*)""")
    }
}
