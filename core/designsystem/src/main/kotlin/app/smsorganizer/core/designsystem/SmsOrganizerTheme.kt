package app.smsorganizer.core.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import app.smsorganizer.core.model.ThemePreference

/**
 * The app's Material 3 theme: dynamic colour on Android 12+ and a dark theme
 * that, by default, follows the system (docs/10 §5.1).
 *
 * Deliberately minimal. It exists because phase 1.1 has a real screen to render
 * (onboarding) and every screen needs one theme rather than a bare
 * `MaterialTheme` per call site. Brand colours, typography and the shared
 * components this module is meant to hold (docs/03 §1) arrive with the inbox in
 * phase 1.2, which is the first step that has a design to hold them to.
 *
 * @param darkTheme whether to draw dark, which since step 1.8 the user decides:
 *   the composition root collects their [ThemePreference] and passes
 *   [isDarkTheme] of it (FR-U1). The default is still the system's own setting,
 *   which is what a preview, a screenshot baseline and FR-U1's own default all
 *   want -- and what makes this parameter a `Boolean` rather than a
 *   [ThemePreference]: this module may not see `core:domain`, so it cannot read
 *   a preference, only be handed the answer (docs/03 §1).
 */
@Composable
fun SmsOrganizerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }

            darkTheme -> {
                darkColorScheme()
            }

            else -> {
                lightColorScheme()
            }
        }

    MaterialTheme(colorScheme = colorScheme, content = content)
}

/**
 * The user's choice (FR-U1), turned into the one question [SmsOrganizerTheme]
 * asks: dark or not.
 *
 * `@Composable` because [ThemePreference.FOLLOW_SYSTEM] has to *keep* following:
 * [isSystemInDarkTheme] reads the configuration, so a phone switching to dark
 * while the app is open recomposes this and the theme with it
 * (**TC-THEME-03**). A `when` over a value read once would answer correctly and
 * then stop.
 *
 * In this module rather than beside the screen that sets the preference, for the
 * reason `formatConversationTimestamp` is here (docs/03 §1): it is the mapping
 * from a choice to a colour scheme, and the colour schemes are here. It is also
 * the one place a mutation can make dark mean light, which is why it is a named
 * function and not three lines inlined at the composition root.
 */
@Composable
fun isDarkTheme(theme: ThemePreference): Boolean =
    when (theme) {
        ThemePreference.LIGHT -> false
        ThemePreference.DARK -> true
        ThemePreference.FOLLOW_SYSTEM -> isSystemInDarkTheme()
    }
