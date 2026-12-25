package app.fresence.desktop.explore

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.span
import app.fresence.card.grid.CardGrid
import app.fresence.card.tile.WidgetKind
import app.fresence.desktop.SceneClock
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.uikit.Symbol
import org.junit.Test
import java.util.Locale

private const val PHONE_W = 412
private const val PHONE_H = 892
private const val PHONE_SCALE = 2f
private const val WINDOW_SCALE = 1.5f
private const val GAP = 16
private const val PLACE_MS = 6200
private const val READY_AT = 1900
private const val PLACED_AT = 3900
private const val FADE_MS = 100
private const val COFFEE = "tiles/coffee"
private const val MOOD = "touch/mood"
private const val COMMITS = "tiles/commits"
private val Window = DpSize(1180.dp, 760.dp)

private fun placeFlow(ms: Int) = StageShot(
    tool = if (ms < READY_AT) null else StageTool.KNOBS,
    version = if (ms < READY_AT - 700) 2 else 3,
    working = if (ms < READY_AT) "Drawing the laces" else null,
    touch = if (ms in PLACED_AT - 260..PLACED_AT) "place" else null,
    ms = ms,
)

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3ExpressiveApi::class)
class TileFactoryStatesMockups {
    init {
        useRenderImageLoader()
        Locale.setDefault(Locale.forLanguageTag("ru"))
    }

    @Composable
    private fun Landed(tile: @Composable (Modifier) -> Unit) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(start = GAP.dp, end = GAP.dp, top = 64.dp)) {
            val cell = (maxWidth - TileGap * (GRID_COLUMNS - 1)) / GRID_COLUMNS
            val step = cell + TileGap
            val around = remember {
                listOf(
                    sampleTile(WidgetKind.BATTERY, 0, 0, 1, 1),
                    sampleTile(WidgetKind.MEDIA, 1, 0, 3, 1),
                    sampleTile(WidgetKind.WEATHER, 2, 1, 2, 2),
                    sampleTile(WidgetKind.COMPUTER, 0, 3, 2, 1),
                    sampleTile(WidgetKind.CHESS, 2, 3, 2, 1),
                    sampleTile(WidgetKind.GAME, 0, 4, 2, 2),
                )
            }
            CardGrid(around, GridKind.DETAIL, null, null, live = false, warmUp = false)
            Box(Modifier.offset(0.dp, step)) { tile(Modifier.size(span(2, cell))) }
        }
    }

    @Composable
    private fun Placing(look: PlaceLook, ms: Int) {
        SharedTransitionLayout {
            val shared: SharedTransitionScope = this
            AnimatedContent(
                ms > PLACED_AT,
                transitionSpec = { fadeIn(tween(FADE_MS * 2, FADE_MS)) togetherWith fadeOut(tween(FADE_MS)) },
            ) { landed ->
                val visible = this
                val tile = with(shared) {
                    Modifier.sharedBounds(rememberSharedContentState("tile"), visible, resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds)
                }
                if (landed) {
                    Landed { size -> Sneaker(StageShot(version = 3, ms = ms), TileSize.SQUARE, 22.dp, tile.then(size)) }
                } else {
                    Stage(placeFlow(ms), look, tileModifier = tile)
                }
            }
        }
    }

    @Composable
    private fun Frame(title: String, note: String, hero: @Composable () -> Unit, bottom: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.fillMaxSize()) {
            FactoryBar()
            Column(Modifier.fillMaxWidth().weight(1f).clipToBounds(), Arrangement.Center, Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(344.dp), Alignment.Center) { hero() }
                Text(title, Modifier.padding(horizontal = 32.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
                Text(
                    note,
                    Modifier.padding(start = 40.dp, end = 40.dp, top = 8.dp),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = GAP.dp).padding(top = 16.dp, bottom = 20.dp),
                Arrangement.spacedBy(12.dp),
                content = bottom,
            )
        }
    }

    @Composable
    private fun Examples() {
        Row(Modifier.wrapContentSize(unbounded = true), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            ProgramTile(MOOD, 2, 2, Modifier.size(170.dp), 28.dp)
            ProgramTile(COFFEE, 2, 2, Modifier.size(284.dp), 38.dp)
            ProgramTile(COMMITS, 2, 2, Modifier.size(170.dp), 28.dp)
        }
    }

    @Composable
    private fun Waiting(icon: String) {
        val colors = MaterialTheme.colorScheme
        Box(contentAlignment = Alignment.Center) {
            LoadingIndicator(Modifier.requiredSize(340.dp), color = colors.secondaryContainer)
            Symbol(icon, size = 112.dp, tint = colors.onSecondaryContainer)
        }
    }

    @Composable
    private fun Blank() {
        val colors = MaterialTheme.colorScheme
        Box(Modifier.size(284.dp).background(colors.surfaceContainerHigh, RoundedCornerShape(38.dp)), Alignment.Center) {
            Symbol("design_services", size = 96.dp, tint = colors.primary)
        }
    }

    @Composable
    private fun Big(text: String, icon: String? = null, strong: Boolean = true) {
        val colors = MaterialTheme.colorScheme
        val ink = if (strong) colors.onPrimary else colors.onSecondaryContainer
        Row(
            Modifier.fillMaxWidth().height(60.dp).background(if (strong) colors.primary else colors.secondaryContainer, CircleShape),
            Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            if (icon != null) Symbol(icon, tint = ink)
            Text(text, style = MaterialTheme.typography.titleMedium, color = ink)
        }
    }

    @Composable
    private fun Quiet(text: String) = Box(Modifier.fillMaxWidth().height(48.dp), Alignment.Center) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }

    @Composable
    private fun Welcome() = Frame("Make your own tile", "Describe it, and your agent draws it", { Examples() }) {
        Big("Connect an agent")
        Quiet("No agent at hand, use a chat")
    }

    @Composable
    private fun Pairing() = Frame(
        "Open Fresence on your computer",
        "A line for the agent is waiting there. Once it answers, the factory goes on here",
        { Waiting("computer") },
    ) { Big("Cancel", strong = false) }

    @Composable
    private fun Chat() = Frame("Through any chat", "Send the task to an agent in a chat, copy the reply and paste it here", { Examples() }) {
        Ask(StageShot(typed = "Coffee: how many cups a day"), "", sends = false)
        Big("Copy the task", "content_copy")
        Big("Paste the reply", "content_paste", strong = false)
    }

    @Composable
    private fun First() = Frame("What shall we draw?", "Agent connected", {
        Blank()
    }) { Request(StageShot(), "For example, how I slept", listOf("Sleep", "Server", "Days to vacation")) }

    @Composable
    private fun Away() = Frame("Agent offline", "The request is kept and goes out when it is back. The knobs work without it", { Lone() }) {
        Panel(StageTool.ASK, StageShot(typed = "Brighter laces"))
        PlaceWide(StageShot())
    }

    @Composable
    private fun Broken() = Frame("The new version did not start", "The last working one is on screen", { Lone() }) {
        Big("Ask for a fix", "build", strong = false)
        PlaceWide(StageShot())
    }

    @Composable
    private fun Lone() = Sneaker(StageShot(version = 3), TileSize.SQUARE, 38.dp, Modifier.size(284.dp))

    @Composable
    private fun Side(content: @Composable ColumnScope.() -> Unit) {
        Column(
            Modifier.fillMaxHeight().padding(16.dp).width(400.dp).background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(28.dp))
                .padding(20.dp),
            Arrangement.spacedBy(16.dp),
            content = content,
        )
    }

    @Composable
    private fun WindowConnect() {
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                FactoryBar(Modifier.offset(y = (-20).dp))
                Column(Modifier.fillMaxWidth().weight(1f), Arrangement.Center, Alignment.CenterHorizontally) {
                    Examples()
                    Text("Make your own tile", Modifier.padding(top = 32.dp), style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Describe it, and your agent draws it",
                        Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Side {
                Column(Modifier.fillMaxWidth().background(colors.primaryContainer, RoundedCornerShape(24.dp)).padding(20.dp)) { PasteToAgent() }
                Text(
                    "Any agent on this computer will do. Once is enough: after that it sees your requests, from the phone too",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                )
                Box(Modifier.weight(1f))
                Quiet("No agent at hand, use a chat")
            }
        }
    }

    @Composable
    private fun WindowTune() {
        val shot = StageShot(version = 3, sole = 1.4f)
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                FactoryBar(Modifier.offset(y = (-20).dp))
                Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) { Hero(shot) }
                Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 32.dp).width(480.dp)) {
                    Panel(StageTool.ASK, shot.copy(typed = "Brighter laces"))
                }
            }
            Side {
                Part("Details") { Panel(StageTool.KNOBS, shot) }
                Part("Color") { Tones(shot) }
                Part("Size") { Sizes(shot) }
                Part("States") { Panel(StageTool.STATES, shot) }
                Box(Modifier.weight(1f))
                PlaceWide(shot)
            }
        }
    }

    @Composable
    private fun Part(title: String, content: @Composable () -> Unit) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }

    private fun sheet(name: String, vararg phones: Pair<StudioTheme, @Composable () -> Unit>) {
        val width = phones.size * PHONE_W + (phones.size - 1) * GAP
        ImageComposeScene((width * PHONE_SCALE).toInt(), (PHONE_H * PHONE_SCALE).toInt(), Density(PHONE_SCALE)) {
            Row(horizontalArrangement = Arrangement.spacedBy(GAP.dp)) { for ((theme, content) in phones) Phone(theme, FactoryState(), content = content) }
        }.use { saveMockup("agent-factory/$name", it.settle(waitMs = 1000, frames = 150)) }
    }

    private fun window(name: String, theme: StudioTheme, content: @Composable () -> Unit) {
        val (width, height) = Window.width.value to Window.height.value
        ImageComposeScene((width * WINDOW_SCALE).toInt(), (height * WINDOW_SCALE).toInt(), Density(WINDOW_SCALE)) {
            Phone(theme, FactoryState(), wide = Window, content = content)
        }.use { saveMockup("agent-factory/$name", it.settle(waitMs = 1000, frames = 150)) }
    }

    private fun place(name: String, look: PlaceLook) {
        val clock = SceneClock()
        var ms by mutableIntStateOf(0)
        ImageComposeScene((PHONE_W * PHONE_SCALE).toInt(), (PHONE_H * PHONE_SCALE).toInt(), Density(PHONE_SCALE), coroutineContext = clock) {
            Phone(StudioTheme.GREEN_DARK, FactoryState(touch = placeFlow(ms).touch)) { Placing(look, ms) }
        }.use { scene ->
            scene.settle(waitMs = 1500).close()
            saveVideo("agent-factory/$name", scene, durationMs = PLACE_MS, clock = clock) { ms = it }
        }
    }

    @Test
    fun placeSheet() = sheet(
        "place",
        StudioTheme.GREEN_DARK to { Stage(StageShot(version = 3), PlaceLook.WIDE) },
        StudioTheme.GREEN_DARK to { Stage(StageShot(tool = null, working = "Drawing the laces"), PlaceLook.WIDE) },
        StudioTheme.GREEN_DARK to { Stage(StageShot(version = 3), PlaceLook.SQUARE) },
        StudioTheme.GREEN_DARK to { Stage(StageShot(tool = null, working = "Drawing the laces"), PlaceLook.SQUARE) },
    )

    @Test
    fun connectSheet() = sheet(
        "connect",
        StudioTheme.GREEN_DARK to { Welcome() },
        StudioTheme.GREEN_DARK to { Pairing() },
        StudioTheme.GREEN_DARK to { First() },
        StudioTheme.VIOLET_LIGHT to { Chat() },
    )

    @Test
    fun troubleSheet() = sheet("trouble", StudioTheme.GREEN_DARK to { Away() }, StudioTheme.VIOLET_LIGHT to { Broken() })

    @Test
    fun windowConnect() = window("window-connect", StudioTheme.GREEN_DARK) { WindowConnect() }

    @Test
    fun windowTune() = window("window-tune", StudioTheme.GREEN_DARK) { WindowTune() }

    @Test
    fun placeWideClip() = place("place-wide", PlaceLook.WIDE)

    @Test
    fun placeSquareClip() = place("place-square", PlaceLook.SQUARE)
}
