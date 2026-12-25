package app.fresence.ui.room

import android.content.pm.ActivityInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

private const val LARGE_SCREEN_DP = 600

@Composable
internal actual fun KeepScreenTurn(turn: ScreenTurn) {
    val activity = LocalContext.current.activity() ?: return
    val phone = LocalConfiguration.current.smallestScreenWidthDp < LARGE_SCREEN_DP
    val wanted = when (if (phone) turn else ScreenTurn.FREE) {
        ScreenTurn.FREE -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        ScreenTurn.HELD -> ActivityInfo.SCREEN_ORIENTATION_LOCKED
        ScreenTurn.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
    DisposableEffect(activity, wanted) {
        activity.requestedOrientation = wanted
        onDispose {}
    }
    // Android keeps the request across a recreation: freeing it then would turn the screen back and recreate again.
    DisposableEffect(activity) {
        onDispose { if (!activity.isChangingConfigurations) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
}
