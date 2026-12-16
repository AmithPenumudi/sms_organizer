package app.smsorganizer

import android.app.role.RoleManager
import android.os.Process
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import app.smsorganizer.feature.inbox.InboxTestTags
import app.smsorganizer.feature.onboarding.OnboardingTestTags
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowRoleManager

/**
 * **TC-ROLE-07** (docs/07 §3.5), docs/02 §4.5 point 2: the role is re-read on every resume **while the app is the
 * default**.
 *
 * This is the state that matters and the one that had no re-read: the only `refresh()` on resume lived in
 * `OnboardingRoute`, which is composed only when the app is *not* default. A process that survives losing the role (the
 * platform usually kills it, but that is not the design) would have kept showing the inbox, send and delete on.
 *
 * The role is taken away with **no broadcast** (the fake role manager sends none), so the only thing that can notice is
 * the resume.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityRoleResumeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<SmsOrganizerApp>()

    // Being the default is the one state that schedules the inbox scan, and the manifest disables WorkManager's own
    // initialiser (the app supplies its configuration), so a test that reaches that state initialises it itself.
    @Before
    fun initialiseWorkManager() {
        runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
    }

    private fun count(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    @Test
    fun `losing the role while the inbox is up returns to read-only on the next resume -- TC-ROLE-07`() {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, app.packageName, Process.myUserHandle())
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(TIMEOUT_MS) { count(InboxTestTags.TAB_ROW) > 0 }
        assertThat(count(OnboardingTestTags.READ_ONLY_BANNER)).isEqualTo(0)

        ShadowRoleManager.removeRoleHolder(RoleManager.ROLE_SMS, app.packageName, Process.myUserHandle())
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        compose.waitUntil(TIMEOUT_MS) { count(OnboardingTestTags.READ_ONLY_BANNER) > 0 }
        assertThat(count(InboxTestTags.TAB_ROW)).isEqualTo(0)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
