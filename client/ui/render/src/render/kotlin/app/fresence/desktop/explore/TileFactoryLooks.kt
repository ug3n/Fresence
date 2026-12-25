package app.fresence.desktop.explore

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextAlign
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
import app.fresence.desktop.SceneClock
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.WidgetView
import app.fresence.uikit.Button
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.IconButton
import app.fresence.uikit.LocalNow
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.dockedSheetSurface
import kotlin.test.Test

private const val PHONE_W = 412
private const val PHONE_H = 892
private const val PHONE_SCALE = 2f
private const val GAP = 16

private typealias FactoryLook = @Composable (FactoryState) -> Unit

private val Ideas = listOf("tiles/coffee", "touch/mood", "tiles/commits", "tiles/gpu")

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class TileFactoryLooks {
    init {
        useRenderImageLoader()
    }

    @Composable
    private fun TopBar(title: String, trailing: @Composable () -> Unit = {}) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 36.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {}) { Symbol("arrow_back") }
            Text(title, Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleLarge)
            trailing()
        }
    }

    @Composable
    private fun WayRow(icon: String, title: String, note: String, first: Boolean, modifier: Modifier = Modifier) {
        val colors = MaterialTheme.colorScheme
        val ink = if (first) colors.onPrimaryContainer else colors.onSurface
        Row(
            modifier.fillMaxWidth()
                .background(
                    if (first) colors.primaryContainer else colors.surfaceContainerHighest,
                    if (first) RoundedCornerShape(24.dp, 24.dp, 6.dp, 6.dp) else RoundedCornerShape(6.dp, 6.dp, 24.dp, 24.dp),
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(icon, size = 28.dp, tint = ink)
            Words(title, note, ink)
            Symbol("chevron_right", tint = ink)
        }
    }

    @Composable
    private fun OnCard(state: FactoryState) {
        val colors = MaterialTheme.colorScheme
        val sheet by animateDpAsState(
            when (state.stage) {
                FactoryStage.CONNECT -> 356.dp
                FactoryStage.WAIT -> 330.dp
                FactoryStage.WORK -> 212.dp
                FactoryStage.READY -> 404.dp
                FactoryStage.PLACED -> 0.dp
            },
            Motion.panel(),
        )
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                TopBar("Tile factory")
                BoxWithConstraints(Modifier.padding(start = GAP.dp, end = GAP.dp, top = 8.dp)) {
                    val cell = (maxWidth - TileGap * (GRID_COLUMNS - 1)) / GRID_COLUMNS
                    val step = cell + TileGap
                    Neighbours(listOf(sampleTile(WidgetKind.BATTERY, 0, 0, 1, 1), sampleTile(WidgetKind.MEDIA, 1, 0, 3, 1)))
                    Box(Modifier.offset(0.dp, step * 3).size(maxWidth, span(3, cell))) {
                        Neighbours(
                            listOf(
                                sampleTile(WidgetKind.WEATHER, 0, 0, 2, 2),
                                sampleTile(WidgetKind.GAME, 2, 0, 2, 2),
                                sampleTile(WidgetKind.COMPUTER, 0, 2, 2, 1),
                                sampleTile(WidgetKind.CHESS, 2, 2, 2, 1),
                            ),
                        )
                    }
                    Growing(state, Modifier.offset(0.dp, step).size(maxWidth, span(2, cell)))
                }
            }
            Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
                Column(
                    Modifier.fillMaxWidth().height(sheet).clip(RoundedCornerShape(28.dp, 28.dp)).background(colors.dockedSheetSurface).clipToBounds()
                        .padding(horizontal = GAP.dp),
                ) {
                    Box(
                        Modifier.align(
                            Alignment.CenterHorizontally,
                        ).padding(vertical = 12.dp).size(32.dp, 4.dp).background(colors.onSurfaceVariant.copy(alpha = 0.4f), CircleShape),
                    )
                    AnimatedContent(state.stage, transitionSpec = { fadeIn() togetherWith fadeOut() using null }) { stage ->
                        Column(verticalArrangement = Arrangement.spacedBy(GAP.dp)) {
                            when (stage) {
                                FactoryStage.CONNECT -> ConnectOnCard(state)

                                FactoryStage.WAIT -> {
                                    IdeaStrip(state)
                                    PasteToAgent(Modifier.background(colors.primaryContainer, RoundedCornerShape(24.dp)).padding(GAP.dp))
                                }

                                FactoryStage.WORK -> {
                                    VersionStrip(state)
                                    Column {
                                        Changing(state.status) { Text(it, style = MaterialTheme.typography.titleLarge) }
                                        Text(FACTORY_ASK, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                                    }
                                }

                                else -> {
                                    VersionStrip(state)
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        GoalSlider()
                                        SoleSlider(state)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(GAP.dp), verticalAlignment = Alignment.CenterVertically) {
                                        ToneDots(state)
                                        Moments(state, Modifier.weight(1f))
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        AskField(Modifier.weight(1f))
                                        Button(onClick = {}, Modifier.height(56.dp).spot("done")) { Text("Done") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Neighbours(tiles: List<WidgetView>) = CardGrid(tiles, GridKind.DETAIL, null, null, live = false, warmUp = false)

    @Composable
    private fun Growing(state: FactoryState, modifier: Modifier = Modifier) {
        val colors = MaterialTheme.colorScheme
        Box(modifier) {
            AnimatedContent(state.version > 0, transitionSpec = { fadeIn() togetherWith fadeOut() }) { own ->
                if (own) StepsTile(state, 4, 2, Modifier.fillMaxSize()) else ProgramTile(Ideas[0], 4, 2, Modifier.fillMaxSize(), ms = state.ms)
            }
            val framed by animateFloatAsState(if (state.stage == FactoryStage.PLACED) 0f else 1f)
            Box(Modifier.fillMaxSize().alpha(framed).border(3.dp, colors.onSurface, RoundedCornerShape(22.dp)))
            AnimatedVisibility(state.working, Modifier.align(Alignment.TopEnd).offset(10.dp, (-14).dp), enter = scaleIn(), exit = fadeOut()) {
                Box(Modifier.size(44.dp).background(colors.primary, CircleShape), Alignment.Center) {
                    LoadingIndicator(Modifier.size(36.dp), color = colors.onPrimary)
                }
            }
        }
    }

    @Composable
    private fun ColumnScope.ConnectOnCard(state: FactoryState) {
        IdeaStrip(state)
        Text("Describe a tile, the agent draws it", style = MaterialTheme.typography.titleLarge)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            WayRow("computer", "Agent on a computer", "Laptop online", true, Modifier.spot("connect"))
            WayRow("forum", "Any AI chat", "Hand over the task, bring back the reply", false)
        }
    }

    @Composable
    private fun IdeaStrip(state: FactoryState) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Ideas.take(3).forEachIndexed { i, file -> Thumb(i == 0) { ProgramTile(file, 4, 2, it, 14.dp, state.ms) } }
        }
    }

    @Composable
    private fun VersionStrip(state: FactoryState) {
        Row(Modifier.height(60.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (version in 1..3) {
                AnimatedVisibility(version <= state.version, enter = scaleIn() + fadeIn()) {
                    Thumb(version == state.version) { StepsTile(state.copy(moment = FactoryMoment.NOW), 4, 2, it, version, 14.dp) }
                }
            }
            if (state.working && state.version < 3) {
                Box(Modifier.size(120.dp, 60.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(16.dp)), Alignment.Center) {
                    LoadingIndicator(Modifier.size(32.dp))
                }
            }
        }
    }

    @Composable
    private fun Thumb(on: Boolean, tile: @Composable (Modifier) -> Unit) {
        val colors = MaterialTheme.colorScheme
        Box(
            Modifier.size(121.dp, 60.dp).then(if (on) Modifier.border(2.dp, colors.onSurface, RoundedCornerShape(16.dp)) else Modifier)
                .padding(if (on) 4.dp else 0.dp),
        ) { tile(Modifier.fillMaxSize()) }
    }

    @Composable
    private fun OnStage(state: FactoryState) {
        val colors = MaterialTheme.colorScheme
        Column(Modifier.fillMaxSize()) {
            TopBar("Tile factory")
            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds(), Alignment.Center) {
                val turn by animateFloatAsState(state.version * 40f, Motion.settle)
                AnimatedContent(state.working, transitionSpec = { fadeIn() togetherWith fadeOut() }) { working ->
                    Box(Modifier.requiredSize(470.dp), Alignment.Center) {
                        if (working) {
                            LoadingIndicator(Modifier.requiredSize(590.dp), color = colors.surfaceContainerHigh)
                        } else {
                            Box(Modifier.requiredSize(470.dp).rotate(turn).background(colors.surfaceContainerHigh, MaterialShapes.Cookie12Sided.toShape()))
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        Modifier.wrapContentSize(unbounded = true),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val side = 170.dp
                        if (state.version == 0) {
                            ProgramTile(Ideas[1], 2, 2, Modifier.size(side), 28.dp, state.ms)
                            ProgramTile(Ideas[0], 2, 2, Modifier.size(284.dp), 38.dp, state.ms)
                            ProgramTile(Ideas[2], 2, 2, Modifier.size(side), 28.dp, state.ms)
                        } else {
                            Peek(state, state.version - 1, side)
                            StepsTile(state, 2, 2, Modifier.size(284.dp), radius = 38.dp)
                            Spacer(Modifier.size(side))
                        }
                    }
                    Changing(
                        if (state.version ==
                            0
                        ) {
                            "Coffee: a tap adds a cup"
                        } else if (state.working) {
                            state.status
                        } else {
                            FactoryNotes[state.version]
                        },
                        Modifier.padding(top = 24.dp),
                    ) {
                        Text(it, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    }
                    if (state.version > 0) {
                        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (version in 1..state.version) {
                                val on = version == state.version
                                Box(Modifier.size(if (on) 24.dp else 8.dp, 8.dp).background(if (on) colors.primary else colors.outlineVariant, CircleShape))
                            }
                        }
                    }
                }
            }
            AnimatedContent(state.stage, transitionSpec = { fadeIn() togetherWith fadeOut() using null }) { stage ->
                Column(
                    Modifier.fillMaxWidth().height(236.dp).padding(horizontal = GAP.dp).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    when (stage) {
                        FactoryStage.CONNECT -> {
                            Button(onClick = {}, Modifier.fillMaxWidth().height(64.dp).spot("connect")) {
                                Text("Connect an agent", style = MaterialTheme.typography.titleMedium)
                            }
                            TextButton(onClick = {}) { Text("No computer, use a chat") }
                        }

                        FactoryStage.WAIT -> PasteToAgent(Modifier.background(colors.primaryContainer, RoundedCornerShape(28.dp)).padding(20.dp))

                        FactoryStage.WORK -> Text(
                            FACTORY_ASK,
                            Modifier.padding(bottom = 40.dp),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )

                        else -> StageTools(state)
                    }
                }
            }
        }
    }

    @Composable
    private fun Peek(state: FactoryState, version: Int, side: Dp) {
        if (version > 0) StepsTile(state.copy(moment = FactoryMoment.NOW), 2, 2, Modifier.size(side), version, 28.dp) else Spacer(Modifier.size(side))
    }

    @Composable
    private fun StageTools(state: FactoryState) {
        val colors = MaterialTheme.colorScheme
        val tool = when {
            state.ms > 12_600 -> "visibility"
            state.ms > 11_500 -> "palette"
            else -> "tune"
        }
        AnimatedContent(tool, transitionSpec = { fadeIn() togetherWith fadeOut() }) {
            Box(Modifier.fillMaxWidth().height(120.dp), Alignment.BottomCenter) {
                when (it) {
                    "tune" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        GoalSlider()
                        SoleSlider(state)
                    }

                    "palette" -> ToneDots(state)

                    else -> Moments(state)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).height(64.dp).background(colors.surfaceContainerHigh, CircleShape).padding(8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                for (icon in listOf("edit", "tune", "palette", "aspect_ratio", "visibility")) {
                    val on = icon == tool
                    Box(
                        Modifier.size(
                            if (on) 60.dp else 48.dp,
                            48.dp,
                        ).background(if (on) colors.secondaryContainer else colors.surfaceContainerHigh, CircleShape),
                        Alignment.Center,
                    ) { Symbol(icon, tint = if (on) colors.onSecondaryContainer else colors.onSurfaceVariant) }
                }
            }
            Box(Modifier.size(64.dp).background(colors.primary, RoundedCornerShape(20.dp)).spot("done"), Alignment.Center) {
                Symbol("check", size = 28.dp, tint = colors.onPrimary)
            }
        }
    }

    @Composable
    private fun InTalk(state: FactoryState) {
        val colors = MaterialTheme.colorScheme
        Column(Modifier.fillMaxSize()) {
            TopBar("Tile factory")
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = GAP.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
            ) {
                if (!state.linked) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TalkIdea(Ideas[0], "Coffee that shakes after the third cup", state, Modifier.weight(1f))
                        TalkIdea(Ideas[1], "Mood, changed with a tap", state, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TalkIdea(Ideas[2], "Commits this week", state, Modifier.weight(1f))
                        TalkIdea(Ideas[3], "GPU as a lava lamp", state, Modifier.weight(1f))
                    }
                } else {
                    Said(FACTORY_ASK)
                    AnimatedVisibility(state.version > 0, enter = expandVertically() + fadeIn()) {
                        StepsTile(
                            if (state.version >
                                2
                            ) {
                                state.copy(moment = FactoryMoment.NOW, tone = "primary", sole = 1f)
                            } else {
                                state
                            },
                            4,
                            2,
                            Modifier.fillMaxWidth().height(184.dp),
                            state.version.coerceAtMost(2),
                        )
                    }
                    AnimatedVisibility(state.ms > 5900, enter = expandVertically() + fadeIn()) { Said(FACTORY_MORE) }
                    AnimatedVisibility(state.version > 2, enter = expandVertically() + fadeIn()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            StepsTile(state, 4, 2, Modifier.fillMaxWidth().height(184.dp))
                            SoleSlider(state)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ToneDots(state, Modifier.weight(1f))
                                FilledTonalButton(onClick = {}, Modifier.height(48.dp)) { Text("4×2") }
                            }
                        }
                    }
                    AnimatedVisibility(state.working, enter = expandVertically() + fadeIn()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            LoadingIndicator(Modifier.size(36.dp))
                            Changing(state.status) { Text(it, style = MaterialTheme.typography.titleMedium) }
                        }
                    }
                }
            }
            Column(Modifier.padding(GAP.dp).padding(bottom = 8.dp)) {
                when (state.stage) {
                    FactoryStage.CONNECT -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        WayRow("computer", "Agent on a computer", "Laptop online", true, Modifier.spot("connect"))
                        WayRow("forum", "Any AI chat", "Hand over the task, bring back the reply", false)
                    }

                    FactoryStage.WAIT -> PasteToAgent(Modifier.background(colors.primaryContainer, RoundedCornerShape(28.dp)).padding(20.dp))

                    else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AskField(Modifier.weight(1f), colors.surfaceContainerHigh)
                        AnimatedVisibility(state.stage >= FactoryStage.READY, enter = expandHorizontally() + fadeIn()) {
                            Button(onClick = {}, Modifier.height(56.dp).spot("done")) { Text("Done") }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Said(text: String) {
        val colors = MaterialTheme.colorScheme
        Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) {
            Text(
                text,
                Modifier.widthIn(
                    max = 300.dp,
                ).background(colors.surfaceContainerHighest, RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp)).padding(horizontal = 18.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }

    @Composable
    private fun TalkIdea(file: String, words: String, state: FactoryState, modifier: Modifier = Modifier) {
        Column(modifier) {
            ProgramTile(file, 2, 2, Modifier.fillMaxWidth().height(186.dp), 28.dp, state.ms)
            Text(words, Modifier.padding(horizontal = 4.dp, vertical = 8.dp).height(40.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }

    @Composable
    private fun Phone(theme: StudioTheme, look: FactoryLook, state: FactoryState) {
        StudioSurface(theme) {
            val measure = rememberSceneMeasure()
            CompositionLocalProvider(
                LocalTileShelf provides remember { TileShelf(measure) },
                LocalTouchSpots provides remember { TouchSpots() },
                LocalNow provides remember { mutableStateOf(DEMO_START) },
                LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            ) {
                Box(Modifier.size(PHONE_W.dp, PHONE_H.dp).background(MaterialTheme.colorScheme.surface)) {
                    look(state)
                    Finger(state)
                }
            }
        }
    }

    @Composable
    private fun EndsOnCard(state: FactoryState, look: FactoryLook) {
        AnimatedContent(state.stage == FactoryStage.PLACED, transitionSpec = { fadeIn() togetherWith fadeOut() }) { placed ->
            if (placed) OnCard(state) else look(state)
        }
    }

    private fun sheet(name: String, look: FactoryLook) {
        val shots = listOf(
            StudioTheme.GREEN_DARK to 500,
            StudioTheme.GREEN_DARK to 2500,
            StudioTheme.GREEN_DARK to 5000,
            StudioTheme.GREEN_DARK to 8500,
            StudioTheme.VIOLET_LIGHT to 8500,
        )
        val width = shots.size * PHONE_W + (shots.size - 1) * GAP
        ImageComposeScene((width * PHONE_SCALE).toInt(), (PHONE_H * PHONE_SCALE).toInt(), Density(PHONE_SCALE)) {
            Row(horizontalArrangement = Arrangement.spacedBy(GAP.dp)) { for ((theme, at) in shots) Phone(theme, look, factoryFlow(at)) }
        }.use { saveMockup("agent-factory/$name", it.settle(waitMs = 1000, frames = 150)) }
    }

    private fun flow(name: String, look: FactoryLook) {
        val clock = SceneClock()
        var ms by mutableIntStateOf(0)
        ImageComposeScene((PHONE_W * PHONE_SCALE).toInt(), (PHONE_H * PHONE_SCALE).toInt(), Density(PHONE_SCALE), coroutineContext = clock) {
            Phone(StudioTheme.GREEN_DARK, look, factoryFlow(ms))
        }.use { scene ->
            scene.settle(waitMs = 1000).close()
            saveVideo("agent-factory/$name", scene, durationMs = FACTORY_FLOW_MS, clock = clock) { ms = it }
        }
    }

    @Test
    fun sheetCard() = sheet("card") { OnCard(it) }

    @Test
    fun sheetStage() = sheet("stage") { OnStage(it) }

    @Test
    fun sheetTalk() = sheet("talk") { InTalk(it) }

    @Test
    fun flowCard() = flow("card-flow") { OnCard(it) }

    @Test
    fun flowStage() = flow("stage-flow") { state -> EndsOnCard(state) { OnStage(it) } }

    @Test
    fun flowTalk() = flow("talk-flow") { state -> EndsOnCard(state) { InTalk(it) } }
}
