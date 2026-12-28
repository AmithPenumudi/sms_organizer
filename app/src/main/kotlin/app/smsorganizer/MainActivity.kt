package app.smsorganizer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.smsorganizer.core.model.PerfStage
import app.smsorganizer.core.model.stage
import app.smsorganizer.core.telephony.ComposeRequest
import app.smsorganizer.core.telephony.ComposeRequestFromIntent
import app.smsorganizer.feature.onboarding.OnboardingRoute
import app.smsorganizer.feature.onboarding.OnboardingViewModel
import app.smsorganizer.navigation.SmsOrganizerNavHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Fourth of the four components Android requires before it offers this app as
 * the default SMS app (docs/02 §3.1): an activity that handles `SENDTO` on the
 * `sms`, `smsto`, `mms` and `mmsto` schemes. The filters are in the manifest.
 *
 * It is also what a notification tap opens (docs/03 §3.4, ADR-0007): the thread
 * id rides in on an extra, and [threadToOpen] is the only place that reads it.
 *
 * It shows the inbox once the app holds the SMS role, and onboarding until then
 * (FR-M13: without the role there are no SMS permissions, so there is nothing to
 * read).
 *
 * A `SENDTO` or a shared text (FR-M8) opens the new-message screen with whatever
 * the other app supplied already filled in. The intent is read by
 * `ComposeRequestFromIntent`, which is shared with `HeadlessSmsSendService` --
 * the call screen's quick reply is the same shape of intent (FR-M9).
 */
class MainActivity : FragmentActivity() {
    /**
     * The conversation a notification tap asked for, until the nav graph has
     * opened it. `singleTop` (manifest) means a tap with the app already open
     * arrives at [onNewIntent] rather than in a second copy of this activity,
     * so this has to be state the composition can see change.
     */
    private val pendingThread = mutableStateOf<Long?>(null)

    /** A notification about a scheduled message asked for the Scheduled screen (step 2.6c). State for the reason
     * [pendingThread] is. */
    private val pendingScheduled = mutableStateOf(false)

    /**
     * The message another app asked us to write, until the nav graph has opened
     * the composer for it. State for the same reason [pendingThread] is: with
     * `singleTop`, a second `SENDTO` arrives at [onNewIntent] while this screen
     * is already composed.
     */
    private val pendingCompose = mutableStateOf<ComposeRequest?>(null)

    /**
     * The app came back to the front. Whether it has been away longer than the grace period is decided here, and
     * only here and in [onStop] (FR-P1, ADR-0027): the lock is a property of this activity's screen, never of the
     * process.
     */
    override fun onStart() {
        super.onStart()
        (application as SmsOrganizerApp).container.appLock.onForegrounded()
    }

    /**
     * The app went out of sight, the screen turning off included. **Not** for a configuration change: a rotation
     * stops and restarts this activity and is not the user leaving, which with "every time" chosen would lock
     * the app each time the phone was turned.
     */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) (application as SmsOrganizerApp).container.appLock.onBackgrounded()
    }

    override fun onResume() {
        super.onResume()
        // The first launch runs before the user has made this the default SMS
        // app, when the provider refuses the scan; the resume that follows the
        // role dialog is the one that can succeed. A no-op while a scan is
        // queued, running, or done.
        val container = (application as SmsOrganizerApp).container
        container.applicationScope.launch(Dispatchers.IO) { container.scheduleInboxScan() }

        // Below Android 12 nothing tells us when a call starts or ends (FR-S10):
        // coming back to the app is when the warning has to be right.
        container.callState.refresh()
    }

    /**
     * Any touch or key on the screen, which is the other moment the call state is
     * re-read (NFR-5: "user action" is a trigger, a timer is not). Hanging up and
     * then scrolling clears the warning within a gesture, with no polling.
     */
    override fun onUserInteraction() {
        super.onUserInteraction()
        (application as SmsOrganizerApp).container.callState.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The scheme only. The intent's data holds the recipient's number, which
        // CLAUDE.md forbids logging.
        Log.i(TAG, "started with action=${intent?.action} scheme=${intent?.data?.scheme}")

        pendingThread.value = threadToOpen(intent)
        pendingScheduled.value = scheduledRequested(intent)
        pendingCompose.value = composeToOpen(intent)

        val container = (application as SmsOrganizerApp).container
        container.stageTrace.stage(PerfStage.ActivityCreated, 0L)

        watchLockSettings(container)

        val authenticator =
            BiometricAppAuthenticator(this, title = getString(R.string.lock_prompt_title))

        setContent {
            // The user's Light/Dark/Follow-the-system choice, wrapped around
            // everything below it (FR-U1, step 1.8).
            SmsOrganizerAppTheme(container.settingsRepository) {
                AppLockGate(container.appLock, container.lockCapability, authenticator) {
                    CallStateProvider(container.callState, container.otpMasking) {
                        Surface(modifier = Modifier.fillMaxSize()) {
                            val viewModel: OnboardingViewModel =
                                viewModel(
                                    factory =
                                        viewModelFactory {
                                            initializer { OnboardingViewModel(container.defaultSmsApp) }
                                        },
                                )

                            // Coming back from the role dialog is itself a resume, and
                            // The role is re-read on every resume (below), so the result
                            // carries nothing we need. The launcher exists only so the
                            // dialog can be started from inside the app.
                            val roleRequest =
                                rememberLauncherForActivityResult(
                                    ActivityResultContracts.StartActivityForResult(),
                                ) { }

                            val onboarding by viewModel.uiState.collectAsStateWithLifecycle()

                            // docs/02 §4.5: the role is re-read on EVERY resume, in either state, as well as by
                            // the broadcast. This sits outside the `if` below on purpose: the state that matters
                            // most is the app being default, and the only other re-read was inside
                            // `OnboardingRoute`, which is composed only when it is not. Losing the role usually
                            // revokes the SMS permissions and the platform then kills the process, but that is
                            // the platform's behaviour and not the design: a process that survives must still
                            // fall back to read-only (send and delete off) rather than keep showing the inbox.
                            LifecycleResumeEffect(viewModel) {
                                viewModel.refresh()
                                onPauseOrDispose { }
                            }

                            // `showsInboxWithoutRole` is false in every build that
                            // ships. It is true in the benchmark build, which must not
                            // hold the SMS role (ADR-0006).
                            if (onboarding.isDefaultSmsApp || container.showsInboxWithoutRole) {
                                // Only once the role is held, which is the order docs/02
                                // §4.3 sets out and a Play requirement for the SMS
                                // permissions these sit beside. Each of the three costs
                                // the user something real if it is missing, and the
                                // notifications one costs it silently: Android 13+ drops
                                // every notification with nothing in the log.
                                RequestRuntimePermissions()
                                SmsOrganizerNavHost(
                                    container = container,
                                    openConversation = pendingThread.value,
                                    onConversationOpened = ::conversationOpened,
                                    openScheduled = pendingScheduled.value,
                                    onScheduledOpened = ::scheduledOpened,
                                    openCompose = pendingCompose.value,
                                    onComposeOpened = ::composeOpened,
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
        }
    }

    /**
     * FR-P1 (ADR-0027, TC-LOCK-04): secure until the settings say otherwise, so the first frame of a phone with the
     * lock on cannot be captured. The same collection tells the lock what the settings are, for as long as this
     * activity lives -- also while it is in the background, which is when the grace period is running.
     */
    private fun watchLockSettings(container: AppContainer) {
        window.keepSecure(true)
        lifecycleScope.launch {
            container.settingsRepository.appLock.collect { lock ->
                container.appLock.updateSettings(lock)
                window.keepSecure(lock.enabled)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // So that getIntent() and this screen agree about which intent is
        // current: a configuration change re-runs onCreate against it.
        setIntent(intent)
        pendingThread.value = threadToOpen(intent)
        pendingScheduled.value = scheduledRequested(intent)
        pendingCompose.value = composeToOpen(intent)
    }

    /**
     * Clears the request, including from the intent itself -- a configuration
     * change re-reads the intent in `onCreate`, and without this a rotation
     * after backing out of the conversation would open it again.
     */
    private fun conversationOpened() {
        pendingThread.value = null
        intent?.removeExtra(EXTRA_THREAD_ID)
    }

    private fun scheduledOpened() {
        pendingScheduled.value = false
        intent?.removeExtra(EXTRA_OPEN_SCHEDULED)
    }

    /**
     * Clears the request, including from the intent itself, so that a rotation
     * after backing out of the composer does not open it again. The whole
     * intent is replaced rather than stripped of an extra: what carried the
     * request is the action and the data URI, not an extra we can remove.
     */
    private fun composeOpened() {
        pendingCompose.value = null
        setIntent(Intent(Intent.ACTION_MAIN))
    }

    companion object {
        // docs/08 §5: SmsOrg/<Component> tags.
        private const val TAG = "SmsOrg/Ui"

        private const val EXTRA_THREAD_ID = "app.smsorganizer.extra.THREAD_ID"
        private const val EXTRA_OPEN_SCHEDULED = "app.smsorganizer.extra.OPEN_SCHEDULED"

        /** Nothing a thread id can be, so a missing extra is distinguishable. */
        private const val NO_THREAD = -1L

        /**
         * The explicit intent a notification carries (docs/02 §4.2 wants the
         * component set), built here rather than in `core:notifications` because
         * that module cannot name this class (docs/03 §1).
         */
        fun conversationIntent(
            context: Context,
            threadId: Long,
        ): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_THREAD_ID, threadId)

        /** What "Unlock to send" opens: the composer holding the words that were not sent (ADR-0049). */
        fun composeIntent(
            context: Context,
            recipient: String,
            body: String,
        ): Intent =
            Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", recipient, null), context, MainActivity::class.java)
                .putExtra("sms_body", body)

        /** What a notification about a scheduled message that did not go opens (step 2.6c). */
        fun scheduledIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_SCHEDULED, true)

        fun scheduledRequested(intent: Intent?): Boolean = intent?.getBooleanExtra(EXTRA_OPEN_SCHEDULED, false) == true

        /**
         * The message a `SENDTO`, a `SEND` or a shared text asked us to write
         * (FR-M8), or null for any other intent -- a launch, or a notification
         * tap, both of which carry no recipient and no body.
         */
        fun composeToOpen(intent: Intent?): ComposeRequest? =
            when (intent?.action) {
                Intent.ACTION_SENDTO, Intent.ACTION_SEND -> ComposeRequestFromIntent.parse(intent)
                else -> null
            }

        /** The thread [conversationIntent] asked for, or null for any other intent. */
        fun threadToOpen(intent: Intent?): Long? =
            intent
                ?.getLongExtra(EXTRA_THREAD_ID, NO_THREAD)
                ?.takeIf { threadId -> threadId != NO_THREAD }
    }
}
