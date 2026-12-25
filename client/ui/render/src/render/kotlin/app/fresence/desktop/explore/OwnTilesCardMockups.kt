package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.span
import app.fresence.card.grid.CardGrid
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.rememberSceneMeasure
import app.fresence.card.tile.RoundedTile
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import app.fresence.demo.DEMO_START
import app.fresence.desktop.SceneClock
import app.fresence.desktop.mainUnsynced
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.LocalNow
import app.fresence.uikit.theme.cardSurface
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.time.Duration

private class OwnTile(val file: String, val col: Int, val row: Int, val cols: Int, val rows: Int, val state: String? = null)

private val OwnTiles = listOf(
    OwnTile("gpu", 2, 0, 2, 2, "Hot"),
    OwnTile("focus", 1, 2, 1, 1),
    OwnTile("server", 2, 2, 2, 1),
    OwnTile("commits", 0, 3, 4, 1),
)

private val sampleTiles by lazy {
    roomUi(sampleModel(DEMO_START), Sample.friends, DEMO_START)!!.cards.filterIsInstance<PersonUi>()
        .flatMap { it.card.row + it.card.detail }.filter { it.state is WidgetState.Shown }
}

internal fun sampleTile(kind: WidgetKind, col: Int, row: Int, cols: Int, rows: Int): WidgetView {
    val same = sampleTiles.filter { it.widget.kind == kind }
    val view = same.firstOrNull { it.widget.place?.cols == cols && it.widget.place?.rows == rows } ?: same.first()
    return view.copy(widget = view.widget.copy(place = view.widget.place!!.copy(col = col, row = row, cols = cols, rows = rows)))
}

class OwnTilesCardMockups {
    init {
        useRenderImageLoader()
    }

    @Composable
    private fun OwnCard(ms: Int, changed: Boolean) {
        val measure = rememberSceneMeasure()
        val programs = remember { OwnTiles.associateWith { TileProgram(mainUnsynced("design/agent-tiles-studio/tiles/${it.file}.js").readText(), measure) } }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.cardSurface).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.tertiaryContainer), Alignment.Center) {
                        Text("M", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
                    }
                    Text("Maya", style = MaterialTheme.typography.titleLarge)
                }
                CardGrid(listOf(sampleTile(WidgetKind.MEDIA, 0, 0, 4, 1)), GridKind.ROW, null, null, live = false, warmUp = false)
                BoxWithConstraints {
                    val cell = (maxWidth - TileGap * (GRID_COLUMNS - 1)) / GRID_COLUMNS
                    val step = cell + TileGap
                    Box(Modifier.size(maxWidth, span(4, cell))) {
                        CardGrid(
                            listOf(sampleTile(WidgetKind.GAME, 0, 0, 2, 2), sampleTile(WidgetKind.BATTERY, 0, 2, 1, 1)),
                            GridKind.DETAIL,
                            null,
                            null,
                            live = false,
                            warmUp = false,
                        )
                    }
                    for ((tile, program) in programs) {
                        val scene = remember(tile, changed) {
                            program.scene(tile.cols, tile.rows, program.states()[tile.state].takeIf { changed } ?: JsonObject(emptyMap()))
                        }
                        CompositionLocalProvider(LocalAnimationLimit provides null) {
                            SceneTile(
                                scene,
                                Modifier.offset(step * tile.col, step * tile.row).size(span(tile.cols, cell), span(tile.rows, cell)).clip(RoundedTile),
                                pause = Duration.ZERO,
                                wallMs = { STUDIO_NOW + ms },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun scene(theme: StudioTheme, clock: SceneClock?, at: () -> Int): ImageComposeScene {
        val content: @Composable () -> Unit = {
            StudioSurface(theme) {
                CompositionLocalProvider(
                    LocalNow provides remember { mutableStateOf(DEMO_START) },
                    LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                ) {
                    OwnCard(at(), at() in 3000..7000)
                }
            }
        }
        return if (clock == null) {
            ImageComposeScene(824, 1130, Density(2f), content = content)
        } else {
            ImageComposeScene(824, 1130, Density(2f), coroutineContext = clock, content = content)
        }
    }

    @Test
    fun stills() {
        for ((name, theme) in listOf("dark" to StudioTheme.GREEN_DARK, "light" to StudioTheme.VIOLET_LIGHT)) {
            scene(theme, null) { 0 }.use { saveMockup("agent-studio/card-$name", it.settle(waitMs = 1000, frames = 150)) }
        }
    }

    @Test
    fun live() {
        val clock = SceneClock()
        var ms by mutableIntStateOf(0)
        scene(StudioTheme.GREEN_DARK, clock) { ms }.use { scene ->
            scene.settle(waitMs = 1000).close()
            saveVideo("agent-studio/card-live", scene, durationMs = 10_000, clock = clock) { ms = it }
        }
    }
}
