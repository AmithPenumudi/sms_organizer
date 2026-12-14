package app.smsorganizer.core.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.OrganiseIcons
import app.smsorganizer.core.designsystem.R
import app.smsorganizer.core.model.Sim

/**
 * Where a message is written (FR-M3): the SIM, the box and the button.
 *
 * Shared, because two screens compose a message and neither may import the
 * other (docs/03 §1): the conversation screen puts it under a thread, and the
 * new-message screen under a recipient field. It arrived here in step 1.4e, out
 * of `feature:conversation`, when the second of those was built -- the
 * alternative was the SIM picker written twice.
 *
 * Stateless like the screens that hold it (docs/03 §2), with one exception that
 * is genuinely local: whether the SIM menu is open. Nothing outside this bar
 * can see that, nothing needs to survive a rotation with it, and routing it
 * through a ViewModel would put a piece of Compose's own plumbing in the UI
 * state.
 *
 * @param sims the SIMs to choose between. Fewer than two and no chooser is
 *   drawn at all -- "SIM 1" on a phone with one SIM is a control that does
 *   nothing (FR-M4).
 * @param selectedSim the SIM the next message goes out on, or null when the
 *   platform's default is being used and there is nothing to name.
 * @param onSchedule when not null, a clock beside send opens the picker and reports the chosen time (FR-M21, step
 * 2.6b).
 *   It is enabled exactly when [canSend] is: a message that cannot be sent now cannot be sent later. Null on a
 *   screen that
 *   cannot schedule (the app is not the default SMS app).
 * @param canSend false for an empty draft, or when there is nobody to send to.
 *   Android divides an empty body into zero parts, so a message sent from one
 *   would never be reported on and would sit on "Sending" for ever
 *   (`SendMessage`).
 */
@Composable
fun MessageComposer(
    draft: String,
    canSend: Boolean,
    sims: List<Sim>,
    selectedSim: Sim?,
    onDraftChange: (String) -> Unit,
    onSelectSim: (Int) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    onSchedule: ((Long) -> Unit)? = null,
    exactAllowed: () -> Boolean = { true },
    onOpenExactSettings: () -> Unit = {},
    now: () -> Long = System::currentTimeMillis,
) {
    var picking by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier.fillMaxWidth(),
        // A thread scrolls under the composer, so the bar needs a surface of its
        // own or the last bubble reads as part of it.
        tonalElevation = BAR_ELEVATION,
    ) {
        Row(
            modifier =
                Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (sims.size > 1) {
                SimChooser(
                    sims = sims,
                    selectedSim = selectedSim,
                    onSelectSim = onSelectSim,
                )
            }

            OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                modifier = Modifier.weight(1f).testTag(ComposerTestTags.DRAFT),
                placeholder = { Text(stringResource(R.string.composer_draft_hint)) },
                // A message can be several lines, and the composer grows to a
                // few of them before it scrolls instead of pushing the thread
                // off the screen.
                maxLines = MAX_DRAFT_LINES,
                // Rounded rather than a circle: at font scale 2.0 a circular
                // field two lines tall is drawn as an oval, and the text inside
                // loses the corners to it.
                shape = RoundedCornerShape(FIELD_CORNER),
                // No action on the keyboard: Enter is a newline in a message,
                // and the send button is the only thing that sends.
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.None),
            )

            if (onSchedule != null) ScheduleButton(enabled = canSend, onClick = { picking = true })

            FilledIconButton(
                onClick = onSend,
                enabled = canSend,
                modifier =
                    Modifier
                        .size(SEND_BUTTON)
                        .testTag(ComposerTestTags.SEND),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(R.string.composer_send),
                )
            }
        }
    }

    if (picking && onSchedule != null) {
        SchedulePickerHost(
            now = now(),
            exactAllowed = exactAllowed(),
            onOpenExactSettings = onOpenExactSettings,
            onConfirm = {
                picking = false
                onSchedule(it)
            },
            onDismiss = { picking = false },
        )
    }
}

/** The clock beside send (FR-M21, step 2.6b): enabled exactly when send is. */
@Composable
private fun ScheduleButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val schedule = stringResource(R.string.composer_schedule)
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(SEND_BUTTON).testTag(ComposerTestTags.SCHEDULE),
    ) {
        Icon(imageVector = OrganiseIcons.Schedule, contentDescription = schedule)
    }
}

/** Starts an hour from [now], which is what "later" most often means. */
@Composable
private fun SchedulePickerHost(
    now: Long,
    exactAllowed: Boolean,
    onOpenExactSettings: () -> Unit,
    onConfirm: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    SchedulePickerDialog(
        initialAt = now + DEFAULT_DELAY_MS,
        now = now,
        exactAllowed = exactAllowed,
        onOpenExactSettings = onOpenExactSettings,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/**
 * Which SIM to send on, as a button showing the current one and a menu of the
 * rest.
 *
 * A menu rather than a toggle, because a phone can hold more than two
 * subscriptions -- an eSIM profile beside two physical SIMs -- and a toggle
 * would silently only ever reach the first two.
 */
@Composable
fun SimChooser(
    sims: List<Sim>,
    selectedSim: Sim?,
    onSelectSim: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val choose = stringResource(R.string.composer_choose_sim)

    TextButton(
        onClick = { open = true },
        modifier =
            Modifier
                .testTag(ComposerTestTags.SIM_PICKER)
                // The button's text is "SIM 1", which says what it is showing
                // but not what tapping it does (NFR-7).
                .semantics { contentDescription = choose },
    ) {
        SimDot(colour = selectedSim?.colour)
        Spacer(Modifier.width(4.dp))
        Text(
            text = selectedSim?.let { simLabel(it) } ?: choose,
            style = MaterialTheme.typography.labelLarge,
        )
    }

    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        sims.forEach { sim ->
            DropdownMenuItem(
                text = { Text(simLabel(sim)) },
                onClick = {
                    open = false
                    onSelectSim(sim.subscriptionId)
                },
                modifier = Modifier.testTag(ComposerTestTags.simOption(sim.subscriptionId)),
                leadingIcon = { SimDot(colour = sim.colour) },
            )
        }
    }
}

/**
 * The system's own colour for a SIM, where it gave one. Nothing is drawn
 * otherwise: a dot in a colour we invented would claim to match the SIM colours
 * in Settings when it does not.
 */
@Composable
private fun SimDot(colour: Int?) {
    colour ?: return

    Surface(
        modifier = Modifier.size(SIM_DOT).clip(CircleShape),
        color = Color(colour),
        content = {},
    )
}

/** The picker starts an hour ahead, on the hour's own minutes, because "in a bit" is what most people mean. */
private const val DEFAULT_DELAY_MS = 60L * 60 * 1_000
private val BAR_ELEVATION = 3.dp
private val FIELD_CORNER = 24.dp
private val SEND_BUTTON = 48.dp
private val SIM_DOT = 10.dp
private const val MAX_DRAFT_LINES = 5
