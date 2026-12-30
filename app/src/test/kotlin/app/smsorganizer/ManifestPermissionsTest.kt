package app.smsorganizer

import android.content.pm.PackageManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The whole permission list, as a closed set (NFR-1, docs/10 §2.3).
 *
 * `DefaultSmsRoleManifestTest` checks that some are there and that `INTERNET` is
 * not; nothing checked that **nothing else** is. A library merges permissions
 * into the manifest without a line of ours changing: WorkManager added four in
 * step 2.2, two of which the app removes, and every one would have passed
 * silently. A permission added on purpose is added **here too**, with its
 * sentence in the manifest.
 */
@RunWith(RobolectricTestRunner::class)
class ManifestPermissionsTest {
    @Test
    fun `the app requests exactly the permissions it has a sentence for`() {
        val context = RuntimeEnvironment.getApplication()

        val requested =
            context.packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions
                .orEmpty()
                .toList()

        assertThat(requested)
            .containsExactly(
                "android.permission.RECEIVE_SMS",
                "android.permission.RECEIVE_MMS",
                "android.permission.RECEIVE_WAP_PUSH",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.READ_SMS",
                "android.permission.SEND_SMS",
                "android.permission.READ_CONTACTS",
                "android.permission.READ_PHONE_STATE",
                "android.permission.WAKE_LOCK",
                "android.permission.RECEIVE_BOOT_COMPLETED",
                // Exact alarms for a scheduled send (FR-M21, ADR-0024). Not USE_EXACT_ALARM.
                "android.permission.SCHEDULE_EXACT_ALARM",
                // The app's own, for receivers it registers at runtime.
                "${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            )
    }

    /**
     * The app lock is gone (ADR-0052), and with it the two permissions its prompt needed. API 28 is where the library
     * used to merge `USE_FINGERPRINT` in, so a dependency that brought either back would show here.
     */
    @Test
    @Config(sdk = [28])
    fun `neither biometric permission is requested, on API 28 either`() {
        assertThat(requested()).doesNotContain("android.permission.USE_FINGERPRINT")
        assertThat(requested()).doesNotContain("android.permission.USE_BIOMETRIC")
    }

    private fun requested(): List<String> {
        val context = RuntimeEnvironment.getApplication()
        return context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            .orEmpty()
            .toList()
    }
}
