package app.smsorganizer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.isDarkTheme
import app.smsorganizer.core.domain.SettingsRepository
import app.smsorganizer.core.model.ThemePreference

/**
 * [SmsOrganizerTheme] with the user's own choice in it (FR-U1, step 1.8).
 *
 * This is the one place the preference is read, and it is here rather than
 * inside the design system because that module may not see `core:domain`
 * (docs/03 §1) -- it is handed a `Boolean`, not a repository.
 *
 * **It is one composable above the whole app on purpose.** The preference
 * reaches every screen by being the theme they are all drawn inside, so
 * choosing Dark in Settings recolours the Settings screen, the inbox behind it
 * and anything opened afterwards, with no activity recreated and nothing
 * restarted (**TC-THEME-01**). That is also why it is not a parameter threaded
 * through the nav graph: a screen that could be given the wrong theme is a
 * screen that eventually is.
 *
 * `collectAsStateWithLifecycle` stops collecting below `STARTED` and re-reads on
 * resume, so the app comes back in whatever theme it should be in even if the
 * choice changed while it was away.
 *
 * [ThemePreference.FOLLOW_SYSTEM] is the initial value because it is FR-U1's
 * default, and the frame before DataStore answers is the cost named in
 * [app.smsorganizer.feature.settings.SettingsUiState] and docs/07 §7.2 row 1.8-a.
 */
@Composable
internal fun SmsOrganizerAppTheme(
    settings: SettingsRepository,
    content: @Composable () -> Unit,
) {
    val theme by settings.theme.collectAsStateWithLifecycle(initialValue = ThemePreference.FOLLOW_SYSTEM)

    SmsOrganizerTheme(darkTheme = isDarkTheme(theme), content = content)
}
