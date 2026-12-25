package app.fresence.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.lifecycle.Lifecycle
import app.fresence.app
import app.fresence.platform.settings.ColorOsMakers
import app.fresence.ui.platform.HomeWidget
import app.fresence.ui.platform.HomeWidgets
import app.fresence.ui.platform.Pinning
import app.fresence.uikit.attempt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

private const val EXTRA_WIDGET = "app.fresence.widget.WIDGET"
private const val EXTRA_TARGET = "app.fresence.widget.TARGET"

private val LauncherPromptWait = 2.seconds
private val SilentRefusal = 1.seconds

// ColorOS major versions follow Android since ColorOS 13.
private const val ColorOs17Sdk = 37

// The ColorOS China launcher before ColorOS 17 closes the pin prompt for apps outside its whitelist, and the request still reports success.
internal fun refusesPinning(manufacturer: String, chinaRegion: Boolean, sdk: Int) =
    manufacturer.lowercase() in ColorOsMakers && chinaRegion && sdk < ColorOs17Sdk

private fun Context.refusesPinning() = refusesPinning(
    Build.MANUFACTURER,
    packageManager.hasSystemFeature("oplus.software.support_gp.region_domestic"),
    Build.VERSION.SDK_INT,
)

private val XiaomiMakers = setOf("xiaomi", "redmi", "poco")

// The HyperOS launcher prompt does not show up in the activity lifecycle: the check reported it missing while the user added the widget (#267).
internal fun launcherPromptObservable(manufacturer: String) = manufacturer.lowercase() !in XiaomiMakers

private suspend fun Lifecycle.launcherPromptShown(): Boolean {
    val states = currentStateFlow
    withTimeoutOrNull(LauncherPromptWait) { states.first { !it.isAtLeast(Lifecycle.State.RESUMED) } } ?: return false
    return withTimeoutOrNull(SilentRefusal) { states.first { it.isAtLeast(Lifecycle.State.RESUMED) } } == null
}

class AndroidHomeWidgets(private val context: Context, private val lifecycle: Lifecycle?) : HomeWidgets {
    @Composable
    override fun title(widget: HomeWidget) = stringResource(widget.spec.title)

    @Composable
    override fun description(widget: HomeWidget) = stringResource(widget.spec.description)

    private val previews = mutableStateMapOf<HomeWidget, ImageBitmap>()

    @Composable
    override fun Preview(widget: HomeWidget, modifier: Modifier) {
        val decoded = previews[widget]
        if (decoded != null) {
            Image(decoded, contentDescription = null, modifier, contentScale = ContentScale.Fit)
        } else {
            Image(painterResource(widget.spec.preview), contentDescription = null, modifier, contentScale = ContentScale.Fit)
        }
    }

    override suspend fun warm() = withContext(Dispatchers.Default) {
        for (widget in HomeWidget.entries) {
            if (widget in previews) continue
            val bitmap = BitmapFactory.decodeResource(context.resources, widget.spec.preview).apply { prepareToDraw() }
            previews[widget] = bitmap.asImageBitmap()
        }
    }

    override suspend fun pin(widget: HomeWidget, target: String?): Pinning {
        if (!AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported || context.refusesPinning()) return Pinning.UNSUPPORTED
        val pinned = Intent(context, WidgetPinnedReceiver::class.java).putExtra(EXTRA_WIDGET, widget.name).putExtra(EXTRA_TARGET, target)
        // The launcher adds EXTRA_APPWIDGET_ID to this intent, so it has to stay mutable.
        val callback = PendingIntent.getBroadcast(context, widget.ordinal, pinned, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        return coroutineScope {
            @Suppress("ktlint:standard:max-line-length")
            val prompt = lifecycle?.takeIf {
                launcherPromptObservable(Build.MANUFACTURER)
            }?.let { async(start = CoroutineStart.UNDISPATCHED) { it.launcherPromptShown() } }
            val requested = GlanceAppWidgetManager(context).requestPinGlanceAppWidget(widget.spec.receiver, successCallback = callback)
            if (!requested) prompt?.cancel()
            when {
                !requested -> Pinning.UNSUPPORTED
                prompt?.await() == false -> {
                    context.app.log.info("widget_pin_prompt_missing", "type" to widget.name)
                    Pinning.UNSUPPORTED
                }
                else -> Pinning.REQUESTED
            }
        }
    }
}

class WidgetPinnedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val widget = intent.getStringExtra(EXTRA_WIDGET)?.let { name -> HomeWidget.entries.find { it.name == name } } ?: return
        val target = intent.getStringExtra(EXTRA_TARGET)
        val spec = widget.spec
        val pending = goAsync()
        app.actions.launch {
            attempt {
                val glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(widgetId)
                if (spec.key != null && target != null) updateAppWidgetState(context, glanceId) { it[spec.key] = target }
                spec.widget().update(context, glanceId)
            }.onFailure { app.log.error("widget_pin_setup_failed", "type" to widget.name, cause = it) }
            pending.finish()
        }
    }
}
