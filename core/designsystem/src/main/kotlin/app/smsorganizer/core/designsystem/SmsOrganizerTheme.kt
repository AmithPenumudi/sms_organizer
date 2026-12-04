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

/**
 * The app's Material 3 theme: dynamic colour on Android 12+ and a dark theme
 * that follows the system (docs/10 §5.1).
 *
 * Deliberately minimal. It exists because phase 1.1 has a real screen to render
 * (onboarding) and every screen needs one theme rather than a bare
 * `MaterialTheme` per call site. Brand colours, typography and the shared
 * components this module is meant to hold (docs/03 §1) arrive with the inbox in
 * phase 1.2, which is the first step that has a design to hold them to.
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
