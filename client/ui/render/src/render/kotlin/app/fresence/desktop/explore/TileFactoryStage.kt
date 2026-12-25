@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.desktop.explore

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.scene.rememberSceneMeasure
import app.fresence.demo.DEMO_START
import app.fresence.desktop.SceneClock
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.uikit.LocalNow
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.Motion
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Test
import kotlin.math.roundToInt

private const val PHONE_W = 412
private const val PHONE_H = 892
private const val PHONE_SCALE = 2f
private const val GAP = 16
private const val SOLE_FROM = 0.5f
private const val SOLE_RANGE = 1.5f
private const val TOOLS_MS = 19_600
private const val TYPED = "Thicker sole, and laces"

internal enum class StageTool(val icon: String, val label: String) {
    ASK("edit", "Ask"),
    KNOBS("tune", "Details"),
    TONE("palette", "Color"),
    SIZE("aspect_ratio", "Size"),
    STATES("visibility", "States"),
}

internal enum class PlaceLook { SQUARE, WIDE }

internal enum class TileSize(val cols: Int, val rows: Int, val corner: Dp) {
    DOT(1, 1, 28.dp),
    BAR(2, 1, 38.dp),
    STRIP(4, 1, 28.dp),
    SQUARE(2, 2, 38.dp),
    WIDE(4, 2, 38.dp),
}

internal data class StageShot(
    val tool: StageTool? = StageTool.KNOBS,
    val version: Int = 2,
    val working: String? = null,
    val sole: Float = 1f,
    val tone: String = "primary",
    val size: TileSize = TileSize.SQUARE,
    val moment: FactoryMoment = FactoryMoment.NOW,
    val typed: String = "",
    val touch: String? = null,
    val along: Float = 0.5f,
    val ms: Int = 0,
)

private fun toolsFlow(ms: Int): StageShot {
    val sole = when {
        ms < 900 -> 1f
        ms < 1700 -> 1f + 0.9f * (ms - 900) / 800
        ms < 2300 -> 1.9f - 0.5f * (ms - 1700) / 600
        else -> 1.4f
    }
    val taps = listOf(
        3000 to StageTool.TONE.label, 3700 to "tertiary", 5000 to StageTool.SIZE.label, 5700 to TileSize.WIDE.name, 6900 to TileSize.DOT.name,
        8100 to TileSize.SQUARE.name, 9200 to StageTool.STATES.label, 9900 to FactoryMoment.MORNING.label, 11_100 to FactoryMoment.GOAL.label,
        12_600 to FactoryMoment.NOW.label, 13_500 to StageTool.ASK.label, 15_900 to "send",
    )
    fun after(name: String) = taps.first { it.second == name }.first.let { ms >= it + 120 }
    val tool = when {
        after("send") && ms < 18_600 -> null
        after(StageTool.ASK.label) -> StageTool.ASK
        after(StageTool.STATES.label) -> StageTool.STATES
        after(StageTool.SIZE.label) -> StageTool.SIZE
        after(StageTool.TONE.label) -> StageTool.TONE
        else -> StageTool.KNOBS
    }
    return StageShot(
        tool = tool,
        version = if (ms < 17_400) 2 else 3,
        working = if (tool == null) "Drawing the laces" else null,
        sole = sole,
        tone = if (after("tertiary")) "tertiary" else "primary",
        size = when {
            after(TileSize.SQUARE.name) -> TileSize.SQUARE
            after(TileSize.DOT.name) -> TileSize.DOT
            after(TileSize.WIDE.name) -> TileSize.WIDE
            else -> TileSize.SQUARE
        },
        moment = when {
            after(FactoryMoment.NOW.label) -> FactoryMoment.NOW
            after(FactoryMoment.GOAL.label) -> FactoryMoment.GOAL
            after(FactoryMoment.MORNING.label) -> FactoryMoment.MORNING
            else -> FactoryMoment.NOW
        },
        typed = if (ms > 16_020) "" else TYPED.take(((ms - 14_100) / 60).coerceAtLeast(0)),
        touch = if (ms in 700..2400) "sole" else taps.firstOrNull { ms in it.first..it.first + 260 }?.second,
        along = (sole - SOLE_FROM) / SOLE_RANGE,
        ms = ms,
    )
}

@Composable
internal fun Stage(shot: StageShot, place: PlaceLook, modifier: Modifier = Modifier, tileModifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        FactoryBar()
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds(), Alignment.Center) { Hero(shot, tileModifier = tileModifier) }
        Column(
            Modifier.fillMaxWidth().height(if (place == PlaceLook.WIDE) 312.dp else 256.dp).padding(horizontal = GAP.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom),
        ) {
            AnimatedContent(shot.tool, Modifier.weight(1f), transitionSpec = { fadeIn() togetherWith fadeOut() }) { tool ->
                Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { if (tool != null) Panel(tool, shot) }
            }
            when (place) {
                PlaceLook.SQUARE -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    ToolPill(shot, Modifier.weight(1f))
                    PlaceSquare(shot)
                }

                PlaceLook.WIDE -> {
                    ToolRow(shot)
                    PlaceWide(shot)
                }
            }
        }
    }
}

@Composable
internal fun Hero(shot: StageShot, modifier: Modifier = Modifier, tileModifier: Modifier = Modifier) {
    val working = shot.working != null
    val target = when (shot.size) {
        TileSize.DOT -> DpSize(168.dp, 168.dp)
        TileSize.BAR -> DpSize(284.dp, 134.dp)
        TileSize.STRIP -> DpSize(380.dp, 88.dp)
        TileSize.SQUARE -> DpSize(284.dp, 284.dp)
        TileSize.WIDE -> DpSize(380.dp, 185.dp)
    }
    val width by animateDpAsState(target.width, Motion.panel())
    val height by animateDpAsState(target.height, Motion.panel())
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(344.dp).fillMaxWidth(), Alignment.Center) {
            Behind(working)
            Row(
                Modifier.wrapContentSize(unbounded = true),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Neighbour(shot, shot.version - 1)
                Box(contentAlignment = Alignment.Center) {
                    Sneaker(shot, shot.size, shot.size.corner, tileModifier.size(width, height))
                }
                Box(Modifier.size(170.dp))
            }
        }
        Row(Modifier.height(32.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Changing(shot.working ?: FactoryNotes[shot.version]) { Text(it, style = MaterialTheme.typography.titleLarge) }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (version in 1..3) {
                val on = version == shot.version
                val wide by animateDpAsState(if (on) 24.dp else 8.dp)
                val colors = MaterialTheme.colorScheme
                Box(
                    Modifier.size(wide, 8.dp).alpha(if (version > shot.version) 0f else 1f)
                        .background(if (on) colors.primary else colors.outlineVariant, CircleShape),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Behind(working: Boolean) {
    AnimatedVisibility(working, enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(targetScale = 0.8f)) {
        LoadingIndicator(Modifier.requiredSize(452.dp), color = MaterialTheme.colorScheme.secondaryContainer)
    }
}

@Composable
private fun Neighbour(shot: StageShot, version: Int) {
    val shown = version > 0 && shot.size == TileSize.SQUARE && shot.working == null
    val alpha by animateFloatAsState(if (shown) 1f else 0f)
    Box(Modifier.size(170.dp).alpha(alpha)) {
        if (version > 0) Sneaker(shot.copy(version = version, moment = FactoryMoment.NOW), TileSize.SQUARE, 28.dp, Modifier.fillMaxSize())
    }
}

@Composable
internal fun Sneaker(shot: StageShot, size: TileSize, radius: Dp, modifier: Modifier = Modifier) = ProgramTile(
    "factory/s${shot.version}",
    size.cols,
    size.rows,
    modifier,
    radius,
    shot.ms,
    buildJsonObject { put("steps", JsonPrimitive(shot.moment.steps)) },
    buildJsonObject {
        put("sole", JsonPrimitive(shot.sole))
        put("tone", JsonPrimitive(shot.tone))
    },
)

@Composable
internal fun Panel(tool: StageTool, shot: StageShot) {
    when (tool) {
        StageTool.ASK -> Request(shot, "What to change?", listOf("Bigger", "Calmer", "Another shape"))

        StageTool.KNOBS -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GoalSlider()
            FatSlider("Sole", "${(shot.sole * 100).roundToInt()}%", (shot.sole - SOLE_FROM) / SOLE_RANGE, Modifier.spot("sole"))
        }

        StageTool.TONE -> Tones(shot)

        StageTool.SIZE -> Sizes(shot)

        StageTool.STATES -> Moments(FactoryState(moment = shot.moment))
    }
}

@Composable
internal fun Request(shot: StageShot, hint: String, ideas: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (idea in ideas) Idea(idea) }
        Ask(shot, hint)
    }
}

@Composable
private fun Idea(text: String) {
    Box(Modifier.height(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape).padding(horizontal = 16.dp), Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun Ask(shot: StageShot, hint: String, modifier: Modifier = Modifier, sends: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().height(64.dp).background(colors.surfaceContainerHighest, CircleShape).padding(start = 24.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            shot.typed.ifEmpty { hint },
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = if (shot.typed.isEmpty()) colors.onSurfaceVariant else colors.onSurface,
            maxLines = 1,
        )
        if (sends) {
            Box(
                Modifier.spot("send").size(48.dp).background(if (shot.typed.isEmpty()) colors.surfaceContainerHigh else colors.primary, CircleShape),
                Alignment.Center,
            ) {
                Symbol(if (shot.typed.isEmpty()) "mic" else "arrow_upward", tint = if (shot.typed.isEmpty()) colors.onSurfaceVariant else colors.onPrimary)
            }
        }
    }
}

@Composable
internal fun Tones(shot: StageShot) {
    val colors = MaterialTheme.colorScheme
    val tones = listOf(
        Triple("primary", colors.primaryContainer, colors.onPrimaryContainer),
        Triple("secondary", colors.secondaryContainer, colors.onSecondaryContainer),
        Triple("tertiary", colors.tertiaryContainer, colors.onTertiaryContainer),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((tone, plate, ink) in tones) {
            val on by animateDpAsState(if (shot.tone == tone) 28.dp else 16.dp)
            Box(Modifier.spot(tone).weight(1f).height(72.dp).background(plate, RoundedCornerShape(on)), Alignment.Center) {
                if (shot.tone == tone) Symbol("check", tint = ink) else Box(Modifier.size(24.dp).background(ink, CircleShape))
            }
        }
    }
}

@Composable
internal fun Sizes(shot: StageShot) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (size in TileSize.entries) {
            val on = size == shot.size
            val corner by animateDpAsState(if (on) 28.dp else 16.dp)
            Box(
                Modifier.spot(size.name).weight(1f).height(72.dp)
                    .background(if (on) colors.secondaryContainer else colors.surfaceContainerHigh, RoundedCornerShape(corner)),
                Alignment.Center,
            ) {
                Box(
                    Modifier.size(12.dp * size.cols, 12.dp * size.rows)
                        .background(if (on) colors.onSecondaryContainer else colors.onSurfaceVariant, RoundedCornerShape(4.dp)),
                )
            }
        }
    }
}

@Composable
internal fun FactoryBar(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 36.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = {}) { Symbol("arrow_back") }
        Text("Tile factory", Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun PlaceSquare(shot: StageShot) {
    val colors = MaterialTheme.colorScheme
    val busy = shot.working != null
    val corner by animateDpAsState(if (busy) 32.dp else 20.dp)
    val fill by animateColorAsState(if (busy) colors.secondaryContainer else colors.primary)
    Box(Modifier.spot("place").size(64.dp).background(fill, RoundedCornerShape(corner)), Alignment.Center) {
        AnimatedContent(busy, transitionSpec = { fadeIn() togetherWith fadeOut() }) {
            Symbol(if (it) "stop" else "check", size = 28.dp, tint = if (it) colors.onSecondaryContainer else colors.onPrimary)
        }
    }
}

@Composable
internal fun PlaceWide(shot: StageShot, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val busy = shot.working != null
    val corner by animateDpAsState(if (busy) 18.dp else 30.dp)
    val fill by animateColorAsState(if (busy) colors.secondaryContainer else colors.primary)
    Box(modifier.spot("place").fillMaxWidth().height(60.dp).background(fill, RoundedCornerShape(corner)), Alignment.Center) {
        AnimatedContent(busy, transitionSpec = { fadeIn() togetherWith fadeOut() }) {
            Text(
                if (it) "Stop" else "Add to card",
                style = MaterialTheme.typography.titleMedium,
                color = if (it) colors.onSecondaryContainer else colors.onPrimary,
            )
        }
    }
}

@Composable
private fun ToolPill(shot: StageShot, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val awake by animateFloatAsState(if (shot.working == null) 1f else 0.38f)
    Row(
        modifier.height(64.dp).background(colors.surfaceContainerHigh, CircleShape).padding(8.dp).alpha(awake),
        Arrangement.SpaceBetween,
        Alignment.CenterVertically,
    ) {
        for (tool in StageTool.entries) {
            val on = tool == shot.tool
            Row(
                Modifier.spot(tool.label).height(48.dp).background(if (on) colors.secondaryContainer else colors.surfaceContainerHigh, CircleShape)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Symbol(tool.icon, tint = if (on) colors.onSecondaryContainer else colors.onSurfaceVariant)
                AnimatedVisibility(on, enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()) {
                    Text(
                        tool.label,
                        Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSecondaryContainer,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolRow(shot: StageShot) {
    val colors = MaterialTheme.colorScheme
    val awake by animateFloatAsState(if (shot.working == null) 1f else 0.38f)
    Row(Modifier.fillMaxWidth().alpha(awake)) {
        for (tool in StageTool.entries) {
            val on = tool == shot.tool
            val wide by animateDpAsState(if (on) 60.dp else 40.dp, Motion.panel())
            Column(Modifier.spot(tool.label).weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(wide, 34.dp).clip(CircleShape).background(if (on) colors.secondaryContainer else colors.surface),
                    Alignment.Center,
                ) { Symbol(tool.icon, tint = if (on) colors.onSecondaryContainer else colors.onSurfaceVariant) }
                Text(
                    tool.label,
                    Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (on) colors.onSurface else colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun Phone(
    theme: StudioTheme,
    touch: FactoryState,
    modifier: Modifier = Modifier,
    wide: DpSize = DpSize(PHONE_W.dp, PHONE_H.dp),
    content: @Composable () -> Unit,
) {
    StudioSurface(theme) {
        val measure = rememberSceneMeasure()
        CompositionLocalProvider(
            LocalTileShelf provides remember { TileShelf(measure) },
            LocalTouchSpots provides remember { TouchSpots() },
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            LocalContentColor provides MaterialTheme.colorScheme.onSurface,
        ) {
            Box(modifier.size(wide).background(MaterialTheme.colorScheme.surface)) {
                content()
                Finger(touch)
            }
        }
    }
}

class TileFactoryStageMockups {
    init {
        useRenderImageLoader()
    }

    private fun flow(name: String, durationMs: Int, at: (Int) -> StageShot) {
        val clock = SceneClock()
        var ms by mutableIntStateOf(0)
        ImageComposeScene((PHONE_W * PHONE_SCALE).toInt(), (PHONE_H * PHONE_SCALE).toInt(), Density(PHONE_SCALE), coroutineContext = clock) {
            val shot = at(ms)
            Phone(StudioTheme.GREEN_DARK, FactoryState(touch = shot.touch, along = shot.along)) { Stage(shot, PlaceLook.WIDE) }
        }.use { scene ->
            scene.settle(waitMs = 1000).close()
            saveVideo("agent-factory/$name", scene, durationMs = durationMs, clock = clock) { ms = it }
        }
    }

    @Test
    fun toolsSheet() {
        val shots = listOf(
            StudioTheme.GREEN_DARK to StageShot(StageTool.ASK, typed = TYPED),
            StudioTheme.GREEN_DARK to StageShot(StageTool.KNOBS, 3, sole = 1.4f),
            StudioTheme.GREEN_DARK to StageShot(StageTool.TONE, 3, sole = 1.4f, tone = "tertiary"),
            StudioTheme.VIOLET_LIGHT to StageShot(StageTool.SIZE, 3, sole = 1.4f, size = TileSize.WIDE),
            StudioTheme.VIOLET_LIGHT to StageShot(StageTool.STATES, 3, sole = 1.4f, moment = FactoryMoment.GOAL),
        )
        val width = shots.size * PHONE_W + (shots.size - 1) * GAP
        ImageComposeScene((width * PHONE_SCALE).toInt(), (PHONE_H * PHONE_SCALE).toInt(), Density(PHONE_SCALE)) {
            Row(horizontalArrangement = Arrangement.spacedBy(GAP.dp)) {
                for ((theme, shot) in shots) Phone(theme, FactoryState()) { Stage(shot, PlaceLook.WIDE) }
            }
        }.use { saveMockup("agent-factory/tools", it.settle(waitMs = 1000, frames = 150)) }
    }

    @Test
    fun toolsFlowClip() = flow("tools-flow", TOOLS_MS, ::toolsFlow)
}
