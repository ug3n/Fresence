package app.fresence.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.fresence.model.ClientError
import app.fresence.model.PersonCardView
import app.fresence.model.PlaceSearch
import app.fresence.ui.editor.sets.PanelSets
import app.fresence.ui.editor.shell.Browsing
import app.fresence.ui.editor.shell.CarryAlongEdges
import app.fresence.ui.editor.shell.EditorAsk
import app.fresence.ui.editor.shell.PanelPlaces
import app.fresence.ui.editor.shell.SheetEditor
import app.fresence.ui.editor.shell.WithEditorCanvases
import app.fresence.ui.editor.shell.ZonesEditor
import app.fresence.ui.editor.shell.rememberEditorWork
import app.fresence.ui.factory.EditorTiles
import app.fresence.ui.factory.MadeTile
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.rooms.MediaFiles
import app.fresence.uikit.frameStepSeconds
import fresence.content.v1.Layout
import fresence.content.v1.Value
import fresence.content.v1.WeatherPlace
import fresence.local.v1.Command
import okio.ByteString

internal val SheetGap = 8.dp
internal val EditorPadding = 16.dp

@Stable
internal data class EditorCard(
    val layout: Layout,
    val commands: List<Command>,
    val chessUser: String,
    val pushed: Map<String, Value> = emptyMap(),
    val device: ByteString? = null,
    val problems: List<TileProblem> = emptyList(),
    val refusal: ClientError? = null,
    val placing: List<MadeTile> = emptyList(),
    val weatherPlace: WeatherPlace? = null,
)

internal fun EditorUi.card(shown: Layout) = EditorCard(shown, commands, chessUser, pushed, device, problems, refusal, placing, weatherPlace)

@Stable
internal data class EditorEnv(
    val platform: Platform,
    val keys: KeyAccess? = null,
    val lookups: EditorLookups? = null,
    val kept: () -> PersonCardView? = { null },
    val own: () -> OwnReadings = { OwnReadings() },
    val tiles: EditorTiles? = null,
    val media: MediaFiles? = null,
)

internal class EditorLookups(val flights: FlightLookup, val places: PlaceSearch)

@Stable
internal data class EditorFrame(
    val onPacks: (() -> Unit)?,
    val quick: (@Composable () -> QuickPacks?)?,
    val previewing: Boolean = false,
    val ownCard: Boolean = false,
    val onUseMain: () -> Unit = {},
    val undo: UndoOffer = UndoOffer(),
    val top: (@Composable (acrossZone: Boolean) -> Unit)? = null,
    val header: (@Composable () -> Unit)? = null,
    val ask: EditorAsk? = null,
    val sets: PanelSets? = null,
    val places: PanelPlaces? = null,
)

@Composable
@Suppress("ktlint:compose:parameter-naming")
internal fun Editor(
    card: EditorCard,
    env: EditorEnv,
    frame: EditorFrame,
    browsing: Boolean,
    onBrowsing: (Boolean) -> Unit,
    onEdit: (EditorEdit) -> Unit,
    layoutClass: LayoutClass = LayoutClass.PHONE,
    scope: Any = Unit,
    opening: EditorOpening = remember { EditorOpening() },
) {
    val work = rememberEditorWork(card, env, frame, Browsing(browsing, onBrowsing), onEdit, scope, opening)
    val gallery = widePane(layoutClass)
    val density = LocalDensity.current
    LaunchedEffect(scope, opening) {
        opening.show(work.shown, work.place.scroll, work.place.tiles.takeIf { gallery != null }, { work.stage.area }, density)
    }
    CarryAlongEdges(work)
    env.tiles?.let { own ->
        OwnTilesOnCard(own.card, work.editing, opens = gallery == null)
        own.field?.let { PlaceRemade(it, own.card, work.editing) }
    }
    WithEditorCanvases(env.tiles?.card?.tiles, (scope as? EditorScope.Room)?.room, work.canvases) {
        if (gallery != null) ZonesEditor(work, layoutClass, gallery) else SheetEditor(work, editorWidth(layoutClass))
    }
}

internal suspend fun scrollAtEdges(scroll: ScrollState, edge: Float, speed: Float, area: () -> Float, pointerY: () -> Float?) {
    var previous = withFrameNanos { it }
    while (true) {
        val frame = withFrameNanos { it }
        val seconds = frameStepSeconds(previous, frame)
        previous = frame
        val y = pointerY() ?: continue
        val height = area()
        val push = when {
            y < edge -> -(1f - y.coerceAtLeast(0f) / edge)
            y > height - edge -> 1f - (height - y).coerceAtLeast(0f) / edge
            else -> 0f
        }
        scroll.dispatchRawDelta(push * speed * seconds)
    }
}
