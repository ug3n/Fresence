package app.fresence.ui.room

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun ScreenBrightness(full: Boolean) {
    val window = LocalContext.current.activity()?.window
    DisposableEffect(window, full) {
        val before = window?.attributes?.screenBrightness
        if (window != null && before != null && full) {
            window.attributes = window.attributes.apply { screenBrightness = 1f }
        }
        onDispose {
            if (window != null && before != null && full) {
                window.attributes = window.attributes.apply { screenBrightness = before }
            }
        }
    }
}

internal tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
