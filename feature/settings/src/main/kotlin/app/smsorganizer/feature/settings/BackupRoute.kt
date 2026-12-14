package app.smsorganizer.feature.settings

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.domain.BackupDestination
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDate

/**
 * Wires [BackupViewModel] to [BackupScreen] and the system file picker (FR-B1, step 2.7a).
 *
 * The picker is `ACTION_CREATE_DOCUMENT`: the user chooses where, which is why no storage permission is asked for
 * (NFR-1, ADR-0005). It is opened only once the plain-export warning has been accepted.
 */
@Composable
fun BackupRoute(
    viewModel: BackupViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.contentResolver
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(MIME_TYPE)) { uri ->
            if (uri == null) viewModel.onPickerCancelled() else viewModel.onFileChosen(UriDestination(resolver, uri))
        }

    LaunchedEffect(state.phase) {
        if (state.phase is BackupPhase.ChoosingFile) {
            viewModel.onPickerOpened()
            picker.launch(suggestedName())
        }
    }

    BackupScreen(
        state = state,
        onExport = viewModel::onExportRequested,
        onWarningAccepted = viewModel::onWarningAccepted,
        onWarningDeclined = viewModel::onWarningDeclined,
        onDismissResult = viewModel::onDismissed,
        onBack = onBack,
        modifier = modifier,
    )
}

/** `sms-2026-12-14.xml`: a name that says what it is and when, and nothing about who it belongs to. */
private fun suggestedName(): String = "sms-${LocalDate.now()}.xml"

private const val MIME_TYPE = "text/xml"

/**
 * A file the user chose through the picker. [discard] deletes the document the picker created, so that a failed export
 * leaves no file that looks like a backup and is not one. It never throws: the export has already failed and this is
 * the clean-up.
 */
internal class UriDestination(
    private val resolver: ContentResolver,
    private val uri: Uri,
) : BackupDestination {
    override fun open(): OutputStream =
        resolver.openOutputStream(uri, "wt") ?: throw IOException("no stream for the chosen file")

    @Suppress("TooGenericExceptionCaught")
    override suspend fun discard() {
        try {
            DocumentsContract.deleteDocument(resolver, uri)
        } catch (failure: Exception) {
            Log.w(TAG, "could not remove the unfinished export", failure)
        }
    }

    private companion object {
        const val TAG = "SmsOrg/Backup"
    }
}
