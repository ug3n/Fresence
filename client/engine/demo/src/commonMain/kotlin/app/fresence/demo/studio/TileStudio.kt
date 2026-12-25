package app.fresence.demo.studio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.fresence.card.cat.LocalRoomCat
import app.fresence.card.tile.wire
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountId
import app.fresence.model.AccountName
import app.fresence.model.PersonCardView
import app.fresence.model.WidgetView
import app.fresence.ui.app.AppState
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.PersonUi
import app.fresence.ui.rooms.PersonCard
import app.fresence.ui.viewmodel.GraphFactory
import app.fresence.ui.viewmodel.viewModelOf
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.MarkScreen
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.fallbackColorScheme
import kotlinx.coroutines.CoroutineScope
import okio.ByteString.Companion.encodeUtf8

const val STUDIO_STATE_PART = "studio"
private const val STUDIO_GRAPH = -1L
private const val MOVE_NANOS = 600_000_000L
private const val NANOS_PER_MS = 1_000_000L
private val PhoneCardWidth = 400.dp

fun tileStudioApp(scope: CoroutineScope, version: String, start: StudioPick?): AppState =
    AppState(SampleAgent(DemoClock()), version, scope, devPage = { TileStudioPage(start) }) {}

@Composable
fun TileStudioPage(start: StudioPick?) {
    val factory = remember(start) { GraphFactory(STUDIO_GRAPH, viewModelFactory { initializer { TileStudioState(start) } }) { TileStudioState(start) } }
    val state = viewModelOf<TileStudioState>(factory, start ?: STUDIO_STATE_PART)
    val ui by state.uiState.collectAsStateWithLifecycle()
    TileStudioContent(ui, state)
}

@Composable
fun TileStudioContent(ui: TileStudioUiState, events: TileStudioEvents, modifier: Modifier = Modifier) {
    MarkScreen("tile_studio")
    val marks = LocalFrameMarks.current
    val line = ui.line
    DisposableEffect(marks, line) {
        marks.state(STUDIO_STATE_PART, line)
        onDispose { marks.state(STUDIO_STATE_PART, null) }
    }
    Column(modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())) {
        StudioBar(ui, events)
        Looked(ui.pick) { Stage(ui, events) }
        Controls(ui, events)
    }
}

@Composable
private fun StudioBar(ui: TileStudioUiState, events: TileStudioEvents) {
    var choosing by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { choosing = true }) { Symbol("arrow_drop_down") }
                Column {
                    Text(ui.pick.kind, style = MaterialTheme.typography.titleLarge)
                    Caption("${ui.pick.look.wire}, font ${ui.pick.font}x")
                }
            }
            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                ui.kinds.forEach { kind ->
                    DropdownMenuItem(text = { Text(kind) }, onClick = {
                        choosing = false
                        events.kind(kind)
                    })
                }
            }
        }
        IconButton(onClick = { events.look(StudioLook.entries.next(ui.pick.look)) }) { Symbol("contrast", contentDescription = "Look") }
        IconButton(onClick = { events.font(StudioFontScales.next(ui.pick.font)) }) { Symbol("format_size", contentDescription = "Font scale") }
    }
}

private fun <T> List<T>.next(current: T): T = this[(indexOf(current) + 1) % size]

@Composable
private fun Looked(pick: StudioPick, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val scaled = Density(density.density, density.fontScale * pick.font)
    val dark = when (pick.look) {
        StudioLook.SYSTEM -> null
        StudioLook.LIGHT -> false
        StudioLook.DARK -> true
    }
    CompositionLocalProvider(LocalDensity provides scaled) {
        if (dark == null) {
            content()
        } else {
            MaterialTheme(colorScheme = fallbackColorScheme(dark)) { Surface(color = MaterialTheme.colorScheme.surface, content = content) }
        }
    }
}

// A fresh take draws from for one frame and then moves to to; later steps of the chain retarget the same cards.
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Stage(ui: TileStudioUiState, events: TileStudioEvents) {
    key(ui.take, ui.pick.kind) {
        var fresh by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            fresh = false
        }
        if (ui.playing) {
            val hold = ui.pick.hold * NANOS_PER_MS
            LaunchedEffect(hold) {
                var head = StudioPlayhead(ui.pick.step, ui.pick.at, ui.pick.steps)
                var last = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    head = head.advance(now - last, MOVE_NANOS, hold)
                    last = now
                    if (head.done) {
                        events.played()
                        break
                    }
                    events.moved(head.progress)
                }
            }
        }
        val asRow = LocalRoomCat.current != null
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ui.cards.forEach { card ->
                val name = (listOf(ui.pick.kind) + card.sizes.map { it.wire }).joinToString("  ")
                PersonCard(
                    specimen(name, if (fresh) card.from else card.to, asRow),
                    Modifier.widthIn(max = PhoneCardWidth),
                    showStickers = false,
                    openAtStart = true,
                )
            }
        }
    }
}

private fun specimen(name: String, views: List<WidgetView>, asRow: Boolean) = PersonUi(
    AccountId("tile-studio-$name".encodeUtf8()),
    me = false,
    card = PersonCardView(
        AccountName(name),
        sealed = null,
        dnd = false,
        row = if (asRow) views else emptyList(),
        detail = if (asRow) emptyList() else views,
    ),
    presence = MemberPresence.Online,
    stale = null,
)

@Composable
private fun Controls(ui: TileStudioUiState, events: TileStudioEvents) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledIconButton(onClick = events::play) { Symbol(if (ui.playing) "pause" else "play_arrow", contentDescription = "Play") }
            Spacer(Modifier.width(8.dp))
            Slider(value = ui.pick.progress, onValueChange = events::seek, modifier = Modifier.weight(1f))
        }
        ChainEditor(ui.pick, ui.states, events)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption("Pause")
            Spacer(Modifier.width(12.dp))
            val holds = (StudioHolds + ui.pick.hold).distinct().sorted()
            SegmentedChoice(
                holds,
                ui.pick.hold,
                { seconds(it) },
                Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 4.dp),
                onSelect = events::hold,
            )
        }
    }
}

@Composable
internal fun Caption(text: String) = Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
