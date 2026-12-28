package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.boundsOf
import app.fresence.desktop.exact
import app.fresence.desktop.onUiThread
import app.fresence.desktop.saveMockup
import app.fresence.desktop.tileagent.tileSchemes
import app.fresence.desktop.useRenderImageLoader
import app.fresence.desktop.withPostsOnDisk
import app.fresence.model.Agent
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileAgentModel
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.WorkTile
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.EditorScope
import app.fresence.ui.editor.EditorState
import app.fresence.ui.editor.sets.PanelSets
import app.fresence.ui.editor.sets.SetsState
import app.fresence.ui.factory.AskState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.place
import app.fresence.ui.platform.LayoutClass
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.util.Locale
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private const val SHOT_SCALE = 2f
private const val ASKED = "asked"
private const val REQUEST = "Карточка про ночной Токио"
private val CLICK = Offset(470f, 265f)
private val REPLACED = Offset(410f, 410f)
private val SMALL = TileSize(2, 2)
private val WIDE = TileSize(4, 2)

private enum class Asking { NOTHING, IN_WORK, MADE }

class ZonesBuildShots {
    private val platform = DesktopPlatform()

    @Test
    fun draw() {
        Locale.setDefault(Locale.forLanguageTag("ru"))
        useRenderImageLoader()
        for (theme in listOf("dark", "light")) {
            shoot("tiles", theme)
            shoot("tile", theme) { click(CLICK * SHOT_SCALE) }
            shoot("idle", theme, field = "")
            shoot("typing", theme, field = REQUEST)
            shoot("agents", theme, field = REQUEST) { click(centreOf("GPT-6.2-Sol, high")) }
            shoot("own-tile", theme, field = "") { click(CLICK * SHOT_SCALE) }
            shoot("work", theme, field = "", asking = Asking.IN_WORK)
            shoot("done", theme, field = "", asking = Asking.MADE)
            shoot("sets", theme, field = "") { click(centreOf("Наборы")) }
            shoot("settings", theme, field = "") { place() }
            shoot("versions", theme, field = "") {
                place()
                click(centreOf("Версии"))
            }
            shoot("set-open", theme, field = "") {
                click(centreOf("Наборы"))
                run(60, 400)
                click(centreOf("Мой стол") - Offset(0f, 60f) * SHOT_SCALE)
            }
            shoot("remake", theme, field = "и покрупнее") {
                click(CLICK * SHOT_SCALE)
                run(60, 400)
                click(centreOf("Свой"))
            }
        }
    }

    private fun shoot(name: String, theme: String, field: String? = null, asking: Asking = Asking.NOTHING, then: (Shot.() -> Unit)? = null) {
        val agent = onUiThread { ShotAgent(SampleAgent(DemoClock()).withPostsOnDisk(), asking) }
        val scheme = tileSchemes.getValue(theme)
        val scene = onUiThread {
            ImageComposeScene(
                (1440 * SHOT_SCALE).toInt(),
                (900 * SHOT_SCALE).toInt(),
                Density(SHOT_SCALE),
                coroutineContext = Dispatchers.Main,
            ) {
                MaterialTheme(scheme, typography = fresenceTypography()) {
                    CompositionLocalProvider(
                        LocalContentColor provides scheme.onSurface,
                        LocalRunner provides rememberRunner(rememberCoroutineScope()),
                        LocalNow provides remember { mutableStateOf(DEMO_START) },
                    ) {
                        Box(Modifier.fillMaxSize().background(scheme.surface)) {
                            val state = remember {
                                EditorState(agent, platform.builtinSources, Sample.friends).also { it.select(EditorScope.Main) }
                            }
                            val ask = remember {
                                field?.let { typed ->
                                    AskState(agent, agent.customTiles, agent.customCards, DemoClock()).also { it.type("", typed) }
                                }
                            }
                            CardEditor(
                                state,
                                platform,
                                onBack = {},
                                startBrowsing = false,
                                layoutClass = LayoutClass.DESKTOP,
                                onFactory = {},
                                ask = ask,
                                sets = remember { PanelSets(SetsState(agent, state)) { _, _ -> } },
                            )
                        }
                    }
                }
            }.apply { exact() }
        }
        val shot = Shot(scene)
        shot.run(90, 1500)
        shot.run(120, 600)
        if (then != null) {
            shot.then()
            shot.run(90, 600)
        }
        val image = onUiThread { shot.frame() }
        saveMockup("editor-two-zones/portion2/$name-desktop-$theme", image)
        onUiThread { scene.close() }
    }
}

private fun Shot.place() {
    click(centreOf("Coffee") + Offset(40f, -90f) * SHOT_SCALE)
    run(90, 600)
    click(REPLACED * SHOT_SCALE)
    run(90, 600)
    if (!shows("Версии")) click(REPLACED * SHOT_SCALE)
    run(90, 600)
}

private class Shot(private val scene: ImageComposeScene) {
    private var frames = 0

    fun frame() = scene.render(frames++ * FRAME_STEP)

    fun run(count: Int, waitMs: Long) {
        repeat(count) { onUiThread { frame().close() } }
        Thread.sleep(waitMs)
        repeat(SETTLING) { onUiThread { frame().close() } }
    }

    fun shows(text: String) = onUiThread {
        scene.boundsOf { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true } != null
    }

    fun centreOf(text: String): Offset = onUiThread {
        checkNotNull(scene.boundsOf { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }) { "no $text" }.center
    }

    fun click(at: Offset) {
        onUiThread {
            scene.sendPointerEvent(PointerEventType.Move, at)
            scene.sendPointerEvent(PointerEventType.Press, at)
            frame().close()
            scene.sendPointerEvent(PointerEventType.Release, at)
            scene.sendPointerEvent(PointerEventType.Move, Offset.Zero)
        }
    }
}

private class ShotAgent(private val base: SampleAgent, asking: Asking) : Agent by base {
    private val drawings: Map<String, Map<TileSize, SceneDrawing>> = listOf("coffee", "water", "gpu").associateWith { tile ->
        val previews = runBlocking { base.customTiles.tilePreviews(flowOf(TileLook(tile, null, SMALL, null, TileSetup()))).first() }
        previews.mapValues { (size, preview) -> SceneDrawing(tile = tile, scene = preview.scene, cols = size.cols, rows = size.rows) }
    }

    override val customCards: CustomCards = ShotCards(asking, drawings, base.model.value.me?.content?.main_card?.layout?.row.orEmpty())

    override val customTiles: CustomTiles = object : CustomTiles by base.customTiles {
        override val tileAgentHost: TileAgentHost = ShotHost(asking)
    }
}

private class ShotCards(asking: Asking, private val drawn: Map<String, Map<TileSize, SceneDrawing>>, private val computer: List<Widget>) :
    CustomCards by CustomCards.None {
    private val own = listOf(
        set("evening", "Ночной Токио", "gpu" to WIDE, "coffee" to SMALL, "water" to SMALL),
        set("desk", "Мой стол", "water" to SMALL, "coffee" to SMALL),
    )

    override val cards: StateFlow<List<CustomCard>> = MutableStateFlow(
        when (asking) {
            Asking.NOTHING -> own
            Asking.IN_WORK -> listOf(
                CustomCard(ASKED, "", null, CardMakeup.MIX, null, TileWishView.Working(REQUEST), theme = REQUEST),
            ) + own
            Asking.MADE -> listOf(
                set(ASKED, "Ночной Токио", "coffee" to SMALL, "water" to SMALL, "gpu" to WIDE).copy(madeAt = DEMO_START + 1.hours),
            ) + own
        },
    )

    private fun set(id: String, name: String, vararg tiles: Pair<String, TileSize>): CustomCard {
        var col = 0
        var row = 0
        val widgets = tiles.map { (tile, size) ->
            if (col + size.cols > SMALL.cols * 2) {
                col = 0
                row += SMALL.rows
            }
            Widget(scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + tile)), place = place(col, row, size.cols, size.rows))
                .also { col += size.cols }
        }
        return CustomCard(id, name, Layout(row = computer, detail = widgets), CardMakeup.OWN, DEMO_START - 1.days, null, theme = name)
    }

    override fun cardDrawings(card: String): Flow<Map<String, SceneDrawing>> = flowOf(
        cards.value.firstOrNull { it.id == card }?.layout?.detail.orEmpty().mapNotNull { widget ->
            val tile = widget.scene?.ref?.element?.removePrefix(TILE_PREFIX) ?: return@mapNotNull null
            val at = widget.place ?: return@mapNotNull null
            drawn[tile]?.get(TileSize(at.cols, at.rows))?.let { tile to it }
        }.toMap(),
    )

    override fun cardInWork(card: String): Flow<List<WorkTile>> = flowOf(
        if (card != ASKED) {
            emptyList()
        } else {
            listOf("coffee" to SMALL, "water" to SMALL, "gpu" to WIDE).mapNotNull { (tile, size) ->
                drawn[tile]?.get(size)?.let { WorkTile(tile, size, it) }
            }
        },
    )
}

private class ShotHost(asking: Asking) : TileAgentHost {
    override val state: StateFlow<TileAgentState> = MutableStateFlow(TileAgentState.Serving("", ""))

    override val run: StateFlow<TileRun?> = MutableStateFlow(
        TileRun.Drawing(ASKED, "Codex", DEMO_START - 70.seconds, DEMO_START).takeIf { asking == Asking.IN_WORK },
    )

    override suspend fun connect() = Unit

    override suspend fun disconnect() = Unit

    override suspend fun agents() = listOf(
        TileAgentProgram("claude", "Claude Code", starts = true, picked = false),
        TileAgentProgram("codex", "Codex", starts = true, picked = true),
        TileAgentProgram("opencode", "OpenCode", starts = true, picked = false),
    )

    override suspend fun models(agent: String) = TileAgentModels(
        listOf("GPT-6.2-Sol", "GPT-6.3-Astra", "GPT-6-Luna").map { TileAgentModel(it, it, listOf("low", "medium", "high", "xhigh", "max")) } +
            TileAgentModel("old", "GPT-5", listOf("high"), more = true),
        "GPT-6.2-Sol",
        "high",
    )

    override suspend fun start(tile: String, agent: String) = false

    override suspend fun stop() = Unit

    override fun said() = ""
}

private const val FRAME_STEP = 16_000_000L
private const val SETTLING = 30
