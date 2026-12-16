package app.smsorganizer.debug

import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.ExternalResource

/**
 * Makes the app under test the SMS role holder for the length of a test, and hands the role back afterwards (step
 * 2.8g).
 *
 * It follows `DefaultSmsRoleTest.deviceState` and for the same reason: **the role's permissions are pinned first.**
 * Taking the role
 * away revokes the permissions the role granted, and Android kills a process whose permissions are revoked, which is
 * the process
 * this test runs in. Granted by `pm grant` while the app holds no role they carry no `GRANTED_BY_ROLE` flag, so
 * removing the role
 * neither revokes them nor kills the run. The grant of the role is **retried until the platform says the app holds it**
 * (the setup is
 * retried, never an assertion): `cmd role add-role-holder` has been seen not to land on a CI emulator.
 *
 * `cmd role` arrived in Android 10, so a test using this is suppressed below API 29.
 */
class SmsRoleHeld : ExternalResource() {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetPackage: String get() = instrumentation.targetContext.packageName
    private var originalHolder: String? = null

    override fun before() {
        originalHolder = currentHolder()
        shell("cmd role remove-role-holder $ROLE_SMS $targetPackage")
        dangerousPermissions().forEach { shell("pm grant $targetPackage $it") }
        repeat(GRANT_ATTEMPTS) {
            shell("cmd role add-role-holder $ROLE_SMS $targetPackage")
            val deadline = System.currentTimeMillis() + GRANT_POLL_MS
            while (System.currentTimeMillis() < deadline) {
                if (currentHolder() == targetPackage) return
                Thread.sleep(POLL_INTERVAL_MS)
            }
        }
        error("the SMS role holder is still ${currentHolder()} after $GRANT_ATTEMPTS grants, not $targetPackage")
    }

    override fun after() {
        shell("cmd role remove-role-holder $ROLE_SMS $targetPackage")
        originalHolder?.takeIf { it != targetPackage }?.let { shell("cmd role add-role-holder $ROLE_SMS $it") }
    }

    private fun currentHolder(): String? =
        HOLDERS
            .find(shell("dumpsys role"))
            ?.groupValues
            ?.get(1)
            ?.split(",")
            ?.firstOrNull { it.isNotBlank() }

    private fun dangerousPermissions(): List<String> {
        val packageManager = instrumentation.targetContext.packageManager
        return packageManager
            .getPackageInfo(targetPackage, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            .orEmpty()
            .filter { permission ->
                runCatching { packageManager.getPermissionInfo(permission, 0) }.getOrNull()?.protection ==
                    PermissionInfo.PROTECTION_DANGEROUS
            }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor
            .AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader()
            .use { it.readText() }

    private companion object {
        const val ROLE_SMS = "android.app.role.SMS"
        const val GRANT_ATTEMPTS = 3
        const val GRANT_POLL_MS = 8_000L
        const val POLL_INTERVAL_MS = 250L
        val HOLDERS = Regex("""name=\Qandroid.app.role.SMS\E\s*\n(?:[^\n}]*\n)*?\s*holders=(\S*)""")
    }
}
