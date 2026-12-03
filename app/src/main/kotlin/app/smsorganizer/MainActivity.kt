package app.smsorganizer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource

/**
 * Phase 0.1 skeleton entry point. It exists so the build, CI and the app's
 * launch path can be verified end to end; the real inbox arrives in phase 1.2
 * (see docs/06-implementation-plan.md).
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Text(text = stringResource(R.string.skeleton_greeting))
            }
        }
    }
}
