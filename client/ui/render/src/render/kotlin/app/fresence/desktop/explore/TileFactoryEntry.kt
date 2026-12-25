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
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.span
import app.fresence.card.grid.CardGrid
import app.fresence.card.scene.rememberSceneMeasure
import app.fresence.card.tile.WidgetKind
import app.fresence.demo.DEMO_START
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.SceneClock
import app.fresence.desktop.editorState
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.WidgetView
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.ShownGallery
import app.fresence.ui.editor.gallery
import app.fresence.ui.editor.rememberGallerySamples
import app.fresence.ui.editor.widgetGallery
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.sheetSurface
import fresence.content.v1.Layout
import org.junit.Test
import java.util.Locale

private const val PHONE_W = 412
private const val PHONE_H = 892
private const val PHONE_SCALE = 2f
private const val GAP = 16
private const val ENTRY_MS = 4200
private const val OPENS_AT = 1150
private const val FADE_MS = 100
private const val COFFEE = "tiles/coffee"
private const val MOOD = "touch/mood"
private const val COMMITS = "tiles/commits"

private enum class EntryLook { GROUP, BANNER }

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3ExpressiveApi::class)
class TileFactoryEntryMockups {
    private val platform = DesktopPlatform()

    init {
        useRenderImageLoader()
        Locale.setDefault(Locale.forLanguageTag("ru"))
    }

    @Composable
    private fun Gallery(look: EntryLook, ms: Int, hero: @Composable () -> Modifier) {
        val offered = remember { gallery(platform.builtinSources, emptyList(), true, GridKind.DETAIL, null) }
        val samples = rememberGallerySamples(offered)
        val state = remember { editorState(Sample.weekend, platform.builtinSources) }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            CardEditor(state(rememberCoroutineScope()), platform, onBack = {})
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(596.dp).clip(RoundedCornerShape(28.dp, 28.dp))
                    .background(MaterialTheme.colorScheme.sheetSurface),
            ) {
                Handle()
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item("factory") {
                        Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { if (look == EntryLook.GROUP) OwnGroup(ms, hero) else Banner(ms, hero) }
                    }
                    widgetGallery(
                        desktop = false,
                        inPane = false,
                        layout = Layout(),
                        shown = ShownGallery(offered, samples),
                        onPick = { _, _, _, _, _ -> },
                        onPickPushed = { _, _ -> },
                        onCreate = { _, _, _, _, _ -> },
                        onDeleteValue = {},
                    )
                }
            }
        }
    }

    @Composable
    private fun Handle() {
        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), Alignment.Center) {
            Box(Modifier.size(32.dp, 4.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape))
        }
    }

    @Composable
    private fun OwnGroup(ms: Int, hero: @Composable () -> Modifier) {
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier.fillMaxWidth().background(
                colors.surfaceContainerHigh,
                RoundedCornerShape(24.dp),
            ).padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.padding(start = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Symbol("design_services", size = 18.dp, tint = colors.primary)
                Text("Yours", style = MaterialTheme.typography.titleSmall, color = colors.primary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(TileGap)) {
                Captioned("Make your own", Modifier.weight(1f)) {
                    Box(
                        hero().spot("factory").fillMaxWidth().aspectRatio(1f).background(colors.primaryContainer, RoundedCornerShape(22.dp)),
                        Alignment.Center,
                    ) {
                        Box(Modifier.size(96.dp).background(colors.primary, MaterialShapes.Cookie9Sided.toShape()), Alignment.Center) {
                            Symbol("add", size = 44.dp, tint = colors.onPrimary)
                        }
                    }
                }
                Captioned("Coffee", Modifier.weight(1f)) { ProgramTile(COFFEE, 2, 2, Modifier.fillMaxWidth().aspectRatio(1f), ms = ms) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(TileGap)) {
                Captioned("Mood", Modifier.weight(1f)) { ProgramTile(MOOD, 2, 1, Modifier.fillMaxWidth().aspectRatio(152f / 72), ms = ms) }
                Captioned("Commits", Modifier.weight(1f)) { ProgramTile(COMMITS, 2, 1, Modifier.fillMaxWidth().aspectRatio(152f / 72), ms = ms) }
            }
        }
    }

    @Composable
    private fun Captioned(caption: String, modifier: Modifier = Modifier, tile: @Composable () -> Unit) {
        Column(modifier) {
            tile()
            Text(
                caption,
                Modifier.padding(start = 4.dp, top = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    @Composable
    private fun Banner(ms: Int, hero: @Composable () -> Modifier) {
        val colors = MaterialTheme.colorScheme
        Row(
            Modifier.spot("factory").fillMaxWidth().background(colors.primaryContainer, RoundedCornerShape(28.dp)).padding(14.dp),
            Arrangement.spacedBy(16.dp),
            Alignment.CenterVertically,
        ) {
            ProgramTile(COFFEE, 2, 2, hero().size(124.dp), 24.dp, ms)
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                Text("Tile factory", style = MaterialTheme.typography.titleLargeEmphasized, color = colors.onPrimaryContainer)
                Text("Describe the idea, the agent draws the tile", style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer)
            }
        }
    }

    @Composable
    private fun Opened(ms: Int, hero: @Composable () -> Modifier) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 36.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {}) { Symbol("arrow_back") }
                Text("Tile factory", Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleLarge)
            }
            Column(Modifier.weight(1f), Arrangement.Center, Alignment.CenterHorizontally) {
                Row(Modifier.wrapContentSize(unbounded = true), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                    ProgramTile(MOOD, 2, 2, Modifier.size(170.dp), 28.dp, ms)
                    ProgramTile(COFFEE, 2, 2, hero().size(284.dp), 38.dp, ms)
                    ProgramTile(COMMITS, 2, 2, Modifier.size(170.dp), 28.dp, ms)
                }
                Text("Coffee: a tap adds a cup", Modifier.padding(top = 28.dp), style = MaterialTheme.typography.titleLarge)
            }
            Button(onClick = {}, Modifier.padding(horizontal = GAP.dp).fillMaxWidth().height(64.dp)) {
                Text("Connect an agent", style = MaterialTheme.typography.titleMedium)
            }
            TextButton(onClick = {}, Modifier.padding(top = 8.dp, bottom = 24.dp)) { Text("No computer, use a chat") }
        }
    }

    @Composable
    private fun Entry(look: EntryLook, opened: Boolean, ms: Int) {
        SharedTransitionLayout {
            val shared: SharedTransitionScope = this
            AnimatedContent(opened, transitionSpec = { fadeIn(tween(FADE_MS * 2, FADE_MS)) togetherWith fadeOut(tween(FADE_MS)) }) { factory ->
                val visible = this
                val hero: @Composable () -> Modifier = {
                    with(shared) {
                        Modifier.sharedBounds(
                            rememberSharedContentState("hero"),
                            visible,
                            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                        )
                    }
                }
                if (factory) Opened(ms, hero) else Gallery(look, ms, hero)
            }
        }
    }

    @Composable
    private fun Placed(ms: Int) {
        val colors = MaterialTheme.colorScheme
        val ready = FactoryState(FactoryStage.READY, 3, sole = 1.4f, ms = ms)
        Box(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.padding(start = GAP.dp, end = GAP.dp, top = 96.dp)) {
                val cell = (maxWidth - TileGap * (GRID_COLUMNS - 1)) / GRID_COLUMNS
                val step = cell + TileGap
                Around(listOf(sampleTile(WidgetKind.BATTERY, 0, 0, 1, 1), sampleTile(WidgetKind.MEDIA, 1, 0, 3, 1)))
                Box(Modifier.offset(0.dp, step).size(maxWidth, span(2, cell))) {
                    StepsTile(ready, 4, 2, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().border(3.dp, colors.onSurface, RoundedCornerShape(22.dp)))
                }
                Below(step * 3, maxWidth, cell)
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(28.dp, 28.dp)).background(colors.sheetSurface)
                    .padding(horizontal = GAP.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Handle()
                GoalSlider()
                SoleSlider(ready)
                Row(Modifier.padding(top = 8.dp, bottom = 24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    ToneDots(ready, Modifier.weight(1f))
                    FilledTonalButton(onClick = {}, Modifier.height(56.dp)) {
                        Symbol("design_services", size = 20.dp)
                        Text("Open in the factory", Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun Below(top: Dp, width: Dp, cell: Dp) {
        Box(Modifier.offset(0.dp, top).size(width, span(3, cell))) {
            Around(
                listOf(
                    sampleTile(WidgetKind.WEATHER, 0, 0, 2, 2),
                    sampleTile(WidgetKind.GAME, 2, 0, 2, 2),
                    sampleTile(WidgetKind.COMPUTER, 0, 2, 2, 1),
                    sampleTile(WidgetKind.CHESS, 2, 2, 2, 1),
                ),
            )
        }
    }

    @Composable
    private fun Around(tiles: List<WidgetView>) = CardGrid(tiles, GridKind.DETAIL, null, null, live = false, warmUp = false)

    @Composable
    private fun Phone(theme: StudioTheme, touch: String? = null, content: @Composable () -> Unit) {
        StudioSurface(theme) {
            val measure = rememberSceneMeasure()
            CompositionLocalProvider(
                LocalTileShelf provides remember { TileShelf(measure) },
                LocalTouchSpots provides remember { TouchSpots() },
                LocalNow provides remember { mutableStateOf(DEMO_START) },
                LocalRunner provides rememberRunner(rememberCoroutineScope()),
                LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            ) {
                Box(Modifier.size(PHONE_W.dp, PHONE_H.dp).background(MaterialTheme.colorScheme.surface)) {
                    content()
                    Finger(FactoryState(touch = touch))
                }
            }
        }
    }

    private fun still(name: String, content: @Composable () -> Unit) {
        ImageComposeScene((PHONE_W * PHONE_SCALE).toInt(), (PHONE_H * PHONE_SCALE).toInt(), Density(PHONE_SCALE)) {
            Phone(StudioTheme.GREEN_DARK, content = content)
        }.use { saveMockup("agent-factory/$name", it.settle(waitMs = 1500, frames = 150)) }
    }

    private fun flow(name: String, look: EntryLook) {
        val clock = SceneClock()
        var ms by mutableIntStateOf(0)
        ImageComposeScene((PHONE_W * PHONE_SCALE).toInt(), (PHONE_H * PHONE_SCALE).toInt(), Density(PHONE_SCALE), coroutineContext = clock) {
            Phone(StudioTheme.GREEN_DARK, touch = if (ms in OPENS_AT - 250..OPENS_AT) "factory" else null) { Entry(look, ms > OPENS_AT, ms) }
        }.use { scene ->
            scene.settle(waitMs = 1500).close()
            saveVideo("agent-factory/$name", scene, durationMs = ENTRY_MS, clock = clock) { ms = it }
        }
    }

    @Test
    fun groupStill() = still("entry-group") { Entry(EntryLook.GROUP, false, 0) }

    @Test
    fun bannerStill() = still("entry-banner") { Entry(EntryLook.BANNER, false, 0) }

    @Test
    fun placedStill() = still("entry-placed") { Placed(0) }

    @Test
    fun groupClip() = flow("entry-group-flow", EntryLook.GROUP)

    @Test
    fun bannerClip() = flow("entry-banner-flow", EntryLook.BANNER)
}
