package app.fresence.desktop.explore

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.scene.Scene
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.rememberSceneMeasure
import app.fresence.desktop.SceneClock
import app.fresence.desktop.mainUnsynced
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.uikit.Button
import app.fresence.uikit.FilterChip
import app.fresence.uikit.IconButton
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.theme.MonoFamily
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.time.Duration

private const val PHONE_W = 412
private const val PHONE_H = 892
private const val PHONE_SCALE = 2f

private enum class FactoryStep { CONNECT, WORK, TUNE }

private data class FactoryUi(
    val step: FactoryStep = FactoryStep.CONNECT,
    val copied: Boolean = false,
    val connected: Boolean = false,
    val version: Int = 0,
    val status: String = "",
    val done: Boolean = false,
    val size: String = "4×2",
    val hot: Boolean = false,
    val fat: Float = 1f,
    val drops: Float = 7f,
    val pace: String = "Normal",
    val touch: String? = null,
)

private const val REQUEST = "GPU load as a lava lamp, turns red when hot"

private fun factoryAt(ms: Int): FactoryUi {
    val ui = when {
        ms < 3400 -> FactoryUi(copied = ms > 1300, connected = ms > 2400)
        ms < 4900 -> FactoryUi(FactoryStep.WORK, version = 0, status = "Reading what nvidia-smi reports")
        ms < 6600 -> FactoryUi(FactoryStep.WORK, version = 1, status = "Got the number, pouring lava")
        ms < 8600 -> FactoryUi(FactoryStep.WORK, version = 2, status = "Teaching it to blush when hot")
        else -> FactoryUi(FactoryStep.TUNE, version = 3, status = "Done", done = true)
    }
    if (ms < 9800) return ui.copy(touch = "copy".takeIf { ms in 1000..1400 })
    val fat = when {
        ms < 13_000 -> 1f
        ms < 13_900 -> 1f + 0.5f * (ms - 13_000) / 900
        ms < 15_000 -> 1.5f - 0.8f * (ms - 13_900) / 1100
        else -> 0.7f + 0.4f * ((ms - 15_000) / 500f).coerceAtMost(1f)
    }
    return ui.copy(
        hot = ms in 10_000..12_300,
        fat = fat,
        size = if (ms < 16_400) {
            "4×2"
        } else if (ms < 17_900) {
            "2×2"
        } else if (ms < 19_300) {
            "4×1"
        } else if (ms < 20_600) {
            "1×1"
        } else {
            "4×2"
        },
        touch = when (ms) {
            in 9800..10_150 -> "hot"
            in 12_050..12_400 -> "now"
            in 12_800..15_600 -> "fat"
            in 16_200..16_550 -> "2×2"
            in 17_700..18_050 -> "4×1"
            in 19_100..19_450 -> "1×1"
            in 20_400..20_750 -> "4×2"
            in 21_600..22_000 -> "place"
            else -> null
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class TileFactoryMockups {
    private val spots = mutableStateMapOf<String, Rect>()

    private fun Modifier.spot(name: String) = onGloballyPositioned { spots[name] = it.boundsInRoot() }

    @Composable
    private fun Factory(ui: FactoryUi, ms: Int) {
        val colors = MaterialTheme.colorScheme
        val measure = rememberSceneMeasure()
        val versions = remember {
            listOf("factory/0.js", "factory/1.js", "factory/2.js", "tiles/gpu.js").map {
                TileProgram(mainUnsynced("design/agent-tiles-studio/$it").readText(), measure)
            }
        }
        CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
            Box(Modifier.fillMaxSize().background(colors.surface)) {
                Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    Row(Modifier.fillMaxWidth().padding(top = 36.dp, bottom = 8.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {}, Modifier.offset(x = (-12).dp)) { Symbol("arrow_back") }
                        Text("Tile factory", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        if (ui.version > 0) Versions(ui.version)
                    }
                    Box(Modifier.fillMaxWidth().height(212.dp).clip(RoundedCornerShape(28.dp)).background(colors.surfaceContainerLow), Alignment.Center) {
                        val (cols, rows) = ui.size.split('×').map { it.toInt() }
                        val drops = ui.drops.roundToInt()
                        val scene: Scene = remember(ui.version, cols, rows, ui.hot, ui.fat, drops, ui.pace) {
                            versions[ui.version].scene(cols, rows, data(ui), knobs(ui))
                        }
                        CompositionLocalProvider(LocalAnimationLimit provides null) {
                            SceneTile(
                                scene,
                                Modifier.clip(RoundedCornerShape(24.dp)),
                                pause = Duration.ZERO,
                                cell = 80.dp,
                                wallMs = { STUDIO_NOW + ms },
                            )
                        }
                    }
                    AnimatedContent(
                        ui.step == FactoryStep.CONNECT,
                        transitionSpec = { (fadeIn() + slideInVertically { it / 12 }) togetherWith fadeOut() },
                    ) { connect ->
                        Column(Modifier.fillMaxSize().padding(top = 16.dp)) { if (connect) Connect(ui) else Work(ui) }
                    }
                }
                Finger(ui.touch, if (ui.touch == "fat") (ui.fat - 0.6f) / 0.9f else 0.5f)
            }
        }
    }

    private fun data(ui: FactoryUi) = if (!ui.hot) {
        JsonObject(emptyMap())
    } else {
        buildJsonObject {
            put("load", JsonPrimitive(96))
            put("temp", JsonPrimitive(88))
        }
    }

    private fun knobs(ui: FactoryUi) = buildJsonObject {
        put("fat", JsonPrimitive(ui.fat))
        put("blobs", JsonPrimitive(ui.drops.roundToInt()))
        put("pace", JsonPrimitive(ui.pace))
    }

    @Composable
    private fun Versions(version: Int) {
        val colors = MaterialTheme.colorScheme
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 1..version) {
                val on = i == version
                Box(
                    Modifier.size(
                        32.dp,
                    ).clip(
                        if (on) MaterialShapes.Cookie9Sided.toShape() else CircleShape,
                    ).background(if (on) colors.primary else colors.surfaceContainerHighest),
                    Alignment.Center,
                ) {
                    Text("$i", style = MaterialTheme.typography.labelLarge, color = if (on) colors.onPrimary else colors.onSurfaceVariant)
                }
            }
        }
    }

    @Composable
    private fun ColumnScope.Connect(ui: FactoryUi) {
        val colors = MaterialTheme.colorScheme
        Text("Connect Claude", style = MaterialTheme.typography.headlineSmall)
        Text(
            "It draws the tile on your computer from your words while you watch here.",
            Modifier.padding(top = 4.dp, bottom = 16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        Step("1", "Paste into a terminal on the computer") {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainerHigh).padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "claude mcp add fresence\n  --transport http\n  http://127.0.0.1:47800/mcp",
                    Modifier.weight(1f).padding(vertical = 10.dp),
                    fontFamily = MonoFamily,
                    style = MaterialTheme.typography.bodySmall,
                )
                IconButton(onClick = {}, Modifier.spot("copy")) { Symbol(if (ui.copied) "check" else "content_copy", size = 20.dp, tint = colors.primary) }
            }
        }
        Step("2", "Say which tile you want") {
            Text("\"$REQUEST\"", Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        Step("3", "Every edit shows up here at once") {}
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.fillMaxWidth().clip(
                RoundedCornerShape(28.dp),
            ).background(if (ui.connected) colors.primaryContainer else colors.surfaceContainerLow).padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val ink = if (ui.connected) colors.onPrimaryContainer else colors.onSurfaceVariant
            if (ui.connected) Symbol("check_circle", size = 28.dp, tint = ink) else LoadingIndicator(Modifier.size(28.dp), color = colors.primary)
            Text(if (ui.connected) "Claude connected" else "Waiting for Claude", style = MaterialTheme.typography.titleMedium, color = ink)
        }
        TextButton(onClick = {}, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp)) { Text("No computer? Use an AI chat") }
    }

    @Composable
    private fun Step(number: String, title: String, content: @Composable ColumnScope.() -> Unit) {
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().padding(bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(36.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(colors.secondaryContainer), Alignment.Center) {
                Text(number, style = MaterialTheme.typography.titleMedium, color = colors.onSecondaryContainer)
            }
            Column(Modifier.weight(1f).padding(top = 6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                content()
            }
        }
    }

    @Composable
    private fun ColumnScope.Work(ui: FactoryUi) {
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().height(60.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (ui.done) Symbol("check_circle", size = 28.dp, tint = colors.primary) else LoadingIndicator(Modifier.size(32.dp), color = colors.primary)
            Column(Modifier.weight(1f)) {
                AnimatedContent(ui.status, transitionSpec = { (fadeIn() + slideInVertically { it / 2 }) togetherWith fadeOut() }) {
                    Text(it, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                }
                Text(REQUEST, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        val shown by animateFloatAsState(if (ui.done) 1f else 0f)
        Column(Modifier.weight(1f).padding(top = 12.dp).alpha(shown)) {
            SegmentedChoice(
                options = listOf("1×1", "2×1", "2×2", "4×1", "4×2"),
                selected = ui.size,
                label = { it },
                itemModifier = { Modifier.spot(it) },
                contentPadding = PaddingValues(horizontal = 8.dp),
                onSelect = {},
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!ui.hot, {}, { Text("Now 34%") }, Modifier.spot("now"))
                FilterChip(ui.hot, {}, { Text("When hot") }, Modifier.spot("hot"))
            }
            Knob("Density", "${(ui.fat * 100).roundToInt()}%") { Slider(ui.fat, {}, Modifier.spot("fat"), valueRange = 0.6f..1.5f) }
            Knob("Drops", "${ui.drops.roundToInt()}") { Slider(ui.drops, {}, valueRange = 3f..10f) }
            Knob("Motion", "15 s after opening") {
                SegmentedChoice(listOf("Calm", "Lively"), "Lively", {
                    it
                }, Modifier.fillMaxWidth().padding(top = 6.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {}
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).height(56.dp).clip(CircleShape).background(colors.surfaceContainerHigh).padding(start = 20.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("What to change?", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                Symbol("mic", tint = colors.onSurfaceVariant)
            }
            Button(onClick = {}, Modifier.height(56.dp).spot("place").alpha(shown), enabled = ui.done) { Text("Add to card") }
        }
    }

    @Composable
    private fun Knob(name: String, value: String, control: @Composable () -> Unit) {
        Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Row {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            control()
        }
    }

    @Composable
    private fun Finger(touch: String?, along: Float) {
        var last by remember { mutableStateOf(Offset.Zero) }
        touch?.let { spots[it] }?.let { last = Offset(it.left + it.width * along, it.center.y) }
        val press by animateFloatAsState(if (touch == null) 0f else 1f)
        Box(
            Modifier.offset { IntOffset(last.x.roundToInt() - 22.dp.roundToPx(), last.y.roundToInt() - 22.dp.roundToPx()) }.size(44.dp)
                .alpha(press * 0.35f).background(MaterialTheme.colorScheme.onSurface, CircleShape),
        )
    }

    private fun phone(theme: StudioTheme, clock: SceneClock?, ui: () -> Pair<FactoryUi, Int>): ImageComposeScene {
        val content: @Composable () -> Unit = {
            StudioSurface(theme) {
                val (state, ms) = ui()
                Factory(state, ms)
            }
        }
        val w = (PHONE_W * PHONE_SCALE).toInt()
        val h = (PHONE_H * PHONE_SCALE).toInt()
        return if (clock ==
            null
        ) {
            ImageComposeScene(w, h, Density(PHONE_SCALE), content = content)
        } else {
            ImageComposeScene(w, h, Density(PHONE_SCALE), coroutineContext = clock, content = content)
        }
    }

    private fun still(name: String, theme: StudioTheme, at: Int) = phone(theme, null) {
        factoryAt(at) to at
    }.use { saveMockup("agent-studio/$name", it.settle(frames = 150)) }

    @Test
    fun connect() = still("factory-connect", StudioTheme.GREEN_DARK, 500)

    @Test
    fun tune() = still("factory-tune", StudioTheme.GREEN_DARK, 9500)

    @Test
    fun tuneLight() = still("factory-tune-light", StudioTheme.VIOLET_LIGHT, 9500)

    @Test
    fun flow() {
        val clock = SceneClock()
        var at by mutableIntStateOf(0)
        phone(StudioTheme.GREEN_DARK, clock) { factoryAt(at) to at }.use { scene ->
            saveVideo("agent-studio/factory-flow", scene, durationMs = 22_500, clock = clock) { at = it }
        }
    }
}
