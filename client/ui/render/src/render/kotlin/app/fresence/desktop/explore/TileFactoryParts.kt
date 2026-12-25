@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.desktop.explore

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.scene.SceneTile
import app.fresence.desktop.mainUnsynced
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.MonoFamily
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.math.roundToInt
import kotlin.time.Duration

internal enum class FactoryStage { CONNECT, WAIT, WORK, READY, PLACED }

internal enum class FactoryMoment(val label: String, val steps: Int) { NOW("Now", 6400), MORNING("Morning", 900), GOAL("Goal", 11_240) }

internal data class FactoryState(
    val stage: FactoryStage = FactoryStage.CONNECT,
    val version: Int = 0,
    val status: String = "",
    val sole: Float = 1f,
    val tone: String = "primary",
    val moment: FactoryMoment = FactoryMoment.NOW,
    val touch: String? = null,
    val along: Float = 0.5f,
    val ms: Int = 0,
) {
    val working get() = stage == FactoryStage.WORK
    val linked get() = stage >= FactoryStage.WORK
}

internal const val FACTORY_ASK = "Today's steps as a sneaker, goal 10 thousand"
internal const val FACTORY_MORE = "Thicker sole, and laces"
internal val FactoryNotes = listOf("", "Outline", "Fills from the heel", "Sole and laces")

internal const val FACTORY_FLOW_MS = 16_500

private const val SOLE_FROM = 0.5f
private const val SOLE_RANGE = 1.5f

internal fun factoryFlow(ms: Int): FactoryState {
    val sole = when {
        ms < 9400 -> 1f
        ms < 10_300 -> 1f + 0.8f * (ms - 9400) / 900
        ms < 11_100 -> 1.8f - 0.4f * (ms - 10_300) / 800
        else -> 1.4f
    }
    val base = when {
        ms < 1400 -> FactoryState()
        ms < 3000 -> FactoryState(FactoryStage.WAIT)
        ms < 4400 -> FactoryState(FactoryStage.WORK, 0, "Reading steps")
        ms < 5900 -> FactoryState(FactoryStage.WORK, 1, "Drawing the sneaker")
        ms < 7800 -> FactoryState(FactoryStage.WORK, 2, "Making the sole thicker")
        ms < 15_300 -> FactoryState(FactoryStage.READY, 3)
        else -> FactoryState(FactoryStage.PLACED, 3)
    }
    return base.copy(
        ms = ms,
        sole = sole,
        tone = if (ms > 12_000) "tertiary" else "primary",
        moment = if (ms in 13_100..14_500) FactoryMoment.GOAL else FactoryMoment.NOW,
        along = (sole - SOLE_FROM) / SOLE_RANGE,
        touch = when (ms) {
            in 1000..1400 -> "connect"
            in 9100..11_300 -> "sole"
            in 11_700..12_050 -> "tertiary"
            in 12_800..13_150 -> FactoryMoment.GOAL.label
            in 14_200..14_550 -> FactoryMoment.NOW.label
            in 15_000..15_350 -> "done"
            else -> null
        },
    )
}

internal class TileShelf(private val measure: (String, String) -> Float) {
    private val programs = mutableMapOf<String, TileProgram>()

    operator fun get(file: String) = programs.getOrPut(file) { TileProgram(mainUnsynced("design/agent-tiles-studio/$file.js").readText(), measure) }
}

internal val LocalTileShelf = staticCompositionLocalOf<TileShelf> { error("no shelf") }

internal class TouchSpots {
    val at = mutableStateMapOf<String, Rect>()
}

internal val LocalTouchSpots = staticCompositionLocalOf<TouchSpots> { error("no spots") }

@Composable
internal fun Modifier.spot(name: String): Modifier = spot(LocalTouchSpots.current, name)

private fun Modifier.spot(spots: TouchSpots, name: String): Modifier = onGloballyPositioned { spots.at[name] = it.boundsInRoot() }

@Composable
internal fun ProgramTile(
    file: String,
    cols: Int,
    rows: Int,
    modifier: Modifier = Modifier,
    radius: Dp = 22.dp,
    ms: Int = 0,
    data: JsonObject = JsonObject(emptyMap()),
    knobs: JsonObject = JsonObject(emptyMap()),
) {
    val program = LocalTileShelf.current[file]
    val scene = remember(program, cols, rows, data, knobs) { program.scene(cols, rows, data, knobs) }
    CompositionLocalProvider(LocalAnimationLimit provides null) {
        SceneTile(scene, modifier.clip(RoundedCornerShape(radius)), pause = Duration.ZERO, wallMs = { STUDIO_NOW + ms })
    }
}

@Composable
internal fun StepsTile(state: FactoryState, cols: Int, rows: Int, modifier: Modifier = Modifier, version: Int = state.version, radius: Dp = 22.dp) {
    ProgramTile(
        "factory/s${version.coerceAtLeast(1)}",
        cols,
        rows,
        modifier,
        radius,
        state.ms,
        buildJsonObject { put("steps", JsonPrimitive(state.moment.steps)) },
        buildJsonObject {
            put("sole", JsonPrimitive(state.sole))
            put("tone", JsonPrimitive(state.tone))
        },
    )
}

@Composable
internal fun FatSlider(name: String, value: String, share: Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme

    @Composable
    fun Words(color: Color, modifier: Modifier = Modifier) =
        Row(modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = color)
            Text(value, style = MaterialTheme.typography.titleMedium, color = color)
        }

    Box(modifier.fillMaxWidth().height(56.dp)) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(
                    share.coerceIn(0.02f, 0.98f),
                ).fillMaxHeight().background(colors.secondaryContainer, RoundedCornerShape(18.dp, 5.dp, 5.dp, 18.dp)),
            )
            Box(Modifier.width(4.dp).fillMaxHeight().background(colors.primary, CircleShape))
            Box(
                Modifier.weight(1f - share.coerceIn(0.02f, 0.98f)).fillMaxHeight()
                    .background(colors.surfaceContainerHighest, RoundedCornerShape(5.dp, 18.dp, 18.dp, 5.dp)),
            )
        }
        Words(colors.onSurface, Modifier.drawWithContent { clipRect(left = size.width * share) { this@drawWithContent.drawContent() } })
        Words(colors.onSecondaryContainer, Modifier.drawWithContent { clipRect(right = size.width * share) { this@drawWithContent.drawContent() } })
    }
}

@Composable
internal fun SoleSlider(state: FactoryState) =
    FatSlider("Sole", "${(state.sole * 100).roundToInt()}%", (state.sole - SOLE_FROM) / SOLE_RANGE, Modifier.spot("sole"))

@Composable
internal fun GoalSlider() = FatSlider("Goal", "10 000", 0.41f)

@Composable
internal fun ToneDots(state: FactoryState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((tone, fill) in listOf("primary" to colors.primary, "secondary" to colors.secondary, "tertiary" to colors.tertiary)) {
            val on = state.tone == tone
            Box(
                Modifier.spot(tone).size(48.dp).then(if (on) Modifier.border(3.dp, colors.onSurface, CircleShape) else Modifier).padding(if (on) 6.dp else 4.dp)
                    .background(fill, CircleShape),
            )
        }
    }
}

@Composable
internal fun Moments(state: FactoryState, modifier: Modifier = Modifier.fillMaxWidth()) {
    val spots = LocalTouchSpots.current
    SegmentedChoice(
        options = FactoryMoment.entries,
        selected = state.moment,
        label = { it.label },
        modifier = modifier,
        itemModifier = { Modifier.spot(spots, it.label) },
        contentPadding = PaddingValues(horizontal = 6.dp),
        onSelect = {},
    )
}

@Composable
internal fun AskField(modifier: Modifier = Modifier, fill: Color = MaterialTheme.colorScheme.surfaceContainerHighest) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.height(56.dp).background(fill, CircleShape).padding(start = 20.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("What to change?", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, maxLines = 1)
        Symbol("mic", tint = colors.onSurfaceVariant)
    }
}

@Composable
internal fun Changing(text: String, modifier: Modifier = Modifier, content: @Composable (String) -> Unit) {
    AnimatedContent(text, modifier, transitionSpec = { (fadeIn() + slideInVertically { it / 2 }) togetherWith fadeOut() using null }) { content(it) }
}

@Composable
internal fun RowScope.Words(title: String, note: String, color: Color) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = color)
        Text(note, style = MaterialTheme.typography.bodyMedium, color = color.copy(alpha = 0.78f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PasteToAgent(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Paste to the agent on your laptop", style = MaterialTheme.typography.titleMedium, color = colors.onPrimaryContainer)
        Row(
            Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "connect to\n127.0.0.1:47800/mcp",
                Modifier.weight(1f),
                fontFamily = MonoFamily,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
            )
            Symbol("content_copy", size = 20.dp, tint = colors.primary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            LoadingIndicator(Modifier.size(28.dp), color = colors.onPrimaryContainer)
            Text("Waiting for the agent", style = MaterialTheme.typography.bodyLarge, color = colors.onPrimaryContainer)
        }
    }
}

@Composable
internal fun Finger(state: FactoryState) {
    val spots = LocalTouchSpots.current
    var last by remember { mutableStateOf(Offset.Zero) }
    state.touch?.let { spots.at[it] }?.let { last = Offset(it.left + it.width * if (state.touch == "sole") state.along else 0.5f, it.center.y) }
    val press by animateFloatAsState(if (state.touch == null) 0f else 1f)
    Box(
        Modifier.offset { IntOffset(last.x.roundToInt() - 22.dp.roundToPx(), last.y.roundToInt() - 22.dp.roundToPx()) }.size(44.dp)
            .alpha(press * 0.35f).background(MaterialTheme.colorScheme.onSurface, CircleShape),
    )
}
