package app.smsorganizer.core.designsystem.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.smsorganizer.core.designsystem.R
import app.smsorganizer.core.model.Sim

/**
 * The carrier's name for a SIM, or its slot where the platform gave no name.
 *
 * Here rather than in either screen because both name SIMs and must agree: the
 * composer's picker and the badge under a sent bubble have to read the same way
 * for the badge to tell the user anything about the picker.
 *
 * The slot is counted from 0 and the user counts from 1: the SIM in slot 0 is
 * the one their phone's Settings calls SIM 1 ([Sim.slotIndex]). The fallback is
 * words, which is why it is here and not on [Sim] -- the model deliberately
 * leaves a blank name blank.
 */
@Composable
fun simLabel(sim: Sim): String = sim.displayName.ifBlank { stringResource(R.string.sim_slot, sim.slotIndex + 1) }
