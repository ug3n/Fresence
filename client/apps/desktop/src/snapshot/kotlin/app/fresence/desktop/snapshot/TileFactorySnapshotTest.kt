package app.fresence.desktop.snapshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.withKeyDown
import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import app.fresence.client.tiles.localTiles
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileKnob
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTone
import app.fresence.model.scene.TileTour
import app.fresence.model.scene.TileTrouble
import app.fresence.model.scene.TileVersion
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.TourTile
import app.fresence.model.scene.WorkTile
import app.fresence.ui.Packs
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.EditorCardPictures
import app.fresence.ui.editor.EditorEdit
import app.fresence.ui.editor.EditorScope
import app.fresence.ui.editor.EditorState
import app.fresence.ui.editor.GRID_TILE_TAG
import app.fresence.ui.editor.fittedInto
import app.fresence.ui.editor.sets.SetsPage
import app.fresence.ui.factory.CardStage
import app.fresence.ui.factory.CardWork
import app.fresence.ui.factory.Drawers
import app.fresence.ui.factory.FactoryButton
import app.fresence.ui.factory.FactoryEvents
import app.fresence.ui.factory.FactoryLine
import app.fresence.ui.factory.FactoryPage
import app.fresence.ui.factory.FactoryPages
import app.fresence.ui.factory.FactoryTool
import app.fresence.ui.factory.FirstWish
import app.fresence.ui.factory.Refusal
import app.fresence.ui.factory.TourPage
import app.fresence.ui.factory.programOf
import app.fresence.ui.layout
import app.fresence.ui.layoutFor
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_more
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.ElementRef
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneGroup
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import okio.ByteString
import org.jetbrains.compose.resources.getString
import org.junit.Rule
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

private val DynamicSeed = Color(0xFF2E7D32)

private const val FIX = "No clock, and the colours warmer"
private const val LONG = "A thicker sole, longer laces and a much calmer green that does not fight with the rest of the card at all"

private val hues = Regex(TileTone.Named.entries.joinToString("|"), RegexOption.IGNORE_CASE)

private fun Scene.inTone(tone: TileTone.Named): Scene {
    val name = tone.name.lowercase()
    fun String.toned() = hues.replace(this) { if (it.value[0].isUpperCase()) name.replaceFirstChar(Char::uppercase) else name }
    fun SceneNode.toned(): SceneNode = copy(fill = fill.toned(), fill2 = fill2.toned(), group = group?.let { SceneGroup(it.children.map { it.toned() }) })
    return copy(plate = plate.toned(), nodes = nodes.map { it.toned() })
}

@OptIn(ExperimentalTestApi::class)
class TileFactorySnapshotTest {
    @get:Rule
    val rule = SnapshotRule().still()

    private val scenes: List<Scene> by lazy { runBlocking { SampleAgent(DemoClock()).customTiles.exampleTiles() } }

    private val tones: Map<TileTone, Scene> by lazy { buildMap { TileTone.Named.entries.forEach { put(it, scenes[0].inTone(it)) } } }

    private val serving = TileAgentState.Serving("http://127.0.0.1:3845/mcp", "s3cret-token")

    private val knobs = listOf(
        TileKnob.Slider("goal", "Goal", 10_000.0, 1000.0, 20_000.0, 500.0, ""),
        TileKnob.Slider("sole", "Sole", 100.0, 50.0, 200.0, 10.0, "%"),
    )

    private fun page(
        tool: FactoryTool? = null,
        line: FactoryLine = FactoryLine.Note("Sole and laces"),
        size: TileSize = TileSize(2, 2),
        knobs: List<TileKnob> = this.knobs,
        versions: Int = 3,
    ): FactoryPage.Stage = FactoryPage.Stage(
        versions = (1..versions).map { TileVersion(it, "Sole and laces", rule.now) },
        shown = versions,
        line = line,
        preview = TilePreview(scene = scenes[0], knobs = knobs, states = listOf("Morning", "Goal"), toned = true, moves = true),
        scenes = mapOf(versions to scenes[0], versions - 1 to scenes[1]),
        size = size,
        state = null,
        tone = TileTone.Named.PRIMARY,
        tones = tones,
        living = null,
        knobs = knobs,
        tools = FactoryTool.entries,
        tool = tool,
        working = line == FactoryLine.Working,
        button = if (line == FactoryLine.Working) FactoryButton.STOP else FactoryButton.PLACE,
        linked = true,
        approving = null,
    )

    private fun shoot(page: () -> FactoryPage.Stage, dark: Boolean = true, width: Int = 412, height: Int = 892, fontScale: Float = 1f) =
        rule.screen(width, height, dark, make = { page() }, fontScale = fontScale) {
            FactoryPages(it, "", FactoryEvents(onConnection = {}), Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
        }

    @Test
    fun atRest() = shoot({ page() })

    @Test
    fun atRestLight() = shoot({ page() }, dark = false)

    @Test
    fun atRestDynamic() = dynamic { page() }

    @Test
    fun tour() = rule.screen(412, 892, true, make = { drawnAtOnce(checkNotNull(localTiles(it, ByteString.EMPTY).tour)) }) {
        TourPage(it, onBack = {}, hover = false, Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
    }

    private fun drawnAtOnce(tour: TileTour) = object : TileTour by tour {
        override fun draw(tile: TourTile, size: TileSize, words: Map<String, String>, knobs: Map<String, KnobValue>) =
            flowOf(runBlocking { tour.draw(tile, size, words, knobs).first() })
    }

    @Test
    fun pastedWithFindings() = shoot({ page().copy(problem = "a text is cut off by the edge of the tile") })

    private fun dynamic(page: () -> FactoryPage.Stage) =
        rule.screen(412, 892, true, make = { page() }, scheme = dynamicColorScheme(seedColor = DynamicSeed, isDark = true)) {
            FactoryPages(it, "", FactoryEvents(), Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
        }

    @Test
    fun aSwipeTurnsTheVersionAndANewVersionDoesNot() {
        val turns = mutableListOf<Int>()
        rule.screen(
            412,
            892,
            true,
            make = { mutableStateOf(page()) },
            act = { held ->
                onRoot().performTouchInput { swipe(Offset(width * 0.3f, height * 0.3f), Offset(width * 0.9f, height * 0.3f), durationMillis = 200) }
                waitForIdle()
                assertEquals(listOf(2), turns)

                held.value = page(versions = 2)
                waitForIdle()
                held.value = page(versions = 4)
                waitForIdle()
                assertEquals(listOf(2), turns)
            },
            capture = false,
        ) {
            FactoryPages(it.value, "", FactoryEvents(onTurn = turns::add), Modifier.fillMaxSize())
        }
    }

    @Test
    fun working() = shoot({ page(line = FactoryLine.Working) })

    @Test
    fun workingLight() = shoot({ page(line = FactoryLine.Working) }, dark = false)

    @Test
    fun detailsTool() = shoot({ page(FactoryTool.DETAILS) })

    @Test
    fun toneTool() = shoot({ page(FactoryTool.TONE) })

    @Test
    fun toneToolOwnHue() = shoot({ page(FactoryTool.TONE).copy(tone = TileTone.Hue(285)) })

    @Test
    fun toneToolDynamic() = dynamic { page(FactoryTool.TONE) }

    @Test
    fun sizeToolWide() = shoot({ page(FactoryTool.SIZE, size = TileSize(4, 2)) }, dark = false)

    @Test
    fun statesToolStrip() = shoot({ page(FactoryTool.STATES, size = TileSize(4, 1)) })

    @Test
    fun away() = shoot({ page(line = FactoryLine.Away) }, width = 360)

    private fun start(page: FactoryPage, text: String = "", dark: Boolean = true, width: Int = 412, height: Int = 892, fontScale: Float = 1f) =
        rule.screen(width, height, dark, make = { page }, fontScale = fontScale) {
            FactoryPages(it, text, FactoryEvents(onConnection = {}), Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
        }

    @Test
    fun connectingOnAPhone() = start(FactoryPage.Connecting(null))

    @Test
    fun connectingOnAPhoneLight() = start(FactoryPage.Connecting(null), dark = false)

    @Test
    fun connectingOnAComputer() = start(FactoryPage.Connecting(serving))

    @Test
    fun connectingOnAComputerLight() = start(FactoryPage.Connecting(serving), dark = false)

    @Test
    fun connectingNarrow() = start(FactoryPage.Connecting(serving), width = 320, height = 640, fontScale = 1.3f)

    @Test
    fun portTaken() = start(FactoryPage.Connecting(TileAgentState.PortTaken(3845)))

    @Test
    fun theAgentTokenReachesNoSemanticsNode() = rule.screen(
        412,
        892,
        true,
        make = { FactoryPage.Connecting(serving) },
        act = {
            onAllNodes(hasText("127.0.0.1", substring = true), useUnmergedTree = true).onFirst().assertExists()
            onAllNodes(hasText(serving.token, substring = true), useUnmergedTree = true).assertCountEquals(0)
            onAllNodes(hasContentDescription(serving.token, substring = true), useUnmergedTree = true).assertCountEquals(0)
        },
        capture = false,
    ) {
        FactoryPages(it, "", FactoryEvents(), Modifier.fillMaxSize())
    }

    @Test
    fun firstRequest() = start(FactoryPage.FirstRequest(away = false))

    @Test
    fun firstRequestLight() = start(FactoryPage.FirstRequest(away = false), dark = false)

    @Test
    fun firstRequestUnderTheKeyboard() = start(FactoryPage.FirstRequest(away = false), LONG, width = 320, height = 420, fontScale = 1.3f)

    @Test
    fun chat() = start(FactoryPage.Chat(null), "Coffee: cups a day")

    @Test
    fun chatLight() = start(FactoryPage.Chat(null), dark = false)

    @Test
    fun chatProblem() = start(FactoryPage.Chat("No render function: the program must export render(state, size)"))

    @Test
    fun chatProblemLight() = start(FactoryPage.Chat("No render function in the answer"), dark = false)

    @Test
    fun refused() = shoot({ page(line = FactoryLine.Failed) }, dark = false)

    @Test
    fun improving() = shoot({ page(line = FactoryLine.Improving("Steam bends with the wind, the cup is calmer")) })

    @Test
    fun approval() = shoot({ page().copy(approving = "curl -s https://example.com/steps.json | jq .today") })

    @Test
    fun narrowWithBigFontAndManyKnobs() = shoot(
        {
            val many = List(12) { TileKnob.Slider("k$it", "A knob with a rather long label number $it", 4.0, 0.0, 10.0, 1.0, " km") }
            page(FactoryTool.DETAILS, FactoryLine.Note(LONG), knobs = many, versions = 30)
        },
        width = 320,
        height = 640,
        fontScale = 1.3f,
    )

    @Test
    fun keyboardOverAsk() = shoot({ page() }, height = 520)

    @Test
    fun keyboardOverAskWithAToolOpen() = shoot({ page(FactoryTool.SIZE) }, height = 520)

    @Test
    fun wideWindow() = wide(page())

    @Test
    fun wideWindowLight() = wide(page(), dark = false)

    @Test
    fun wideWindowWorking() = wide(page(line = FactoryLine.Working))

    @Test
    fun largeWindow() = start(page(), width = 2550, height = 1394)

    @Test
    fun largeWindowWithoutKnobs() = start(page(knobs = emptyList()).copy(tools = listOf(FactoryTool.SIZE)), width = 2550, height = 1394)

    @Test
    fun wideConnecting() = wide(FactoryPage.Connecting(serving, scenes))

    @Test
    fun wideConnectionOfAnAgentThatIsHere() = wide(FactoryPage.Connecting(serving, scenes, connected = true))

    @Test
    fun connectionOfAnAgentThatIsHere() = start(FactoryPage.Connecting(serving, connected = true))

    @Test
    fun wideConnectingAnUnknownAgent() = wide(FactoryPage.Connecting(serving, scenes, program = programOf("my-agent")))

    @Test
    fun wideConnectingCodex() = wide(FactoryPage.Connecting(serving, scenes, program = programOf("codex")))

    @Test
    fun wideConnectingLight() = wide(FactoryPage.Connecting(serving, scenes), dark = false)

    @Test
    fun wideFirstRequest() = wide(FactoryPage.FirstRequest(away = false))

    private fun wished(line: FactoryLine, text: String = "How much coffee I had today", drawers: Drawers? = null) =
        FactoryPage.FirstRequest(line == FactoryLine.Away, wish = FirstWish(text, line), drawers = drawers)

    private val unpicked = Drawers(
        listOf(
            TileAgentProgram("opencode", "OpenCode", starts = true, picked = false),
            TileAgentProgram("codex", "Codex", starts = true, picked = false),
            TileAgentProgram("claude", "Claude Code", starts = false, picked = false),
        ),
    )
    private val picked = unpicked.copy(found = unpicked.found.map { it.copy(picked = it.id == "opencode") })

    private fun typing(drawers: Drawers) = FactoryPage.FirstRequest(away = false, drawers = drawers)

    @Test
    fun drawWithNobodyPicked() = start(typing(unpicked), "Coffee: cups a day")

    @Test
    fun drawWithThePickedAgent() = start(typing(picked), "Coffee: cups a day")

    @Test
    fun drawWithThePickedAgentSmall() = start(typing(picked), LONG, dark = false, width = 320, height = 640, fontScale = 1.3f)

    @Test
    fun wideDrawWithThePickedAgent() = wide(typing(picked))

    @Test
    fun whoDraws() = start(typing(unpicked.copy(choosing = true)), "Coffee: cups a day")

    @Test
    fun whoDrawsWithNothingFound() = start(typing(Drawers(choosing = true)), dark = false, width = 320, height = 640, fontScale = 1.3f)

    @Test
    fun whatTheAgentSaid() = start(typing(picked.copy(said = "Not logged in. Run: opencode auth login")))

    @Test
    fun firstWishUnclaimed() = start(wished(FactoryLine.Unclaimed, drawers = picked))

    @Test
    fun firstWishUnclaimedSmall() = start(wished(FactoryLine.Unclaimed, LONG, picked), width = 320, height = 640, fontScale = 1.3f)

    @Test
    fun firstWishDrawnBySilentAgent() = start(wished(FactoryLine.Drawing("OpenCode", silent = true), drawers = picked), dark = false)

    @Test
    fun firstWishGivenUp() = start(wished(FactoryLine.GaveUp("OpenCode", outOfTime = false), drawers = picked))

    @Test
    fun firstWishGivenUpSmall() = start(wished(FactoryLine.GaveUp("OpenCode", outOfTime = true), LONG, picked), width = 320, height = 640, fontScale = 1.3f)

    @Test
    fun wideFirstWishWhileTheAgentIsBusy() = wide(wished(FactoryLine.Busy("OpenCode", "Coffee"), drawers = picked))

    @Test
    fun givenUpOnTheStage() = shoot(
        { page(line = FactoryLine.GaveUp("OpenCode", outOfTime = false)).copy(drawers = picked, button = FactoryButton.TAKE_BACK) },
    )

    @Test
    fun wideUnclaimedOnTheStage() = wide(page(line = FactoryLine.Unclaimed).copy(drawers = picked, button = FactoryButton.TAKE_BACK))

    @Test
    fun firstWishSent() = start(wished(FactoryLine.Waiting))

    @Test
    fun firstWishSentLight() = start(wished(FactoryLine.Waiting), dark = false)

    @Test
    fun firstWishTaken() = start(wished(FactoryLine.Working))

    @Test
    fun firstWishTakenLight() = start(wished(FactoryLine.Working), dark = false)

    @Test
    fun firstWishAway() = start(wished(FactoryLine.Away))

    @Test
    fun firstWishAwayOnASmallPhone() = start(wished(FactoryLine.Away, LONG), width = 320, height = 640, fontScale = 1.3f)

    @Test
    fun firstWishRefused() = start(wished(FactoryLine.Failed))

    @Test
    fun wideFirstWishSent() = wide(wished(FactoryLine.Waiting))

    @Test
    fun largeFirstWishTaken() = start(wished(FactoryLine.Working), width = 2550, height = 1394)

    @Test
    fun largeFirstRequest() = start(FactoryPage.FirstRequest(away = false), width = 2550, height = 1394)

    @Test
    fun largeConnecting() = start(FactoryPage.Connecting(serving, scenes), width = 2550, height = 1394)

    @Test
    fun chatWithExamples() = start(FactoryPage.Chat(null, scenes))

    private val idea get() = FactoryPage.Handoff(scenes)

    private val answer get() = FactoryPage.Handoff(scenes, handed = true)

    private val refusedAnswer get() = answer.copy(refusal = Refusal.Answer.of("No render function: the program must export render(state, size)", ""))

    private fun russian() = Locale.setDefault(Locale.forLanguageTag("ru-RU"))

    private fun narrow(page: FactoryPage, text: String = "") = start(page, text, width = 320, height = 640, fontScale = 1.3f)

    private fun largeFont(page: FactoryPage, text: String = "") = start(page, text, fontScale = 2f)

    @Test
    fun handoffIdea() = start(idea)

    @Test
    fun handoffIdeaTypedLight() = start(idea, LONG, dark = false)

    @Test
    fun handoffIdeaNarrow() = narrow(idea, LONG)

    @Test
    fun handoffIdeaWithALargeFont() = largeFont(idea)

    @Test
    fun handoffIdeaInRussian() {
        russian()
        start(idea)
    }

    @Test
    fun handoffAnswer() = start(answer)

    @Test
    fun handoffAnswerLight() = start(answer, dark = false)

    @Test
    fun handoffAnswerNarrow() = narrow(answer)

    @Test
    fun handoffAnswerWithALargeFont() = largeFont(answer)

    @Test
    fun handoffAnswerInRussian() {
        russian()
        start(answer)
    }

    @Test
    fun handoffProblem() = start(refusedAnswer)

    @Test
    fun handoffProblemLight() = start(refusedAnswer, dark = false)

    @Test
    fun handoffProblemNarrow() = narrow(refusedAnswer)

    @Test
    fun handoffProblemWithALargeFont() = largeFont(refusedAnswer)

    @Test
    fun handoffProblemInRussian() {
        russian()
        start(refusedAnswer)
    }

    @Test
    fun firstRequestAwayInRussian() {
        Locale.setDefault(Locale.forLanguageTag("ru-RU"))
        start(FactoryPage.FirstRequest(away = true), width = 360, height = 780)
    }

    private fun wide(page: FactoryPage, dark: Boolean = true) = start(page, dark = dark, width = 1280, height = 824)

    @Test
    fun galleryWithNoOwnTiles() = gallery(0)

    @Test
    fun galleryWithTwoOwnTiles() = gallery(2)

    @Test
    fun galleryWithTwentyOwnTiles() = gallery(20)

    @Test
    fun galleryWithRequestsUnderWay() = gallery(
        2,
        listOf(TileWishView.Working(LONG), TileWishView.Waiting("A cactus", rule.now), TileWishView.Failed("Lava")),
    )

    @Test
    fun enterSendsTheRequestAndShiftEnterBreaksTheLine() {
        val text = mutableStateOf("a galaxy")
        var sent = 0
        rule.screen(
            412,
            892,
            true,
            make = { },
            act = {
                val field = onNode(hasSetTextAction())
                field.requestFocus()
                field.performKeyInput { pressKey(Key.Enter) }
                waitForIdle()
                assertEquals(1 to "a galaxy", sent to text.value)

                field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
                waitForIdle()
                assertEquals(1 to 9, sent to text.value.length)
            },
            capture = false,
        ) {
            val events = FactoryEvents(onText = { text.value = it }, onAsk = { sent++ })
            FactoryPages(FactoryPage.FirstRequest(away = false), text.value, events, Modifier.fillMaxSize())
        }
    }

    @Test
    fun galleryWithTheMouseOnMakeYourOwn() = rule.screen(
        1440,
        892,
        true,
        make = account(emptyList()),
        act = {
            onNodeWithText("Make your own").performMouseInput { moveTo(center) }
            waitForIdle()
        },
    ) { CardEditor(it, rule.platform, onBack = {}, startBrowsing = true, onFactory = {}) }

    @Test
    fun galleryWithTheMenuOfAnOwnTileOpen() = rule.screen(
        1440,
        892,
        false,
        make = account(listOf(tile("t0", "Coffee"), tile("t1", "A tile with a very long name"))),
        act = {
            onAllNodesWithContentDescription("More options").onFirst().performClick()
            waitForIdle()
        },
    ) { CardEditor(it, rule.platform, onBack = {}, startBrowsing = true, onFactory = {}) }

    private fun account(tiles: List<CustomTile>): (CoroutineScope) -> EditorState = { _ ->
        val sample = SampleAgent(DemoClock())
        val own = object : CustomTiles by sample.customTiles {
            override val view = MutableStateFlow(CustomTilesView(tiles))

            override fun tilePreview(looks: Flow<TileLook>) = sample.customTiles.tilePreview(looks.map { it.copy(tile = "coffee", version = null) })

            override fun tilePreviews(looks: Flow<TileLook>) = sample.customTiles.tilePreviews(looks.map { it.copy(tile = "coffee", version = null) })
        }
        val agent = object : Agent by sample {
            override val customTiles = own
        }
        EditorState(agent, rule.platform.builtinSources, Sample.friends)
    }

    private fun tile(id: String, name: String, trouble: TileTrouble? = null) =
        CustomTile(id, name, TileSetup(), listOf(TileVersion(1, "", rule.now)), null, trouble)

    private fun gallery(count: Int, asked: List<TileWishView> = emptyList()) = rule.screen(
        412,
        892,
        true,
        make = account(
            List(count) { tile("t$it", "A tile with a very long name, number $it of them") } +
                asked.mapIndexed { index, wish -> CustomTile("w$index", "", null, emptyList(), wish, null) },
        ),
    ) { CardEditor(it, rule.platform, onBack = {}, startBrowsing = true, onFactory = {}) }

    @Test
    fun ownTilePanel() = panel(null)

    @Test
    fun ownTilePanelAwaitsApproval() = panel(TileTrouble.AwaitsApproval("curl -s https://example.com/steps.json | jq .today"))

    @Test
    fun ownTilePanelWithNoData() = panel(TileTrouble.NoData("the command answered with nothing"))

    @Test
    fun ownTilePanelFailed() = panel(TileTrouble.Failed("render is not a function"))

    private fun panel(trouble: TileTrouble?) = rule.screen(
        412,
        1000,
        true,
        make = account(listOf(tile("coffee", "Coffee", trouble))),
        act = { state ->
            state.select(EditorScope.Main)
            waitForIdle()
            val first = state.ui.layout.row.fittedInto(GridKind.ROW).first()
            val own = Widget(scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + "coffee")), place = first.place)
            state.submit(EditorEdit.TileChange(GridKind.ROW, first.id, own))
            waitForIdle()
            onAllNodesWithTag(GRID_TILE_TAG).onFirst().performClick()
            waitForIdle()
        },
    ) { CardEditor(it, rule.platform, onBack = {}, onFactory = {}) }

    @Test
    fun remakeCellAfterTheLooks() = remake(412, WidgetKind.WEATHER)

    @Test
    fun remakeCellOfATileWithOneLook() = remake(412, WidgetKind.TEXT)

    @Test
    fun remakeCellInTheWindow() = remake(1440, WidgetKind.WEATHER)

    private fun remake(width: Int, kind: WidgetKind) = rule.screen(
        width,
        892,
        true,
        make = account(emptyList()),
        act = { state ->
            state.select(EditorScope.Main)
            waitForIdle()
            val row = state.ui.layout.row.fittedInto(GridKind.ROW)
            val shown = row + state.ui.layout.detail.fittedInto(GridKind.DETAIL)
            onAllNodesWithTag(GRID_TILE_TAG)[shown.indexOfFirst { it.kind == kind }].performClick()
            waitForIdle()
            onNodeWithContentDescription("Remake with an agent").performScrollTo()
            waitForIdle()
        },
    ) { CardEditor(it, rule.platform, onBack = {}, onFactory = {}) }

    @Test
    fun cardAsk() = card({ ask() })

    @Test
    fun cardAskLightInTheWindow() = card({ ask() }, dark = false, width = 1440)

    @Test
    fun cardWaiting() = card({ ask(FactoryLine.Waiting) })

    @Test
    fun cardFailed() = card({ ask(FactoryLine.Failed) })

    @Test
    fun cardDone() = card({ done() })

    @Test
    fun cardDoneLightInTheWindow() = card({ done() }, dark = false, width = 1440)

    @Test
    fun cardBeingCorrected() = card({ done(FactoryLine.Working) })

    @Test
    fun cardReadsTheRules() = card({ ask(FactoryLine.Drawing("OpenCode"), CardWork(CardStage.Reading)) })

    @Test
    fun cardDrawsItsTiles() = card({ ask(FactoryLine.Drawing("OpenCode"), CardWork(CardStage.Drawing(3), 3, inWork)) })

    @Test
    fun cardOfASilentAgent() = card({ ask(FactoryLine.Drawing("OpenCode", silent = true), CardWork(CardStage.Silent("OpenCode", 2), 5, inWork.take(2))) })

    @Test
    fun cardDrawsItsTilesLightInTheWindow() =
        card({ ask(FactoryLine.Drawing("OpenCode"), CardWork(CardStage.Drawing(3), 3, inWork)) }, dark = false, width = 1440)

    @Test
    fun cardCorrectedByItsOwnRun() = card({ done(FactoryLine.Drawing("OpenCode"), CardWork(CardStage.Reading, 1)) })

    private val inWork by lazy {
        List(3) { TileSize(2, 2) }.mapIndexed { at, size ->
            WorkTile("t$at", size, SceneDrawing(tile = "t$at", scene = scenes[at % scenes.size], cols = size.cols, rows = size.rows))
        }
    }

    @Test
    fun setsOfTheUser() = rule.screen(412, 892, true, make = account(emptyList())) {
        SetsPage(it, SampleAgent(DemoClock()), rule.platform, onTop = true, onBack = {}, onOpen = { _, _ -> })
    }

    @Test
    fun cardDoneFilled() = card({ done() }, text = FIX)

    @Test
    fun cardDoneWide() = card({ done() }, width = 1280, height = 824)

    @Test
    fun cardDoneFilledWide() = card({ done() }, width = 1280, height = 824, text = FIX)

    @Test
    fun setMenuOpen() {
        val more = runBlocking { getString(Res.string.action_more) }
        val sample = SampleAgent(DemoClock())
        val kept = object : CustomCards by sample.customCards {
            override val cards = MutableStateFlow(listOf(done().card))
        }
        val agent = object : Agent by sample {
            override val customCards = kept
        }
        val open: DesktopComposeUiTest.(EditorState) -> Unit = {
            onAllNodes(hasContentDescription(more)).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        }
        rule.screen(412, 892, true, make = account(emptyList()), act = open) {
            SetsPage(it, agent, rule.platform, onTop = true, onBack = {}, onOpen = { _, _ -> })
        }
    }

    private fun ask(line: FactoryLine? = null, work: CardWork? = null) = FactoryPage.CardAsk(
        makeup = CardMakeup.MIX,
        away = false,
        wish = line?.let { FirstWish("A card about the sea", it, work) },
    )

    private fun done(line: FactoryLine? = null, work: CardWork? = null) = FactoryPage.CardDone(
        card = CustomCard("sea", "Sea", runBlocking { Packs.first().layoutFor(emptyList()).layout(ByteString.EMPTY) }, CardMakeup.MIX, rule.now, null),
        drawings = emptyMap(),
        wish = line?.let { FirstWish("", it, work) },
        working = line == FactoryLine.Working,
        button = if (line == FactoryLine.Working) FactoryButton.STOP else FactoryButton.PLACE,
    )

    private fun card(page: () -> FactoryPage, dark: Boolean = true, width: Int = 412, height: Int = 892, text: String = "") =
        rule.screen(width, height, dark, make = { page() }) {
            FactoryPages(it, text, FactoryEvents(onConnection = {}), Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), EditorCardPictures)
        }
}
