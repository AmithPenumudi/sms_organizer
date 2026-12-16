package app.smsorganizer.debug

import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The injector cannot become a parallel path, and cannot be reached from outside (step 2.8g, ADR-0035, TC-SIM-07..),
 * read from the
 * merged debug manifest.
 */
@RunWith(RobolectricTestRunner::class)
class SimulateIncomingManifestTest {
    private val context = RuntimeEnvironment.getApplication()

    /**
     * What the platform delivers `SMS_DELIVER` to is what the injector calls: if the manifest's receiver moves, this
     * fails.
     */
    @Test
    fun `the class the injector calls is the class the manifest registers for SMS_DELIVER`() {
        val registered =
            context.packageManager
                .queryBroadcastReceivers(
                    Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).setPackage(context.packageName),
                    0,
                ).single()
                .activityInfo

        assertThat(registered.name).isEqualTo(SimulateIncomingSms.receiver.name)
    }

    /**
     * No activity, receiver, service or provider of ours is declared for the injector: nothing for the shell or another
     * app to reach.
     */
    @Test
    fun `no component of the debug source set is declared in the manifest`() {
        val info =
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_ACTIVITIES or
                    PackageManager.GET_RECEIVERS or
                    PackageManager.GET_SERVICES or
                    PackageManager.GET_PROVIDERS,
            )
        val names =
            listOfNotNull(info.activities, info.receivers, info.services, info.providers)
                .flatMap { components -> components.map { it.name } }

        assertThat(names).isNotEmpty()
        assertThat(names.filter { it.startsWith("app.smsorganizer.debug.") }).isEmpty()
    }
}
