package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.tile.Access
import app.fresence.card.tile.AccessState
import app.fresence.demo.DEMO_START
import app.fresence.demo.SwapKind
import app.fresence.demo.TileSwapFixtures
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.SceneClock
import app.fresence.desktop.renderImageLoader
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.uikit.LocalNow
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.fresenceTypography
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.Form
import fresence.content.v1.GameArt
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import kotlinx.coroutines.CompletableDeferred
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test

private const val WIDTH_DP = 360
private const val HEIGHT_DP = 250
private const val SCALE = 2f
private const val SLOWDOWN = 2
private const val SLOW_ART = "slow-art"

// Art whose fetch waits for a gate the scene opens at a chosen ms, so a late cover is the same in every build.
private object ArtGate {
    @Volatile var open = CompletableDeferred<Unit>()
}

private object GateInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        if (chain.request.data.toString().contains(SLOW_ART)) ArtGate.open.await()
        return chain.proceed()
    }
}

private class Rig(var view: WidgetView, var missing: Boolean = false)

private class Scenario(
    val name: String,
    val view: WidgetView,
    val durationMs: Int,
    val steps: List<Pair<Int, (Rig) -> Unit>>,
    val gateAt: Int? = null,
    val missing: Boolean = false,
)

// Before and after clips of the tile-swap contract: one tile in a card, a state change at a fixed ms, `tile-swap/<name>.mp4` at 2x slow motion.
class TileSwapMockups {
    private lateinit var kinds: List<SwapKind>
    private lateinit var artA: String
    private lateinit var artB: String
    private lateinit var artC: String
    private lateinit var artSlow: String

    private fun art(file: File, from: Int, to: Int): String {
        Surface.makeRasterN32Premul(128, 128).use { surface ->
            surface.canvas.clear(from)
            surface.canvas.drawCircle(88f, 88f, 52f, Paint().apply { color = to })
            file.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        return file.path
    }

    @BeforeTest
    @OptIn(DelicateCoilApi::class)
    fun prepare() {
        val dir = File(System.getProperty("render.dir"), "tile-swap-art").apply { mkdirs() }
        artA = art(File(dir, "a.png"), 0xFF1DB954.toInt(), 0xFF0B3D2E.toInt())
        artB = art(File(dir, "b.png"), 0xFFFF7043.toInt(), 0xFF5D1049.toInt())
        artC = art(File(dir, "c.png"), 0xFFFFD54F.toInt(), 0xFF3E2723.toInt())
        artSlow = art(File(dir, "$SLOW_ART.png"), 0xFF42A5F5.toInt(), 0xFF1A237E.toInt())
        kinds = TileSwapFixtures.kinds(DEMO_START, artA)
        SingletonImageLoader.setUnsafe { renderImageLoader(it, components = { add(GateInterceptor) }) }
    }

    private fun kind(name: String) = kinds.first { it.name == name }

    private fun WidgetView.withMedia(change: (Media) -> Media): WidgetView {
        val shown = state as? WidgetState.Shown ?: return this
        val elements = shown.elements.mapValues { (_, resolved) ->
            val media = resolved.element.media ?: return@mapValues resolved
            resolved.copy(element = resolved.element.copy(media = change(media)))
        }
        return copy(state = shown.copy(elements = elements))
    }

    private fun WidgetView.gameArt(path: String): WidgetView {
        val shown = state as? WidgetState.Shown ?: return this
        val elements = shown.elements.mapValues { (_, resolved) ->
            val game = resolved.element.game ?: return@mapValues resolved
            resolved.copy(element = resolved.element.copy(game = game.copy(art = GameArt(cover = path, header_ = path, hero = path))))
        }
        return copy(state = shown.copy(elements = elements))
    }

    private fun ResolvedElement.charging(on: Boolean): ResolvedElement {
        val battery = element.battery ?: return this
        return copy(element = element.copy(battery = battery.copy(charging = on)))
    }

    private fun WidgetView.charging(on: Boolean): WidgetView {
        val shown = state as? WidgetState.Shown ?: return this
        val rows = batteries.map { row -> row.copy(element = row.element?.charging(on)) }
        return copy(state = shown.copy(elements = shown.elements.mapValues { (_, resolved) -> resolved.charging(on) }), batteries = rows)
    }

    private fun WidgetView.titled(title: String, art: String) = withMedia { it.copy(title = title, artist = "Artist of $title", art_url = art) }

    private fun WidgetView.asVinyl() = copy(widget = widget.copy(forms = listOf(Form.FORM_VINYL), place = widget.place?.copy(cols = 2, rows = 2)))

    private fun WidgetView.asYoutube() = withMedia {
        it.copy(kind = MediaKind.MEDIA_KIND_VIDEO, player = "youtube.com", url = "https://www.youtube.com/watch?v=x", art_url = "")
    }

    private fun show(view: WidgetView): (Rig) -> Unit = { it.view = view }

    private fun scene(rig: androidx.compose.runtime.MutableState<Rig>, tick: androidx.compose.runtime.MutableIntState, clock: SceneClock) =
        ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE), coroutineContext = clock) {
            val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
            CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }, LocalContentColor provides scheme.onSurface) {
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                    Column(Modifier.fillMaxSize().background(scheme.surface).padding(16.dp)) {
                        Column(Modifier.background(scheme.cardSurface, FsCardShape).padding(12.dp)) {
                            tick.value
                            val now = rig.value
                            val access = if (now.missing) AccessState(setOf(Access.NOTIFICATIONS), emptySet()) {} else AccessState.None
                            CardGrid(listOf(now.view), GridKind.DETAIL, photoFile = null, clipFile = null, access = access)
                        }
                    }
                }
            }
        }

    private fun record(s: Scenario) {
        ArtGate.open = CompletableDeferred()
        val clock = SceneClock()
        val rig = mutableStateOf(Rig(s.view, s.missing))
        val tick = mutableIntStateOf(0)
        scene(rig, tick, clock).use { scene ->
            scene.settle(waitMs = 500).close()
            var last = -1
            saveVideo("tile-swap/${s.name}", scene, s.durationMs, slowdown = SLOWDOWN, startNanos = 1_000_000_000L, clock = clock) { ms ->
                if (ms == last) return@saveVideo
                s.steps.filter { last < it.first && ms >= it.first }.forEach { (_, change) -> change(rig.value) }
                if (s.gateAt != null && last < s.gateAt && ms >= s.gateAt) ArtGate.open.complete(Unit)
                tick.value++
                last = ms
            }
        }
    }

    private fun access(on: Boolean): (Rig) -> Unit = { it.missing = on }

    @Test
    fun faceAccessToTile() {
        val first = kind("player").state("first").view
        record(Scenario("face-access-to-tile", first, 3000, listOf(500 to access(false), 1800 to access(true)), missing = true))
    }

    @Test
    fun faceSourcePlayerVinylYoutube() {
        val player = kind("player").state("first").view
        record(
            Scenario(
                "face-source-player-vinyl-youtube",
                player,
                3600,
                listOf(
                    500 to show(player.asVinyl()),
                    1500 to show(player.asYoutube()),
                    2600 to show(player),
                ),
            ),
        )
    }

    @Test
    fun faceRuleLayoutCandidate() {
        val player = kind("player")
        record(
            Scenario(
                "face-rulelayout-candidate-long-title",
                player.state("first").view,
                2800,
                listOf(
                    500 to show(player.state("second").view),
                    1700 to show(player.state("first").view),
                ),
            ),
        )
    }

    @Test
    fun fitTextStep() {
        val measure = kind("measure")
        record(
            Scenario(
                "face-fittext-step",
                measure.state("99").view,
                3600,
                listOf(
                    500 to show(measure.state("100").view),
                    1500 to show(measure.state("long").view),
                    2600 to show(measure.state("5").view),
                ),
            ),
        )
    }

    @Test
    fun batteryOneToTwo() {
        val battery = kind("battery")
        record(
            Scenario(
                "face-battery-1-to-2-devices",
                battery.state("discharging").view,
                2800,
                listOf(
                    500 to show(battery.state("two-devices").view),
                    1700 to show(battery.state("discharging").view),
                ),
            ),
        )
    }

    @Test
    fun batteryTwoToThree() {
        val battery = kind("battery")
        record(
            Scenario(
                "face-battery-2-to-3-to-2-devices",
                battery.state("two-tall").view,
                3200,
                listOf(
                    500 to show(battery.state("three-tall").view),
                    1800 to show(battery.state("two-tall").view),
                ),
            ),
        )
    }

    @Test
    fun kindSwapNoDip() {
        val cell = kind("cell")
        record(
            Scenario(
                "kind-swap-no-dip",
                cell.state("first").view,
                3600,
                listOf(
                    500 to show(cell.state("reading").view),
                    1700 to show(cell.state("absent").view),
                    2700 to show(cell.state("first").view),
                ),
            ),
        )
    }

    @Test
    fun trackChangeWaitsForArt() {
        val start = kind("player").state("first").view.titled("First song", artA)
        val next = start.titled("Second song", artSlowPath())
        record(Scenario("track-change-art-arrives-at-1s", start, 3200, listOf(500 to show(next)), gateAt = 1100))
    }

    @Test
    fun trackChangeArtNeverArrives() {
        val start = kind("player").state("first").view.titled("First song", artA)
        val next = start.titled("Second song", artSlowPath())
        record(Scenario("track-change-art-never-arrives-1.5s-timeout", start, 3600, listOf(500 to show(next))))
    }

    @Test
    fun trackChangeWithArtReady() {
        val start = kind("player").state("first").view.titled("First song", artA)
        record(Scenario("track-change-art-ready", start, 2600, listOf(500 to show(start.titled("Second song", artB)))))
    }

    @Test
    fun interruptChangeMidMove() {
        val a = kind("player").state("first").view.titled("First song", artA)
        val b = a.titled("Second song", artB)
        val c = a.titled("Third song", artA)
        record(Scenario("interrupt-player-change-mid-move", a, 3000, listOf(500 to show(b), 750 to show(c))))
        val game = kind("game")
        record(
            Scenario(
                "interrupt-game-abc-middle-keeps-unveiling",
                game.state("mothwick").view.gameArt(artA),
                3200,
                listOf(
                    500 to show(game.state("mossmail").view.gameArt(artB)),
                    800 to show(game.state("kite-marshals").view.gameArt(artC)),
                ),
            ),
        )
    }

    @Test
    fun interruptAToBToA() {
        val a = kind("player").state("first").view.titled("First song", artA)
        val b = a.titled("Second song", artB)
        record(Scenario("interrupt-player-a-b-a", a, 3000, listOf(500 to show(b), 750 to show(a))))
        val game = kind("game")
        record(
            Scenario(
                "interrupt-game-a-b-a",
                game.state("mothwick").view,
                3200,
                listOf(
                    500 to show(game.state("mossmail").view),
                    800 to show(game.state("mothwick").view),
                ),
            ),
        )
    }

    @Test
    fun gameUnveil() {
        val game = kind("game")
        record(
            Scenario(
                "game-idle-to-game-to-idle",
                game.state("idle").view,
                3200,
                listOf(
                    500 to show(game.state("mothwick").view),
                    1800 to show(game.state("idle").view),
                ),
            ),
        )
    }

    @Test
    fun batterySweepChargingOffMidSweep() {
        val two = kind("battery").state("two-devices").view
        record(
            Scenario(
                "battery-sweep-charging-off-mid-sweep",
                two.charging(false),
                3000,
                listOf(
                    500 to show(two.charging(true)),
                    900 to show(two.charging(false)),
                ),
            ),
        )
    }

    private fun artSlowPath() = artSlow
}
