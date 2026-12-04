package app.smsorganizer

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.feature.inbox.InboxRoute
import app.smsorganizer.feature.inbox.InboxViewModel
import app.smsorganizer.feature.onboarding.OnboardingRoute
import app.smsorganizer.feature.onboarding.OnboardingViewModel

/**
 * Fourth of the four components Android requires before it offers this app as
 * the default SMS app (docs/02 §3.1): an activity that handles `SENDTO` on the
 * `sms`, `smsto`, `mms` and `mmsto` schemes. The filters are in the manifest.
 *
 * It shows the inbox once the app holds the SMS role, and onboarding until then
 * (FR-M13: without the role there are no SMS permissions, so there is nothing to
 * read). Opening the composer pre-filled from a `SENDTO` (FR-M8) is step 1.4, so
 * for now a `SENDTO` is logged and the normal screen is shown.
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

                    val onboarding by viewModel.uiState.collectAsStateWithLifecycle()

                    // Losing the role revokes the SMS permissions and Android
                    // kills the process (docs/07 §3.5), so this switches back to
                    // onboarding on a fresh start rather than mid-screen. The
                    // broadcast still covers the case where the role is granted
                    // while this screen is open.
                    if (onboarding.isDefaultSmsApp) {
                        val inboxViewModel: InboxViewModel =
                            viewModel(
                                factory =
                                    viewModelFactory {
                                        initializer { InboxViewModel(container.observeInbox) }
                                    },
                            )

                        InboxRoute(
                            viewModel = inboxViewModel,
                            // The conversation screen arrives in step 1.2c. The
                            // thread id is not a phone number, so logging it is
                            // within what CLAUDE.md allows.
                            onOpenConversation = { threadId ->
                                Log.i(TAG, "conversation $threadId tapped; its screen arrives in step 1.2c")
                            },
                        )
                    } else {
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
    }

    private companion object {
        // docs/08 §5: SmsOrg/<Component> tags.
        const val TAG = "SmsOrg/Ui"
    }
}
