package app.smsorganizer.core.designsystem.components

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.R
import app.smsorganizer.core.designsystem.fireAtFrom
import app.smsorganizer.core.designsystem.utcMidnightOf
import java.time.Instant
import java.time.ZoneId

/**
 * Picking the time a message is sent (FR-M21, step 2.6b): a day, then a time, in two steps because that is what
 * Material's own pickers are -- a calendar and a clock do not share a dialog on a phone.
 *
 * **Only a time that has not passed can be confirmed**: the day picker offers today onward, and a time earlier today
 * says so and leaves the button disabled, so nothing is scheduled for a moment that is already gone (the use case
 * refuses
 * it too, and this is the screen saying why).
 *
 * **When exact alarms are not allowed the dialog says so, here, before the user commits** ([exactAllowed],
 * ADR-0024): the
 * message is still scheduled, within a few minutes of the time, and a button takes them to the system page that
 * fixes it.
 *
 * @param initialAt where the pickers start, epoch milliseconds: the existing time when editing, a sensible default
 * when not.
 * @param now epoch milliseconds, passed in so a test is not at the mercy of the clock (docs/03 §4).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchedulePickerDialog(
    initialAt: Long,
    now: Long,
    exactAllowed: Boolean,
    onOpenExactSettings: () -> Unit,
    onConfirm: (Long) -> Unit,
    onDismiss: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    var choosingTime by rememberSaveable { mutableStateOf(false) }
    val today = utcMidnightOf(now, zone)
    val dateState =
        rememberDatePickerState(
            initialSelectedDateMillis = utcMidnightOf(initialAt, zone),
            selectableDates =
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= today
                },
        )
    val initial = Instant.ofEpochMilli(initialAt).atZone(zone)
    val timeState =
        rememberTimePickerState(
            initialHour = initial.hour,
            initialMinute = initial.minute,
            is24Hour = DateFormat.is24HourFormat(LocalContext.current),
        )

    if (!choosingTime) {
        PickDayDialog(dateState, onNext = { choosingTime = true }, onDismiss = onDismiss)
    } else {
        val chosen = dateState.selectedDateMillis?.let { fireAtFrom(it, timeState.hour, timeState.minute, zone) }
        PickTimeDialog(
            timeState = timeState,
            inThePast = chosen == null || chosen <= now,
            exactAllowed = exactAllowed,
            onOpenExactSettings = onOpenExactSettings,
            onConfirm = { chosen?.let(onConfirm) },
            onBack = { choosingTime = false },
            onDismiss = onDismiss,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickDayDialog(
    dateState: DatePickerState,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
) {
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = onNext,
                enabled = dateState.selectedDateMillis != null,
                modifier = Modifier.testTag(ComposerTestTags.PICKER_DATE_NEXT),
            ) { Text(stringResource(R.string.schedule_next)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.schedule_cancel)) } },
    ) {
        DatePicker(
            state = dateState,
            title = { Text(stringResource(R.string.schedule_pick_date), Modifier.padding(16.dp)) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickTimeDialog(
    timeState: TimePickerState,
    inThePast: Boolean,
    exactAllowed: Boolean,
    onOpenExactSettings: () -> Unit,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.schedule_pick_time)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // **The dial does not survive a large font** (step 2.39, TC-UI-19): its
                // a.m./p.m. toggle is clipped, and the dial's own height pushes everything
                // below it -- including the exact-times notice -- off the bottom of the
                // dialog, where it is reachable only by scrolling (TC-UI-20).
                //
                // So above "Larger" the dial is replaced by the keyboard entry, which is the
                // remedy Material names for constrained space. It is shorter, and its
                // a.m./p.m. control is a segmented button that grows with the text instead of
                // a fixed-height toggle that crops it. The threshold is 1.3 because that is
                // Android's "Larger" step; 1.0 and 1.15 keep the dial.
                //
                // Read from the density and not from `LocalConfiguration`: the density is where
                // Compose carries the font scale, and it is what a caller -- or a test -- can
                // override.
                if (LocalDensity.current.fontScale >= COMPACT_PICKER_FONT_SCALE) {
                    TimeInput(state = timeState)
                } else {
                    TimePicker(state = timeState)
                }
                if (!exactAllowed) ExactNotice(onOpenExactSettings)
                if (inThePast) {
                    Text(
                        text = stringResource(R.string.schedule_in_the_past),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().testTag(ComposerTestTags.PICKER_PAST),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !inThePast,
                modifier = Modifier.testTag(ComposerTestTags.PICKER_CONFIRM),
            ) { Text(stringResource(R.string.schedule_confirm)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onBack) { Text(stringResource(R.string.schedule_back)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.schedule_cancel)) }
            }
        },
    )
}

/** Said before the user commits, with the way to fix it: the message is still scheduled either way (ADR-0024). */
@Composable
fun ExactNotice(onOpenSettings: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag(ComposerTestTags.PICKER_EXACT_NOTICE)) {
        Text(text = stringResource(R.string.schedule_not_exact), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onOpenSettings, modifier = Modifier.testTag(ComposerTestTags.PICKER_EXACT_SETTINGS)) {
            Text(stringResource(R.string.schedule_allow_exact))
        }
    }
}

/**
 * The font scale above which the time dial is replaced by keyboard entry (step 2.39).
 *
 * 1.3 is Android's "Larger" step. The owner's report was at the largest setting, where the dial
 * clips; "Larger" is where the dialog first stops fitting, so the switch happens there rather
 * than waiting for the setting that was reported.
 */
private const val COMPACT_PICKER_FONT_SCALE = 1.3f
