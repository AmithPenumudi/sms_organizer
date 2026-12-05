package app.smsorganizer.feature.conversation.components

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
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
import app.smsorganizer.core.model.Sim
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.R

/**
 * The composer at the bottom of a thread (FR-M3): the SIM, the box and the
 * button.
 *
 * Stateless like everything else on this screen (docs/03 §2), with one
 * exception that is genuinely local: whether the SIM menu is open. Nothing
 * outside this bar can see that, nothing needs to survive a rotation with it,
 * and routing it through the ViewModel would put a piece of Compose's own
 * plumbing in the UI state.
 *
 * @param sims the SIMs to choose between. Fewer than two and no chooser is
 *   drawn at all -- "SIM 1" on a phone with one SIM is a control that does
 *   nothing (FR-M4).
 * @param selectedSim the SIM the next message goes out on, or null when the
 *   platform's default is being used and there is nothing to name.
 * @param canSend false for an empty draft, or for a thread with nobody to reply
 *   to. Android divides an empty body into zero parts, so a message sent from
 *   one would never be reported on and would sit on "Sending" for ever
 *   (`SendMessage`).
 */
@Composable
internal fun SendBar(
    draft: String,
    canSend: Boolean,
    sims: List<Sim>,
    selectedSim: Sim?,
    onDraftChange: (String) -> Unit,
    onSelectSim: (Int) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
                modifier = Modifier.weight(1f).testTag(ConversationTestTags.DRAFT),
                placeholder = { Text(stringResource(R.string.conversation_draft_hint)) },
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
                keyboardOptions =
                    androidx.compose.foundation.text
                        .KeyboardOptions(imeAction = ImeAction.None),
            )

            val send = stringResource(R.string.conversation_send)
            FilledIconButton(
                onClick = onSend,
                enabled = canSend,
                modifier =
                    Modifier
                        .size(SEND_BUTTON)
                        .testTag(ConversationTestTags.SEND),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = send,
                )
            }
        }
    }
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
private fun SimChooser(
    sims: List<Sim>,
    selectedSim: Sim?,
    onSelectSim: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val choose = stringResource(R.string.conversation_choose_sim)

    TextButton(
        onClick = { open = true },
        modifier =
            Modifier
                .testTag(ConversationTestTags.SIM_PICKER)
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
                modifier = Modifier.testTag(ConversationTestTags.simOption(sim.subscriptionId)),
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

/**
 * The carrier's name for a SIM, or its slot where the platform gave no name.
 *
 * The slot is counted from 0 and the user counts from 1: the SIM in slot 0 is
 * the one their phone's Settings calls SIM 1 (`Sim.slotIndex`).
 */
@Composable
private fun simLabel(sim: Sim): String =
    sim.displayName.ifBlank { stringResource(R.string.conversation_sim_slot, sim.slotIndex + 1) }

private val BAR_ELEVATION = 3.dp
private val FIELD_CORNER = 24.dp
private val SEND_BUTTON = 48.dp
private val SIM_DOT = 10.dp
private const val MAX_DRAFT_LINES = 5
