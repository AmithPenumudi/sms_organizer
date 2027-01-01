package app.smsorganizer.feature.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.CallWarningBanner
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.components.MessageComposer
import app.smsorganizer.core.designsystem.components.ScheduleNoticeBar
import app.smsorganizer.core.model.Sim

/**
 * A message to somebody who is not already a thread (FR-M8): who it is for, and
 * what it says.
 *
 * Stateless, as docs/03 §2 requires: state in, events out, no ViewModel here.
 *
 * The composer at the bottom is the shared one, the same component the
 * conversation screen puts under a thread -- so the SIM picker, the hint and
 * the button behave identically whether the user is replying or starting
 * something new.
 *
 * Nothing fills the space between the recipient and the composer: there is no
 * thread to show yet. The recipient is typed, pasted, filled in by a `SENDTO`,
 * or chosen with the icon in the box, which opens the system's contact picker
 * (FR-M7, step 2.44).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposeScreen(
    state: ComposeUiState,
    onBack: () -> Unit,
    onRecipientChange: (String) -> Unit,
    onDraftChange: (String) -> Unit,
    onSelectSim: (Int) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    onSchedule: ((Long) -> Unit)? = null,
    exactAllowed: () -> Boolean = { true },
    onOpenExactSettings: () -> Unit = {},
    onDismissScheduleNotice: () -> Unit = {},
    onPickContact: () -> Unit = {},
    onOpenFailed: () -> Unit = {},
    now: () -> Long = System::currentTimeMillis,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.compose_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag(ComposeTestTags.BACK),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            // The only thing in this bar with no text of its
                            // own, so it carries the description TalkBack reads
                            // (TC-UI-03). AutoMirrored so it points the right
                            // way in a right-to-left locale.
                            contentDescription = stringResource(R.string.compose_back),
                        )
                    }
                },
            )
        },
        bottomBar = {
            MessageComposer(
                draft = state.draft,
                canSend = state.canSend,
                sims = state.sims,
                selectedSim = state.sendingSim,
                onDraftChange = onDraftChange,
                onSelectSim = onSelectSim,
                onSend = onSend,
                onSchedule = onSchedule,
                exactAllowed = exactAllowed,
                onOpenExactSettings = onOpenExactSettings,
                now = now,
            )
        },
        snackbarHost = { ScheduleNoticeBar(state.scheduleNotice, now(), onDismissScheduleNotice) },
    ) { insets ->
        Column(modifier = Modifier.padding(insets).fillMaxSize()) {
            // FR-S10: a forwarded message can be a one-time code, and forwarding one
            // is exactly what a caller on the phone asks for.
            CallWarningBanner()
            RecipientField(state, onRecipientChange, onPickContact)
            state.sendFailure?.let { SendFailureNotice(it, onOpenFailed) }
        }
    }
}

/** A send that failed (step 2.33): in words, where it was asked for, until the next try. */
@Composable
private fun SendFailureNotice(
    failure: SendFailure,
    onOpenFailed: () -> Unit,
) {
    val stored = failure is SendFailure.Stored
    val words =
        when {
            failure !is SendFailure.Stored -> R.string.compose_send_failed_unsaved
            failure.retryNow -> R.string.compose_send_failed_stored
            else -> R.string.compose_send_failed_stored_later
        }
    Text(
        text = stringResource(words),
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = 16.dp).testTag(ComposeTestTags.SEND_FAILURE),
    )
    if (stored) {
        TextButton(
            onClick = onOpenFailed,
            modifier = Modifier.padding(horizontal = 8.dp).testTag(ComposeTestTags.OPEN_FAILED),
        ) {
            Text(stringResource(R.string.compose_open_failed))
        }
    }
}

/** The "To" box, with the way into the contact picker at its end. */
@Composable
private fun RecipientField(
    state: ComposeUiState,
    onRecipientChange: (String) -> Unit,
    onPickContact: () -> Unit,
) {
    OutlinedTextField(
        value = state.recipient,
        onValueChange = onRecipientChange,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(ComposeTestTags.RECIPIENT),
        label = { Text(stringResource(R.string.compose_recipient_hint)) },
        // One line, because a phone number is one line, and a pasted
        // number with a newline in it would otherwise grow the box.
        singleLine = true,
        trailingIcon = {
            IconButton(onClick = onPickContact, modifier = Modifier.testTag(ComposeTestTags.PICK_CONTACT)) {
                Icon(
                    imageVector = Icons.Filled.Person,
                    contentDescription = stringResource(R.string.compose_pick_contact),
                )
            }
        },
        supportingText =
            if (state.contactPickFailed) {
                { Text(stringResource(R.string.compose_pick_contact_failed)) }
            } else {
                null
            },
        // The phone keypad, which is what a number is typed on. An SMS
        // cannot be addressed to a name or a short code the user types:
        // the alphanumeric senders in their inbox (DLT headers) cannot
        // be replied to at all.
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
    )
}

@Preview(name = "New message", showBackground = true)
@Composable
private fun ComposeScreenPreview() {
    SmsOrganizerTheme(dynamicColor = false) {
        ComposeScreen(
            state =
                ComposeUiState(
                    recipient = "+919876500000",
                    draft = "Are you free this evening?",
                    sims =
                        listOf(
                            Sim(subscriptionId = 3, displayName = "Jio", slotIndex = 0),
                            Sim(subscriptionId = 8, displayName = "Airtel", slotIndex = 1),
                        ),
                    sendingSubscriptionId = 3,
                ),
            onBack = {},
            onRecipientChange = {},
            onDraftChange = {},
            onSelectSim = {},
            onSend = {},
        )
    }
}
