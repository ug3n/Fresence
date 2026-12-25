package app.fresence

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.ui.platform.AccelerometerSample
import app.fresence.ui.platform.FeedbackChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

@Suppress("UNUSED_PARAMETER")
internal object DevReport {
    val requestedShakes: Flow<AccelerometerSample> = emptyFlow()

    fun install(activity: ComponentActivity, demo: () -> String?) = Unit

    @Composable
    fun recordScreen(): (() -> Unit)? = null

    @Composable
    fun capturesWait(): Boolean = false

    fun listenForReportRequests(context: Context, enableShake: () -> Unit) = Unit

    fun expectRestored(state: Map<String, String>) = Unit

    fun frame(startNanos: Long, durationMs: Double, markers: Map<String, String>) = Unit

    fun mark(key: String, value: String?) = Unit

    fun channel(app: FresenceApplication, logs: suspend () -> String, screenshotJpeg: (ImageBitmap) -> ByteArray): FeedbackChannel? = null
}
