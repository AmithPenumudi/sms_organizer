package app.smsorganizer.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * The two icons organising needs, which `material-icons-core` -- the only icon set this app
 * depends on -- does not have: archive and a pin (step 2.5a). Material's own 24 dp paths, drawn
 * here rather than pulling in the extended set, which is several megabytes of icons for two.
 *
 * Neither carries a description: an icon says nothing to TalkBack on its own, so the caller that
 * draws one names what it does.
 */
object OrganiseIcons {
    val Archive: ImageVector by lazy {
        icon(
            "Archive",
            "M20.54,5.23l-1.39,-1.68C18.88,3.21 18.47,3 18,3H6c-0.47,0 -0.88,0.21 -1.16,0.55L3.46,5.23" +
                "C3.17,5.57 3,6.02 3,6.5V19c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V6.5c0,-0.48 -0.17,-0.93 " +
                "-0.46,-1.27zM12,17.5L6.5,12H10v-2h4v2h3.5L12,17.5zM5.12,5l0.81,-1h12l0.94,1H5.12z",
        )
    }

    val Pin: ImageVector by lazy {
        icon(
            "Pin",
            "M16,9V4h1c0.55,0 1,-0.45 1,-1c0,-0.55 -0.45,-1 -1,-1H7C6.45,2 6,2.45 6,3c0,0.55 0.45,1 1,1h1v5" +
                "c0,1.66 -1.34,3 -3,3v2h5.97v7l1,1l1,-1v-7H19v-2C17.34,12 16,10.66 16,9z",
        )
    }

    /** A clock: the *schedule* action beside send (FR-M21, step 2.6b). */
    val Schedule: ImageVector by lazy {
        icon(
            "Schedule",
            "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 " +
                "-8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8zM12.5,7H11v6l5.25,3.15 0.75,-1.23 -4.5,-2.67z",
        )
    }

    /** A bell with a slash: the mark of a muted conversation (FR-M19). */
    val Muted: ImageVector by lazy {
        icon(
            "Muted",
            "M20,18.69L7.84,6.14 5.27,3.49 4,4.76l2.8,2.8v0.01c-0.52,0.99 -0.8,2.16 -0.8,3.42v5l-2,2v1h13.73l2,2" +
                "L21,19.72l-1,-1.03zM12,22c1.11,0 2,-0.89 2,-2h-4c0,1.11 0.89,2 2,2zM18,14.68L18,11c0,-3.08 " +
                "-1.63,-5.64 -4.5,-6.32L13.5,4c0,-0.83 -0.67,-1.5 -1.5,-1.5s-1.5,0.67 -1.5,1.5v0.68c-0.15,0.03 " +
                "-0.29,0.08 -0.42,0.12 -0.1,0.03 -0.2,0.07 -0.3,0.11h-0.01c-0.01,0 -0.01,0 -0.02,0.01 -0.23,0.09 " +
                "-0.45,0.2 -0.66,0.31 -0.01,0 -0.01,0.01 -0.02,0.01 -0.01,0 -0.01,0 -0.02,0.01 -0.4,0.23 -0.77,0.5 " +
                "-1.1,0.8l10.26,10.26 0.41,0.41L18,14.68z",
        )
    }

    private fun icon(
        name: String,
        pathData: String,
    ): ImageVector =
        ImageVector
            .Builder(
                name = name,
                defaultWidth = ICON_SIZE.dp,
                defaultHeight = ICON_SIZE.dp,
                viewportWidth = ICON_SIZE,
                viewportHeight = ICON_SIZE,
            ).addPath(
                pathData = PathParser().parsePathString(pathData).toNodes(),
                fill = SolidColor(Color.Black),
            ).build()

    private const val ICON_SIZE = 24f
}
