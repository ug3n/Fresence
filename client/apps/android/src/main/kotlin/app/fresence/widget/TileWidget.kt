package app.fresence.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.util.DisplayMetrics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import app.fresence.FresenceActivity
import app.fresence.R
import app.fresence.app
import app.fresence.card.builtin.SceneStrings
import app.fresence.card.builtin.builtinBatteryScene
import app.fresence.card.builtin.loadSceneStrings
import app.fresence.card.scene.CellRequest
import app.fresence.card.scene.CellTap
import app.fresence.card.scene.SceneCell
import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.ticks
import app.fresence.client.runtime.Logger
import app.fresence.model.AppModel
import app.fresence.model.scene.CanvasSlot
import app.fresence.ui.platform.HomeWidget
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.status_incognito
import app.fresence.ui.resources.status_updating
import app.fresence.ui.settings.HomeTile
import app.fresence.ui.settings.HomeTileDrawing
import app.fresence.ui.settings.HomeTileView
import app.fresence.ui.settings.homeTile
import app.fresence.uikit.now
import fresence.content.v1.TileArt
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.time.Clock
import kotlin.time.Instant
import fresence.content.v1.Scene as WireScene

val TileKey = stringPreferencesKey("tile")

private val LeastTapSide = 48.dp

// The system refuses a widget whose bitmaps hold more than one and a half screens, and SizeMode.Exact sends one per launcher size, up to four on a foldable.
private const val MOST_OF_SCREEN = 0.35f

// Glance lays out at most ten children of a container.
private const val MOST_CHILDREN = 10

class TileWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val choose = actionStartActivity(chooseTile(context, GlanceAppWidgetManager(context).getAppWidgetId(id)))
        val strings = loadSceneStrings()
        val shownTile: AppModel.(String?) -> HomeTileView = { homeTile(accountOf(it), Clock.System.now(), context.app.widgets.canvases.value) }
        provideFeedContent(context, HomeWidget.TILE, shownTile) { view, joinHint ->
            TileContent(view, joinHint, choose, strings)
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) = provideContent {
        Image(ImageProvider(R.drawable.widget_preview_tile), null, GlanceModifier.fillMaxSize(), ContentScale.Fit)
    }
}

class TileWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TileWidget()
}

private fun chooseTile(context: Context, widgetId: Int): Intent =
    Intent(context, WidgetSetupActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)

/** What a placed tile looks like now, with [now] only where time alone changes the picture. */
internal fun AppModel.tileLook(choice: String?, now: Instant, canvases: Map<CanvasSlot, TileArt> = emptyMap()): List<Any?> {
    val view = homeTile(accountOf(choice), now, canvases)
    val ticks = view is HomeTileView.Shown && view.tile.drawing.ticks(now)
    return listOf(view, now.takeIf { ticks })
}

/** The built-in tile says how long ago a device that is off was seen. */
private fun HomeTileDrawing.ticks(now: Instant): Boolean = when (this) {
    is HomeTileDrawing.Drawn -> scenes.any { it.ticks(now) }
    is HomeTileDrawing.Builtin -> view.batteries.any { it.offline }
}

private fun WireScene.ticks(now: Instant): Boolean = sceneOf(this)?.ticks(now.toEpochMilliseconds()) == true

/** The drawing whose sides are closest to the cell. */
internal fun HomeTileDrawing.Drawn.sceneFor(cell: DpSize): WireScene =
    scenes.minBy { abs(ln(cell.width.value / it.width)) + abs(ln(cell.height.value / it.height)) }

@Composable
private fun TileContent(view: HomeTileView, joinHint: String, choose: Action, strings: SceneStrings) {
    when (view) {
        is HomeTileView.Shown -> DrawnTile(view.tile, strings)
        HomeTileView.Joining -> TileNote(joinHint, actionStartActivity<FresenceActivity>())
        HomeTileView.Incognito -> TileNote(stringResource(Res.string.status_incognito))
        HomeTileView.Waiting -> TileNote(stringResource(Res.string.status_updating))
        HomeTileView.Gone -> {
            val context = LocalContext.current
            TileNote(context.getString(R.string.widget_tile_gone), choose, context.getString(R.string.widget_tile_choose))
        }
    }
}

private fun GlanceModifier.cell() = fillMaxSize().appWidgetBackground().cornerRadius(android.R.dimen.system_app_widget_background_radius)

@Composable
private fun TileNote(text: String, action: Action? = null, button: String? = null) {
    val palette = LocalPalette.current
    val surface = GlanceModifier.cell().background(palette.of { it.surfaceContainer }).padding(16.dp)
    Column(
        if (action == null) surface else surface.clickable(action),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, style = TextStyle(color = palette.of { it.onSurfaceVariant }, fontSize = 14.sp, textAlign = TextAlign.Center))
        if (button == null) return@Column
        Spacer(GlanceModifier.height(14.dp))
        Box(GlanceModifier.background(palette.of { it.secondaryContainer }).cornerRadius(20.dp).padding(horizontal = 18.dp, vertical = 10.dp)) {
            Text(button, style = TextStyle(color = palette.of { it.onSecondaryContainer }, fontSize = 14.sp, fontWeight = FontWeight.Medium))
        }
    }
}

@Composable
private fun DrawnTile(tile: HomeTile, strings: SceneStrings) {
    val context = LocalContext.current
    val size = LocalSize.current
    val drawing = when (val whole = tile.drawing) {
        is HomeTileDrawing.Drawn -> whole.sceneFor(size).let { whole.copy(scene = it, scenes = listOf(it)) }
        is HomeTileDrawing.Builtin -> whole
    }
    val metrics = context.resources.displayMetrics
    val pixels = remember(size, metrics) { CellPixels(size, metrics) }
    val drawn = rememberCell(drawing, tile.tile, pixels, strings)
    if (drawn == null) {
        TileNote(context.getString(R.string.widget_tile_failed))
        return
    }
    val taps = if (drawing is HomeTileDrawing.Drawn && drawing.takesTaps) drawn.taps else emptyList()
    val areas = taps.filter { tile.me || it.tap.friends }.take((MOST_CHILDREN - 1) * MOST_CHILDREN)
    Box(GlanceModifier.cell()) {
        Image(ImageProvider(drawn.bitmap), drawn.spoken, GlanceModifier.fillMaxSize(), ContentScale.FillBounds)
        for (some in areas.chunked(MOST_CHILDREN)) {
            Box(GlanceModifier.fillMaxSize()) { for (area in some) TapArea(tile, area, pixels.toDp(area.area)) }
        }
    }
}

/** Null where the drawing failed. */
@Composable
private fun rememberCell(drawing: HomeTileDrawing, tile: String, pixels: CellPixels, strings: SceneStrings): SceneCell? {
    val context = LocalContext.current
    val feed = context.app.widgets
    val night by feed.night.collectAsState()
    val palette = LocalPalette.current
    val minute = now().takeIf(drawing::ticks)
    val keys = arrayOf(drawing, pixels, palette, night, minute)
    val request = remember(*keys) {
        val corner = context.resources.getDimension(android.R.dimen.system_app_widget_background_radius) * pixels.perPixel
        val wall = Clock.System.now()
        val scene = when (drawing) {
            is HomeTileDrawing.Drawn -> drawing.played(drawing.scene)
            is HomeTileDrawing.Builtin -> builtinBatteryScene(drawing.view, strings, feed.scenes::widthOf, wall)
        }
        scene?.let {
            CellRequest(it, palette.scheme(night), pixels.width, pixels.height, corner, pixels.of(LeastTapSide), wall.toEpochMilliseconds())
        }
    }
    val atOnce = remember(*keys) { request?.let { orNoPicture(context.app.log, tile) { feed.scenes.draw(it) } } }
    // Until the canvases are replayed the widget keeps the picture it had.
    val replayed = rememberLoaded(*keys) {
        request?.takeIf { atOnce?.whole == false }?.let { orNoPicture(context.app.log, tile) { feed.scenes.replayed(it) } }
    }
    return atOnce?.takeIf { it.whole } ?: replayed ?: atOnce
}

@Composable
private fun TapArea(tile: HomeTile, area: CellTap, at: DpBox) {
    Box(GlanceModifier.fillMaxSize().padding(start = at.left, top = at.top)) {
        Spacer(GlanceModifier.size(at.width, at.height).semantics { contentDescription = area.spoken }.clickable(tileTap(tile.key, area.tap)))
    }
}

/** A failed drawing leaves a note in the cell: HyperOS stops starting an app whose process died twice in a row. */
internal inline fun orNoPicture(log: Logger, tile: String, draw: () -> SceneCell?): SceneCell? {
    val cause = try {
        return draw()
    } catch (e: Exception) {
        e
    } catch (e: OutOfMemoryError) {
        e
    }
    log.warn("tile_widget_draw_failed", "tile" to tile, cause = cause)
    return null
}

internal class DpBox(val left: Dp, val top: Dp, val width: Dp, val height: Dp)

/** The bitmap of a cell, smaller than the cell when that covers most of the screen. */
internal class CellPixels(cell: DpSize, private val density: Float, screenPixels: Int) {
    constructor(cell: DpSize, metrics: DisplayMetrics) : this(cell, metrics.density, metrics.widthPixels * metrics.heightPixels)

    /** Pixels of the bitmap to a pixel of the screen. */
    val perPixel: Float = sqrt(MOST_OF_SCREEN * screenPixels / (cell.width.value * cell.height.value * density * density)).coerceAtMost(1f)
    val width: Int = of(cell.width).roundToInt().coerceAtLeast(1)
    val height: Int = of(cell.height).roundToInt().coerceAtLeast(1)

    fun of(side: Dp): Float = side.value * density * perPixel

    fun toDp(area: Rect): DpBox = DpBox(dp(area.left), dp(area.top), dp(area.width), dp(area.height))

    private fun dp(pixels: Float): Dp = (pixels / (density * perPixel)).dp
}
