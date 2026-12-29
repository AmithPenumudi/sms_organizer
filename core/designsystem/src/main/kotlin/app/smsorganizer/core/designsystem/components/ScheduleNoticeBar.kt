package app.smsorganizer.core.designsystem.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.R
import app.smsorganizer.core.designsystem.formatScheduledTime
import app.smsorganizer.core.model.ScheduleNotice
import kotlinx.coroutines.delay
import java.time.ZoneId

/**
 * What the composer says after Schedule: set for a time, or not set (FR-M21, step 2.6b). Drawn from state, like the
 * undo bars,
 * so a screen rotation does not lose it; it takes itself away after [SHOWN_FOR_MS] by asking [onDismiss].
 */
@Composable
fun ScheduleNoticeBar(
    notice: ScheduleNotice?,
    now: Long,
    onDismiss: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    if (notice == null) return

    LaunchedEffect(notice) {
        delay(SHOWN_FOR_MS)
        onDismiss()
    }
    Snackbar(modifier = Modifier.padding(16.dp).testTag(ComposerTestTags.SCHEDULE_NOTICE)) {
        Text(
            when (notice) {
                is ScheduleNotice.Scheduled -> {
                    stringResource(
                        R.string.schedule_done,
                        formatScheduledTime(
                            notice.fireAt,
                            now,
                            zone,
                            tomorrow = stringResource(R.string.schedule_tomorrow),
                        ),
                    )
                }

                ScheduleNotice.Failed -> {
                    stringResource(R.string.schedule_failed)
                }

                ScheduleNotice.RecipientBlocked -> {
                    stringResource(R.string.recipient_blocked)
                }
            },
        )
    }
}

private const val SHOWN_FOR_MS = 5_000L
