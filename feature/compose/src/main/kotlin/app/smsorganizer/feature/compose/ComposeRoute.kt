package app.smsorganizer.feature.compose

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.ContactsContract
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.designsystem.openExactAlarmSettings

/**
 * Wires [ComposeViewModel] to [ComposeScreen] (docs/03 §2).
 *
 * @param onBack navigation, which is the composition root's job.
 * @param onSent the thread a sent message landed in, for the graph to open. The
 *   user wrote to a number, not to a thread, and only the provider can say
 *   which thread that number belongs to -- so where to go next is not known
 *   until the message has been written.
 */
@Composable
fun ComposeRoute(
    viewModel: ComposeViewModel,
    onBack: () -> Unit,
    onSent: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sentThreadId by viewModel.sentThreadId.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(sentThreadId) {
        sentThreadId?.let { threadId ->
            // Cleared as well as acted on, because this is a one-shot event
            // held as state: left set, it would fire again on the next
            // recomposition and ask for the same thread twice. Which of the two
            // calls comes first makes no difference -- nothing between them
            // suspends -- so the clear is written first to keep the pair
            // readable as "take it, then use it".
            viewModel.onThreadOpened()
            onSent(threadId)
        }
    }

    // The system's picker, for one phone number (step 2.44). It grants a read of the chosen row, so no permission
    // of this app's is involved and a refused `READ_CONTACTS` changes nothing here.
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            result.data?.data?.takeIf { result.resultCode == Activity.RESULT_OK }?.let {
                viewModel.onContactPicked(it.toString())
            }
        }

    ComposeScreen(
        state = state,
        onBack = onBack,
        onRecipientChange = viewModel::onRecipientChange,
        onDraftChange = viewModel::onDraftChange,
        onSelectSim = viewModel::onSelectSim,
        onSend = viewModel::onSend,
        onSchedule = viewModel::onSchedule,
        exactAllowed = viewModel::canScheduleExact,
        onOpenExactSettings = { openExactAlarmSettings(context) },
        onDismissScheduleNotice = viewModel::onScheduleNoticeDismissed,
        onPickContact = {
            try {
                picker.launch(Intent(Intent.ACTION_PICK).setType(ContactsContract.CommonDataKinds.Phone.CONTENT_TYPE))
            } catch (noPicker: ActivityNotFoundException) {
                Log.w("SmsOrg/Ui", "no contact picker", noPicker)
                viewModel.onContactPicked(null)
            }
        },
        onOpenFailed = viewModel::onOpenFailed,
        modifier = modifier,
    )
}
