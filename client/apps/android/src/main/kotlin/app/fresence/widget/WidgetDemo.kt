package app.fresence.widget

import android.content.Context
import android.os.Build
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import androidx.glance.appwidget.GlanceAppWidgetManager
import app.fresence.model.AppModel
import app.fresence.ui.platform.HomeWidget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withTimeout
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val DEMO_SEPARATOR = '/'

internal class WidgetDemo(val choice: String, val title: StringResource, val model: (Instant) -> AppModel) {
    fun friendChoice(accountKey: String) = "$choice$DEMO_SEPARATOR$accountKey"
}

internal fun widgetDemo(choice: String?): WidgetDemo? = widgetDemos.find { choice == it.choice || choice?.startsWith("${it.choice}$DEMO_SEPARATOR") == true }

internal fun demoClock(choice: String?, now: Instant): Instant? = now.takeIf { widgetDemo(choice) != null }

internal fun accountOf(choice: String?): String? = if (widgetDemo(choice) == null) choice else choice?.substringAfter(DEMO_SEPARATOR)

internal fun WidgetFeed.source(choice: String?): Flow<AppModel> {
    val demo = widgetDemo(choice) ?: return content
    return now.map { demo.model(it) }.onEach(::loadDemoFiles)
}

internal fun WidgetFeed.initial(choice: String?): AppModel = if (widgetDemo(choice) == null) content.value else AppModel.initial(content.value.config)

private const val PREVIEW_PREFS = "widget_previews"
private const val PREVIEW_STAMP = "stamp"
private val PREVIEW_COMPOSE_LIMIT = 30.seconds
private val PreviewedWidgets = HomeWidget.entries.map { it.spec.receiver.kotlin }

internal suspend fun publishWidgetPreviews(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return true
    val prefs = context.getSharedPreferences(PREVIEW_PREFS, Context.MODE_PRIVATE)
    val stamp = previewStamp(context)
    if (prefs.getString(PREVIEW_STAMP, null) == stamp) return true
    val manager = GlanceAppWidgetManager(context)
    // A preview whose effects never end keeps its Recomposer running, and that Recomposer holds every state the app writes after it.
    val published = withTimeout(PREVIEW_COMPOSE_LIMIT) { PreviewedWidgets.map { manager.setWidgetPreviews(it) } }
        .all { it == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS }
    if (published) prefs.edit { putString(PREVIEW_STAMP, stamp) }
    return published
}

// Previews are pictures: they go stale with a new build, another system language or a new wallpaper palette.
private fun previewStamp(context: Context): String {
    val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    val locales = context.resources.configuration.locales.toLanguageTags()
    val accent = dynamicLightColorScheme(context).primary.toArgb()
    return "$installed/$locales/$accent"
}
