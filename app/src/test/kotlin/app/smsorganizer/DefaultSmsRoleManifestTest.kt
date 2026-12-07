package app.smsorganizer

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Telephony
import android.telephony.TelephonyManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TC-ROLE-01 and TC-ROLE-04 (docs/07-testing.md §3.5): the package manager
 * resolves all four components Android requires before it offers this app as the
 * default SMS app (docs/02-architecture.md §3.1, FR-M1). If any one of them is
 * missing or wrongly declared the app silently never appears in Settings →
 * Default apps, which is the first failure mode docs/08 §7 lists.
 *
 * The catalog lists TC-ROLE-01 as instrumented. It runs on Robolectric instead
 * because it is pure manifest resolution -- no role has to be held -- so it can
 * fail in CI on every push rather than only on a nightly emulator run.
 *
 * Both ends of the supported range are covered (docs/10 §4.5): API 26 is minSdk
 * and predates `RoleManager`, API 36 is targetSdk.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 36])
class DefaultSmsRoleManifestTest {
    private val context = RuntimeEnvironment.getApplication()
    private val packageManager: PackageManager = context.packageManager

    @Test
    fun `SMS_DELIVER resolves to an exported receiver gated by BROADCAST_SMS`() {
        val resolved =
            packageManager.queryBroadcastReceivers(
                Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).setPackage(context.packageName),
                0,
            )

        val receiver = resolved.single().activityInfo
        assertThat(receiver.name).isEqualTo(SMS_DELIVER_RECEIVER)
        assertThat(receiver.exported).isTrue()
        assertThat(receiver.permission).isEqualTo("android.permission.BROADCAST_SMS")
    }

    @Test
    fun `WAP_PUSH_DELIVER of an MMS resolves to an exported receiver gated by BROADCAST_WAP_PUSH`() {
        val intent =
            Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION)
                .setPackage(context.packageName)
        intent.type = MMS_MIME_TYPE

        val receiver = packageManager.queryBroadcastReceivers(intent, 0).single().activityInfo
        assertThat(receiver.name).isEqualTo(MMS_WAP_PUSH_RECEIVER)
        assertThat(receiver.exported).isTrue()
        assertThat(receiver.permission).isEqualTo("android.permission.BROADCAST_WAP_PUSH")
    }

    @Test
    fun `RESPOND_VIA_MESSAGE resolves to an exported service gated by SEND_RESPOND_VIA_MESSAGE`() {
        val resolved =
            packageManager.queryIntentServices(
                Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE)
                    .setPackage(context.packageName)
                    .setData(Uri.parse("smsto:9876543210")),
                0,
            )

        val service = resolved.single().serviceInfo
        assertThat(service.name).isEqualTo(HEADLESS_SMS_SEND_SERVICE)
        assertThat(service.exported).isTrue()
        assertThat(service.permission).isEqualTo("android.permission.SEND_RESPOND_VIA_MESSAGE")
    }

    @Test
    fun `SENDTO resolves to an exported activity for every messaging scheme`() {
        for (scheme in MESSAGING_SCHEMES) {
            val resolved =
                packageManager.queryIntentActivities(
                    Intent(Intent.ACTION_SENDTO, Uri.parse("$scheme:9876543210"))
                        .setPackage(context.packageName),
                    0,
                )

            val activity = resolved.singleOrNull()?.activityInfo
            assertThat(activity).isNotNull()
            assertThat(activity?.name).isEqualTo(MAIN_ACTIVITY)
            assertThat(activity?.exported).isTrue()
        }
    }

    /**
     * Shared text (FR-M8, step 1.4e): the Share sheet's "Message" entry.
     *
     * A filter of its own in the manifest, and worth its own test, because a
     * filter matches only when both its action and its data match. Folded into
     * the `SENDTO` filter above, a `SEND` would match only an intent that also
     * carried an `sms:` URI -- which nothing sends -- and the app would simply
     * never appear in the Share sheet, with nothing to see in a log.
     */
    @Test
    fun `shared text resolves to the same activity`() {
        val resolved =
            packageManager.queryIntentActivities(
                Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .setPackage(context.packageName),
                0,
            )

        val activity = resolved.singleOrNull()?.activityInfo
        assertThat(activity?.name).isEqualTo(MAIN_ACTIVITY)
        assertThat(activity?.exported).isTrue()
    }

    /**
     * Not one of the four, but FR-M13 depends on it: the action string in the
     * manifest is plain text, so a typo in it cannot fail to compile and cannot
     * be seen at runtime either -- the app would simply never hear that it lost
     * the role. Resolving the framework constant against the manifest is the only
     * thing that catches that.
     */
    @Test
    fun `DEFAULT_SMS_PACKAGE_CHANGED resolves to the unexported role-change receiver`() {
        val resolved =
            packageManager.queryBroadcastReceivers(
                Intent(Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED)
                    .setPackage(context.packageName),
                0,
            )

        val receiver = resolved.single().activityInfo
        assertThat(receiver.name).isEqualTo(DEFAULT_SMS_CHANGED_RECEIVER)
        // Only the system sends this one, so nothing else may reach it
        // (docs/10 §2.7).
        assertThat(receiver.exported).isFalse()
    }

    /**
     * Step 1.3c. Not part of the role, but the same failure mode: a receiver the
     * manifest does not declare is one Android cannot deliver to, and a Mark
     * read action whose `PendingIntent` goes nowhere fails silently when it is
     * tapped.
     */
    @Test
    fun `the notification action receiver is declared, and not exported`() {
        val receiver =
            packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_RECEIVERS)
                .receivers
                .orEmpty()
                .single { it.name == NOTIFICATION_ACTION_RECEIVER }

        // Nothing but this app's own notifications holds a `PendingIntent` for
        // it, and the system delivers those without it being reachable by
        // anyone else (docs/10 §2.7).
        assertThat(receiver.exported).isFalse()
    }

    /**
     * Step 1.4c, and the same failure mode again: `SmsManager` holds the status
     * `PendingIntent`s and sends them to a component by name, so an undeclared
     * receiver means every sent message stays in the outbox for ever with no
     * error anywhere -- the row never moves and nothing says why.
     */
    @Test
    fun `the send status receiver is declared, and not exported`() {
        val receiver =
            packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_RECEIVERS)
                .receivers
                .orEmpty()
                .single { it.name == SMS_STATUS_RECEIVER }

        // The platform's SMS stack is the only holder of those `PendingIntent`s
        // and sends them with this app's identity (docs/10 §2.7).
        assertThat(receiver.exported).isFalse()
    }

    /**
     * Step 1.5c-iii, and the same failure mode a third time: the platform's MMS
     * service holds the download-result `PendingIntent` and sends it to a
     * component by name, so an undeclared receiver means every MMS is fetched
     * and then silently thrown away -- the push arrives, the carrier is paid for
     * the data, and nothing appears in the thread.
     */
    @Test
    fun `the MMS download receiver is declared, and not exported`() {
        val receiver =
            packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_RECEIVERS)
                .receivers
                .orEmpty()
                .single { it.name == MMS_DOWNLOADED_RECEIVER }

        // Android's own MMS stack is the only holder of that `PendingIntent`
        // and sends it with this app's identity (docs/10 §2.7).
        assertThat(receiver.exported).isFalse()
    }

    /**
     * Step 1.5c-iii. `downloadMultimediaMessage` writes the PDU into a
     * `content://` uri from **another process**, so an undeclared provider
     * means every download fails at the write with nothing of ours in the log.
     */
    @Test
    fun `the MMS PDU provider is declared, unexported, and grants per-uri access`() {
        val provider =
            packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_PROVIDERS)
                .providers
                .orEmpty()
                .single { it.name == MMS_PDU_PROVIDER }

        // Not exported: nothing may list or guess these uris. Granting per uri
        // is what lets the platform reach the one it was handed, and nothing
        // else (docs/10 §2.7).
        assertThat(provider.exported).isFalse()
        assertThat(provider.grantUriPermissions).isTrue()
        // The authority carries the application id, because two providers
        // cannot claim one on the same phone and the debug build installs
        // alongside a release one.
        assertThat(provider.authority).isEqualTo("${context.packageName}.mmspdu")
    }

    /**
     * Step 1.3c. Android 13+ drops every notification until this is granted,
     * with no exception and nothing in the log, so a missing declaration looks
     * exactly like a broken receive path (docs/08 §7).
     */
    @Test
    fun `manifest requests POST_NOTIFICATIONS`() {
        val requested =
            packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions
                .orEmpty()
                .toList()

        assertThat(requested).contains("android.permission.POST_NOTIFICATIONS")
    }

    /**
     * Step 1.4d. Without it `SubscriptionManager` tells us nothing, so FR-M4's
     * SIM picker and SIM badge quietly never appear on a dual-SIM phone -- there
     * is no crash and nothing in the log, only a feature that is not there.
     */
    @Test
    fun `manifest requests READ_PHONE_STATE, for the SIMs FR-M4 needs`() {
        val requested =
            packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions
                .orEmpty()
                .toList()

        assertThat(requested).contains("android.permission.READ_PHONE_STATE")
    }

    /**
     * Step 1.3d. The one activity is the launcher, the `SENDTO` target and what
     * a notification tap opens, so without `singleTop` a tap while the app is
     * already open starts a second copy of it: two inboxes on the back stack,
     * and `onNewIntent` -- which is what carries the thread id -- never called.
     */
    @Test
    fun `the activity is singleTop, so a notification tap reuses the one that is open`() {
        val activity =
            packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_ACTIVITIES)
                .activities
                .orEmpty()
                .single { it.name == MAIN_ACTIVITY }

        assertThat(activity.launchMode).isEqualTo(ActivityInfo.LAUNCH_SINGLE_TOP)
    }

    /**
     * TC-ROLE-04: NFR-1 and docs/10 §2.1 -- v1 has no `INTERNET` permission, so
     * no message content can leave the phone even by accident. This makes that a
     * build failure rather than a code-review habit.
     */
    @Test
    fun `manifest requests no INTERNET permission`() {
        val requested =
            packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions
                .orEmpty()
                .toList()

        assertThat(requested).doesNotContain("android.permission.INTERNET")
    }

    private companion object {
        const val MMS_MIME_TYPE = "application/vnd.wap.mms-message"
        const val TELEPHONY_PACKAGE = "app.smsorganizer.core.telephony"
        const val SMS_DELIVER_RECEIVER = "$TELEPHONY_PACKAGE.SmsDeliverReceiver"
        const val MMS_WAP_PUSH_RECEIVER = "$TELEPHONY_PACKAGE.MmsWapPushReceiver"
        const val HEADLESS_SMS_SEND_SERVICE = "$TELEPHONY_PACKAGE.HeadlessSmsSendService"
        const val NOTIFICATION_ACTION_RECEIVER =
            "app.smsorganizer.core.notifications.NotificationActionReceiver"
        const val DEFAULT_SMS_CHANGED_RECEIVER = "$TELEPHONY_PACKAGE.DefaultSmsChangedReceiver"
        const val SMS_STATUS_RECEIVER = "$TELEPHONY_PACKAGE.SmsStatusReceiver"
        const val MMS_DOWNLOADED_RECEIVER = "$TELEPHONY_PACKAGE.MmsDownloadedReceiver"
        const val MMS_PDU_PROVIDER = "$TELEPHONY_PACKAGE.MmsPduProvider"
        const val MAIN_ACTIVITY = "app.smsorganizer.MainActivity"
        val MESSAGING_SCHEMES = listOf("sms", "smsto", "mms", "mmsto")
    }
}
