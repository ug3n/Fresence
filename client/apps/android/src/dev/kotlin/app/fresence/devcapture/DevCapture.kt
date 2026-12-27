package app.fresence.devcapture

import android.graphics.Bitmap
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.fresence.BuildConfig
import app.fresence.devreport.ReportPart
import app.fresence.devreport.reportId
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.theme.FresenceTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.time.OffsetDateTime
import kotlin.time.Duration

private const val THUMBNAIL_HEIGHT_PX = 120

internal class Thumbnail(val still: ImageBitmap?, val video: Duration?)

internal class Staged(
    val id: String,
    val wallMs: Long,
    val parts: Map<ReportPart, ByteArray>,
    val video: VideoInfo?,
    val videoFile: File?,
    val thumbnail: Thumbnail,
) {
    fun discard() {
        videoFile?.delete()
    }
}

internal object DevCapture {
    val batch = CaptureBatch<Staged> { reportId(OffsetDateTime.now()) }
    private val scope = CoroutineScope(SupervisorJob() + DevCaptureDispatchers.main)

    fun drop() {
        batch.drop()?.forEach(Staged::discard)
    }

    fun attach(activity: ComponentActivity, send: suspend () -> Unit) {
        activity.lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    activity.lifecycle.removeObserver(this)
                    activity.addContentView(
                        overlay(activity, send),
                        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM),
                    )
                }
            },
        )
    }

    private fun overlay(activity: ComponentActivity, send: suspend () -> Unit) = ComposeView(activity).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            val state by batch.state.collectAsState()
            FresenceTheme(dynamicColors(activity)) {
                CaptureOverlay(
                    OverlayState(state.pending.map { it.payload.thumbnail }, state.sending, state.failed),
                    onSend = { scope.launch { send() } },
                    onDrop = ::drop,
                )
            }
        }
    }

    private fun dynamicColors(activity: ComponentActivity): DynamicColors? = if (BuildConfig.NEUTRAL_COLORS) {
        null
    } else {
        object : DynamicColors {
            @Composable
            override fun scheme(dark: Boolean): ColorScheme = if (dark) dynamicDarkColorScheme(activity) else dynamicLightColorScheme(activity)
        }
    }
}

internal fun ImageBitmap.thumbnail(): ImageBitmap {
    val source = asAndroidBitmap().let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
    val width = source.width * THUMBNAIL_HEIGHT_PX / source.height
    return Bitmap.createScaledBitmap(source, width, THUMBNAIL_HEIGHT_PX, true).asImageBitmap()
}
