package app.smsorganizer

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.feature.onboarding.OnboardingRoute
import app.smsorganizer.feature.onboarding.OnboardingViewModel

/**
 * Fourth of the four components Android requires before it offers this app as
 * the default SMS app (docs/02 §3.1): an activity that handles `SENDTO` on the
 * `sms`, `smsto`, `mms` and `mmsto` schemes. The filters are in the manifest.
 *
 * Phase 1.1 shows onboarding and nothing else. Opening the composer pre-filled
 * from a `SENDTO` (FR-M8) is step 1.4 and navigation to the inbox is step 1.2,
 * so for now a `SENDTO` is logged and the onboarding screen is shown.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The scheme only. The intent's data holds the recipient's number, which
        // CLAUDE.md forbids logging.
        Log.i(TAG, "started with action=${intent?.action} scheme=${intent?.data?.scheme}")

        val container = (application as SmsOrganizerApp).container

        setContent {
            SmsOrganizerTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val viewModel: OnboardingViewModel =
                        viewModel(
                            factory =
                                viewModelFactory {
                                    initializer { OnboardingViewModel(container.defaultSmsApp) }
                                },
                        )

                    // Coming back from the role dialog is itself a resume, and
                    // OnboardingRoute re-reads the role on resume, so the result
                    // carries nothing we need. The launcher exists only so the
                    // dialog can be started from inside the app.
                    val roleRequest =
                        rememberLauncherForActivityResult(
                            ActivityResultContracts.StartActivityForResult(),
                        ) { }

                    OnboardingRoute(
                        viewModel = viewModel,
                        onRequestDefaultSmsApp = {
                            container.defaultSmsApp
                                .createRequestRoleIntent()
                                ?.let(roleRequest::launch)
                        },
                    )
                }
            }
        }
    }

    private companion object {
        // docs/08 §5: SmsOrg/<Component> tags.
        const val TAG = "SmsOrg/Ui"
    }
}
