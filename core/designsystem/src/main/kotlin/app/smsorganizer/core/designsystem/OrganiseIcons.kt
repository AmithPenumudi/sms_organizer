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
