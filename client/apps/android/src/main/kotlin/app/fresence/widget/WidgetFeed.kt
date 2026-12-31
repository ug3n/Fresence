package app.fresence.widget

import android.content.Context
import android.content.res.Configuration
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.currentState
import androidx.glance.state.PreferencesGlanceStateDefinition
import app.fresence.R
import app.fresence.app
import app.fresence.card.scene.SceneBitmaps
import app.fresence.model.AppModel
import app.fresence.model.CatalogState
import app.fresence.model.MediaId
import app.fresence.model.MediaRef
import app.fresence.model.SessionState
import app.fresence.model.scene.CanvasSlot
import app.fresence.ui.onboarding.sample.sampleMediaFile
import app.fresence.ui.platform.HomeWidget
import app.fresence.ui.room.TroubleGrace
import app.fresence.uikit.attempt
import app.fresence.uikit.minuteOf
import fresence.content.v1.TileArt
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val WIDGET_MIN_INTERVAL = 5.seconds
private val WIDGET_TICK = 1.minutes

internal class WidgetSpec(
    val widget: () -> GlanceAppWidget,
    val receiver: Class<out GlanceAppWidgetReceiver>,
    val key: Preferences.Key<String>?,
    val title: Int,
    val description: Int,
    val preview: Int,
    private val look: (AppModel, String?, Instant, Map<CanvasSlot, TileArt>) -> Any?,
) {
    fun signature(model: AppModel, choice: String?, now: Instant, canvases: Map<CanvasSlot, TileArt> = emptyMap()): Any? = look(model, choice, now, canvases)
}

private val Specs = mapOf(
    HomeWidget.FRIENDS to WidgetSpec(
        ::FriendsWidget,
        FriendsWidgetReceiver::class.java,
        RoomKey,
        R.string.widget_friends,
        R.string.widget_friends_description,
        R.drawable.widget_preview_friends,
    ) { model, roomId, now, _ -> listOf(model.friendsView(roomId, now), model.friendsTime(roomId, now), demoClock(roomId, now)) },
    HomeWidget.FRIEND to WidgetSpec(
        ::FriendWidget,
        FriendWidgetReceiver::class.java,
        AccountKey,
        R.string.widget_friend,
        R.string.widget_friend_description,
        R.drawable.widget_preview_friend,
    ) { model, accountId, now, _ -> listOf(model.friendView(accountId, now), model.friendTime(accountId, now), demoClock(accountId, now)) },
    HomeWidget.PHOTOS to WidgetSpec(
        ::PhotoWidget,
        PhotoWidgetReceiver::class.java,
        RoomKey,
        R.string.widget_photos,
        R.string.widget_photos_description,
        R.drawable.widget_preview_photos,
    ) { model, roomId, now, _ ->
        val media = model.photoView(roomId, now)
        listOf(media, media?.expiryTime(now), demoClock(roomId, now))
    },
    HomeWidget.ME to WidgetSpec(
        ::MeWidget,
        MeWidgetReceiver::class.java,
        null,
        R.string.widget_me,
        R.string.widget_me_description,
        R.drawable.widget_preview_me,
    ) { model, _, now, _ -> model.meView(now)?.let { view -> listOf(view, view.timeLeft(now)) } },
    HomeWidget.TILE to WidgetSpec(
        ::TileWidget,
        TileWidgetReceiver::class.java,
        TileKey,
        R.string.widget_tile,
        R.string.widget_tile_description,
        R.drawable.widget_preview_tile,
    ) { model, choice, now, canvases -> listOf(model.tileLook(choice, now, canvases), demoClock(choice, now)) },
)

internal val HomeWidget.spec get() = Specs.getValue(this)

internal suspend fun <V> GlanceAppWidget.provideFeedContent(
    context: Context,
    home: HomeWidget,
    view: AppModel.(choice: String?) -> V,
    content: @Composable (view: V, joinHint: String) -> Unit,
) {
    if (context.app.running == null) return
    val palette = palette(context)
    val joinHint = context.getString(R.string.widget_join)
    val feed = context.app.widgets
    val key = home.spec.key
    provideContent {
        val choice = key?.let { currentState<Preferences>()[it] }
        val shown by remember(choice) { combine(feed.source(choice), feed.canvases) { model, _ -> model.view(choice) }.distinctUntilChanged() }
            .collectAsState(feed.initial(choice).view(choice))
        WidgetScope(palette) { content(shown, joinHint) }
    }
}

internal suspend fun <V> GlanceAppWidget.provideFeedPreview(
    context: Context,
    view: AppModel.() -> V,
    content: @Composable (view: V, joinHint: String) -> Unit,
) {
    val palette = palette(context)
    val joinHint = context.getString(R.string.widget_join)
    val shown = previewModel(Clock.System.now()).view()
    provideContent {
        WidgetScope(palette, preview = true) { content(shown, joinHint) }
    }
}

internal fun <K> changedViews(shown: Map<K, Any?>, views: Map<K, Any?>): List<K> = views.keys.filter { it !in shown || shown[it] != views[it] }

private class Placed(val widget: GlanceAppWidget, val choice: String?, val spec: WidgetSpec)

private suspend fun placedWidgets(context: Context): Map<GlanceId, Placed> {
    val manager = GlanceAppWidgetManager(context)
    return HomeWidget.entries.flatMap { home ->
        val spec = home.spec
        manager.getGlanceIds(spec.widget()::class.java).map { id ->
            val choice = spec.key?.let { getAppWidgetState(context, PreferencesGlanceStateDefinition, id)[it] }
            id to Placed(spec.widget(), choice, spec)
        }
    }.toMap()
}

suspend fun updateWidgets(
    context: Context,
    model: AppModel,
    canvases: Map<CanvasSlot, TileArt>,
    shown: Map<GlanceId, Any?>,
    onlyChanged: Boolean,
): Map<GlanceId, Any?> {
    val placed = placedWidgets(context)
    val now = minuteOf(Clock.System.now())
    val views = placed.mapValues { (_, it) -> it.spec.signature(model, it.choice, now, canvases) }
    val stale = if (onlyChanged) changedViews(shown, views) else views.keys
    val failed = stale.filter { id ->
        attempt { placed.getValue(id).widget.update(context, id) }
            .onFailure { context.app.log.warn("widget_update_failed", cause = it) }
            .isFailure
    }
    return views - failed.toSet()
}

internal fun untilNextMinute(now: Instant): Duration = WIDGET_TICK - (now.toEpochMilliseconds() % WIDGET_TICK.inWholeMilliseconds).milliseconds

internal fun AppModel.widgetContent(): AppModel = copy(
    people = people.mapValues { (_, person) -> person.copy(lastSeen = null) },
    media = media.copy(uploads = emptyList()),
    config = Config(),
    catalog = CatalogState(),
)

private fun AppModel.ownIncognito() = me?.incognito

internal fun AppModel.withoutOffline(): AppModel = if (session is SessionState.Offline) copy(session = SessionState.Online) else this

internal suspend fun throttleWidgetContent(
    source: StateFlow<AppModel>,
    output: MutableStateFlow<AppModel>,
    minInterval: Duration,
    timeSource: TimeSource = TimeSource.Monotonic,
    isInteractive: () -> Boolean,
) {
    var pushedAt: TimeMark? = null
    var offlineMark: TimeMark? = null

    fun graceLeft(model: AppModel): Duration {
        val mark = offlineMark?.takeIf { model.isOffline() && !output.value.isOffline() } ?: return Duration.ZERO
        return TroubleGrace - mark.elapsedNow()
    }

    suspend fun push(model: AppModel, throttled: Boolean = true) {
        if (throttled && model.ownIncognito() == output.value.ownIncognito()) pushedAt?.let { mark -> delay(minInterval - mark.elapsedNow()) }
        output.value = model
        pushedAt = timeSource.markNow()
    }

    source
        .distinctUntilChangedBy { it.widgetContent() }
        .collectLatest {
            if (!isInteractive()) return@collectLatest
            offlineMark = if (it.isOffline()) offlineMark ?: timeSource.markNow() else null
            if (graceLeft(it) > Duration.ZERO) {
                delay(graceLeft(it))
                push(it, throttled = false)
            } else {
                push(it)
            }
        }
}

private fun Context.isNight() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

class WidgetFeed(private val context: Context, private val source: StateFlow<AppModel>, private val drawnCanvases: StateFlow<Map<CanvasSlot, TileArt>>) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> context.app.log.error("widget_feed_failed", cause = e) },
    )
    private val state = MutableStateFlow(source.value.withoutOffline())
    private val minute = MutableStateFlow(Clock.System.now())
    private val refreshing = Mutex()
    private var shown = emptyMap<GlanceId, Any?>()
    private val demoFiles = ConcurrentHashMap<MediaId, String>()
    private val screen = MutableStateFlow(isInteractive())
    val content: StateFlow<AppModel> = state.asStateFlow()
    private val art = MutableStateFlow(drawnCanvases.value)
    val canvases: StateFlow<Map<CanvasSlot, TileArt>> = art.asStateFlow()
    val now: StateFlow<Instant> = minute.asStateFlow()
    private val dark = MutableStateFlow(context.isNight())
    val night: StateFlow<Boolean> = dark.asStateFlow()
    val scenes by lazy { SceneBitmaps(context) }

    fun start() {
        scope.launch { throttleWidgetContent(source, state, WIDGET_MIN_INTERVAL, isInteractive = ::isInteractive) }
        scope.launch { throttleCanvases() }
        scope.launch { combine(content, canvases) { model, drawn -> model to drawn }.drop(1).collect { refreshWidgets(onlyChanged = true) } }
        scope.launch { screen.collectLatest { on -> if (on) tickEveryMinute() } }
    }

    /** A canvas may change while the scenes in the model stay, at most once an interval as they do. */
    private suspend fun throttleCanvases() {
        drawnCanvases.collect {
            if (!isInteractive()) return@collect
            art.value = it
            delay(WIDGET_MIN_INTERVAL)
        }
    }

    fun screenOn() {
        art.value = drawnCanvases.value
        state.value = source.value
        minute.value = Clock.System.now()
        screen.value = true
        scope.launch { refreshWidgets(onlyChanged = false) }
    }

    fun screenOff() {
        screen.value = false
        Glyphs.trim()
    }

    /** Pictures of tiles are drawn for one of the two themes, unlike the colors of other widgets, which the launcher switches. */
    fun themeChanged() {
        if (dark.value == context.isNight()) return
        dark.value = context.isNight()
        scope.launch { refreshWidgets(onlyChanged = false) }
    }

    /** Shows the user's own change without waiting for the next redraw. */
    suspend fun showNow() {
        art.value = drawnCanvases.value
        state.value = source.value
        refreshWidgets(onlyChanged = true)
    }

    fun cachedFile(ref: MediaRef): String? = source.value.media.files[ref.id] ?: demoFiles[ref.id]

    internal suspend fun loadDemoFiles(model: AppModel) {
        for ((id, kind) in model.media.items.values.flatten().map { it.ref.id to it.ref.kind }) {
            if (!demoFiles.containsKey(id)) sampleMediaFile(id, kind)?.let { demoFiles[id] = it }
        }
    }

    private suspend fun refreshWidgets(onlyChanged: Boolean) = refreshing.withLock {
        shown = updateWidgets(context, content.value, canvases.value, shown, onlyChanged)
    }

    private fun isInteractive() = context.getSystemService(PowerManager::class.java).isInteractive

    private suspend fun tickEveryMinute() {
        while (true) {
            delay(untilNextMinute(Clock.System.now()))
            minute.value = Clock.System.now()
            refreshWidgets(onlyChanged = true)
        }
    }
}
