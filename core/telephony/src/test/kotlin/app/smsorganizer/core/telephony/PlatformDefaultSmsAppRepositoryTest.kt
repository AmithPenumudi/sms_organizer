package app.smsorganizer.core.telephony

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.os.Process
import android.provider.Telephony
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowRoleManager
import org.robolectric.shadows.ShadowTelephony

/**
 * TC-ROLE-06 (docs/07 §3.5): the one place that knows how to answer "are we the
 * default SMS app" (FR-M1), on both sides of the API-level split it exists for.
 *
 * Android 10 moved this from "compare `Telephony.Sms.getDefaultSmsPackage` with
 * our own package" to `RoleManager.ROLE_SMS`. A wrong branch here does not
 * crash: it quietly answers "not default" for ever, which leaves the app stuck
 * in read-only mode on one half of the releases we support (NFR-6: minSdk 26).
 * That is the bug this test exists to catch, so every case names the API it runs
 * on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [TARGET_SDK])
class PlatformDefaultSmsAppRepositoryTest {
    private val context = RuntimeEnvironment.getApplication()
    private val repository = PlatformDefaultSmsAppRepository(context)

    @Test
    fun `on Android 10+ the role is what counts, not the default SMS package`() {
        // Given the role is held but another app owns the default SMS package --
        // the state the new and the old API disagree about.
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(OTHER_PACKAGE)
        grantSmsRole()

        assertThat(repository.isDefaultSmsApp()).isTrue()
    }

    @Test
    fun `on Android 10+ not holding the role is not being the default SMS app`() {
        // The mirror image: our package owns the default SMS package, no role.
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(context.packageName)

        assertThat(repository.isDefaultSmsApp()).isFalse()
    }

    @Test
    @Config(sdk = [MIN_SDK])
    fun `on API 26 the default SMS package is what counts, because there is no role`() {
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(context.packageName)

        assertThat(repository.isDefaultSmsApp()).isTrue()
    }

    @Test
    @Config(sdk = [MIN_SDK])
    fun `on API 26 another app owning the default SMS package is not us`() {
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(OTHER_PACKAGE)

        assertThat(repository.isDefaultSmsApp()).isFalse()
    }

    @Test
    fun `an unavailable SMS role cannot be asked for`() {
        // Nothing made the role available: a device with no SMS role to give.
        assertThat(repository.isSmsRoleAvailable()).isFalse()
        assertThat(repository.createRequestRoleIntent()).isNull()
    }

    @Test
    fun `an available SMS role produces a request intent for ROLE_SMS`() {
        makeSmsRoleAvailable()

        assertThat(repository.isSmsRoleAvailable()).isTrue()
        val intent = repository.createRequestRoleIntent()
        assertThat(intent).isNotNull()
        // The extra `createRequestRoleIntent` puts the role name in is not public
        // API, so the role is read back by scanning the string extras rather than
        // by naming it. That still catches the bug worth catching here: asking
        // the system for some role other than SMS.
        val requestedRole =
            intent?.extras?.let { extras ->
                extras.keySet().firstNotNullOfOrNull { key -> extras.getString(key) }
            }
        assertThat(requestedRole).isEqualTo(RoleManager.ROLE_SMS)
    }

    /**
     * The regression this pins down: asking `getDefaultSmsPackage(context) != null`
     * reports "no SMS role on this device" whenever no default SMS app happens to
     * be set -- precisely when the user needs the button -- and the screen then
     * offers no way out of read-only mode at all.
     */
    @Test
    @Config(sdk = [MIN_SDK])
    fun `on API 26 the role is available when something can change it, with none set`() {
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(null)
        registerChangeDefaultSmsAppHandler()

        assertThat(repository.isSmsRoleAvailable()).isTrue()
        assertThat(repository.createRequestRoleIntent()).isNotNull()
    }

    @Test
    @Config(sdk = [MIN_SDK])
    fun `on API 26 nothing that can change the default means nothing to ask`() {
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(context.packageName)

        assertThat(repository.isSmsRoleAvailable()).isFalse()
        assertThat(repository.createRequestRoleIntent()).isNull()
    }

    @Test
    fun `observing emits the answer now and again when the default SMS app changes`() =
        runTest {
            repository.observeIsDefaultSmsApp().test {
                assertThat(awaitItem()).isFalse()

                grantSmsRole()
                broadcastDefaultSmsPackageChanged()

                assertThat(awaitItem()).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `observing does not re-emit when the broadcast changes nothing`() =
        runTest {
            repository.observeIsDefaultSmsApp().test {
                assertThat(awaitItem()).isFalse()

                broadcastDefaultSmsPackageChanged()

                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * Robolectric's default looper mode queues broadcasts until the main looper
     * is idled, and `runTest` drives its own dispatcher rather than that looper,
     * so without the idle the receiver never runs and the test times out instead
     * of failing for a reason.
     */
    private fun broadcastDefaultSmsPackageChanged() {
        context.sendBroadcast(Intent(Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun grantSmsRole() {
        ShadowRoleManager.addRoleHolder(
            RoleManager.ROLE_SMS,
            context.packageName,
            Process.myUserHandle(),
        )
    }

    // Robolectric 4.17 offers no non-deprecated way to make a role available,
    // and role availability is the thing being tested, so it cannot be skipped.
    @Suppress("DEPRECATION")
    private fun makeSmsRoleAvailable() {
        shadowOf(context.getSystemService(RoleManager::class.java))
            .addAvailableRole(RoleManager.ROLE_SMS)
    }

    /** Stands in for the Settings activity that handles `ACTION_CHANGE_DEFAULT`. */
    private fun registerChangeDefaultSmsAppHandler() {
        val component = ComponentName(SETTINGS_PACKAGE, "$SETTINGS_PACKAGE.ChangeDefaultSmsApp")
        val packageManager = shadowOf(context.packageManager)
        packageManager.addActivityIfNotPresent(component)
        packageManager.addIntentFilterForActivity(
            component,
            IntentFilter(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT),
        )
    }

    private companion object {
        const val OTHER_PACKAGE = "com.example.othermessaging"
        const val SETTINGS_PACKAGE = "com.android.settings"
    }
}

/** minSdk, where `RoleManager` does not exist yet (NFR-6). */
private const val MIN_SDK = 26

/** targetSdk (NFR-6). */
private const val TARGET_SDK = 36
