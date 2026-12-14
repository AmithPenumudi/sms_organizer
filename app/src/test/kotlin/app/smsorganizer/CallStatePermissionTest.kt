package app.smsorganizer

import android.Manifest
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * TC-CALL-06: the call warning needs no permission (FR-S10, step 2.3b).
 *
 * Through the app's own `callState`, as `AppContainer` builds it, with
 * `READ_PHONE_STATE` **actually denied** to the package -- the permission a
 * `TelephonyCallback`-based implementation would need, and the one the manifest
 * does declare, for SIM names. A test that denied a permission the code never asks
 * for would pass whatever the code did; this one is meaningful because an
 * implementation that needed it would see no call here, and the warning would
 * silently never show (docs/06 §2.3).
 */
@RunWith(RobolectricTestRunner::class)
class CallStatePermissionTest {
    @Test
    fun `the warning's call state works with READ_PHONE_STATE denied`() =
        runTest {
            val app = ApplicationProvider.getApplicationContext<SmsOrganizerApp>()
            shadowOf(app).denyPermissions(Manifest.permission.READ_PHONE_STATE)
            assertThat(app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)).isEqualTo(-1)
            app.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_COMMUNICATION

            assertThat(
                app.container.callState.inCall
                    .first(),
            ).isTrue()
        }
}
