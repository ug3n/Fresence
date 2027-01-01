package app.fresence.ui.rooms

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.scene.LocalTileActs
import app.fresence.card.scene.TileActs
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.ClipStills
import app.fresence.card.tile.FakeClipDecoder
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesOrder
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.seriesItem
import app.fresence.card.tile.tile
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.media.ClipDecoder
import app.fresence.media.ViewerPhase
import app.fresence.model.AccountId
import app.fresence.model.AccountName
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.LocalFile
import app.fresence.model.MediaPosting
import app.fresence.model.RoomId
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.resolveCard
import app.fresence.model.scene.sceneElement
import app.fresence.model.toWire
import app.fresence.ui.app.FeltHaptics
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.dropOwnWeatherTiles
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.StickerUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.platform.SeenMedia
import app.fresence.ui.room.HoldItem
import app.fresence.ui.room.HoldMenu
import app.fresence.ui.room.HoldStep
import app.fresence.ui.room.HoldTarget
import app.fresence.ui.room.LATE_TAP_MS
import app.fresence.ui.room.NoMotion
import app.fresence.ui.room.composedFrames
import app.fresence.ui.room.sticker.NoteInFlight
import app.fresence.ui.room.sticker.NoteOverhang
import app.fresence.ui.rooms.link.TileLinkAsk
import app.fresence.uikit.ChevronTurn
import app.fresence.uikit.FRAME_ACTION
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.MotionLog
import app.fresence.uikit.captureToImage
import app.fresence.uikit.framesRequested
import app.fresence.uikit.popProblem
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.runSkikoComposeUiTest
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Ink
import fresence.content.v1.Layout
import fresence.content.v1.Num
import fresence.content.v1.OnMissing
import fresence.content.v1.Paper
import fresence.content.v1.Scene
import fresence.content.v1.SceneBack
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneShape
import fresence.content.v1.SceneTile
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.content.v1.Tap
import fresence.content.v1.Widget
import fresence.local.v1.OwnQuickAction
import fresence.local.v1.QuickActions
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import androidx.compose.ui.unit.height as rectHeight
import fresence.content.v1.Place as WirePlace

private val Start = Instant.parse("2026-11-08T12:00:00Z")
private const val NAME = "Nika"
private const val DETAIL_TEXT = "Back at six"
private const val LOWEST_DETAIL_TEXT = "ZZ1234"
private const val PILL_TEXT = "New photo and clip"
private const val PILL_LEAVES_MS = 200L
private const val QUICK_ANSWER_MS = 300L
private const val FRESH_PHOTO_TEXT = "New photo"
private const val TALL_CARD = "Ilya"
private const val WAITING = "Getting the weather"
private const val WEATHER = "Weather"
private const val ONLINE = "Online"
private val VIEWPORT = 600.dp
private val SHORT_VIEWPORT = 300.dp
private val NOTED_VIEWPORT = 360.dp
private val CLEARANCE = 120.dp
private val CARD_INSET = 12.dp
private const val TOGGLE_FRAME_MS = 16L
private const val MAX_WIDTH_STEP = 0.25f
private const val FADED_BEFORE_THE_CUT = 0.75f
private const val PRESS_FRAMES = 20
private const val QUICK_PRESS_FRAMES = 4
private const val WARMED_BY_FRAME = 16
private const val MOVE_RECOMPOSITIONS = 2
private const val OPEN_FRAMES = 30
private const val PILL_OPEN_FRAMES = 45
private const val SWIPE_START_FRAMES = 8
private const val SWIPE_STEPS = 8
private const val SWIPE_STEP_PX = 24f
private const val DESKTOP_WIDTH = 1360f
private const val DESKTOP_HEIGHT = 900f
private const val WARM_RED = 0.35f
private const val WARM_OVER_BLUE = 0.25f
private const val FLYING_PHOTO_MIN_INK = 30
private const val WARM_PICTURE_WIDTH = 960
private const val WARM_PICTURE_HEIGHT = 540
private const val WARM_STRIPE = 60
private const val BOX_PROBE_HEIGHT = 60
private const val MAX_BOX_STEP = 0.16f
private const val BOX_NOISE = 0.01f
private const val PILL_LANDING_SLACK = 4f
private const val PAGING_FRAMES = 60
private const val VIEWER_OPEN_FRAMES = 600
private const val FETCH_TIMEOUT_MS = 20_000L
private const val LINE_STILL_SIDE = 1024
private const val LINE_WIDTH = 4f
private const val STILL_GREEN = 0.9f
private const val LINE_DARK = 0.1f
private const val SHARP_EDGE = 12
private const val DETAIL_LABEL = "Details"
private val STICKERED_CARD_WIDTH = 328.dp
private const val LANDING_SETTLE_MS = 1_000L
private const val LANDING_SLACK_PX = 0.5f
private const val MEDIA_SWIPE_SHARE = 8f
private const val MID_FLIGHT_MS = 100L
private const val CLOSE_STARTS_AT_SHARE = 0.8f
private val PAGED_WHILE_OPENING_MS = listOf(0L, 200L, 400L, 600L, 800L)
private const val COLOR_SLACK = 0.06f
private const val CLOSE_FRAMES = 90
private const val LANDING_NEAR = 2f
private const val LANDING_TAIL_FRAMES = 12
private const val CLOSE_TAIL_FROM = 20
private const val SHADE_STEP = 0.06f
private const val CHEVRON_HALF_TURN = 180f
private const val CHEVRON_SLACK = 0.05f
private const val PRESS_SHRINK_PX = 2f

internal fun cupCard(me: Boolean, back: SceneBack?, tap: Tap = Tap(act = "cup")): PersonUi {
    fun num(value: Float) = Num(value_ = value)
    fun widget(tile: String, label: String) =
        Widget(scene = SceneTile(ref = ElementRef(element = "tile_$tile")), place = WirePlace(cols = 2, rows = 1), label = label)
    fun drawn(tile: String, node: SceneNode) = ElementId("tile_$tile") to checkNotNull(
        sceneElement(
            tile,
            listOf(SceneDrawing(tile = tile, cols = 2, rows = 1, scene = Scene(nodes = listOf(node), back = back), observed_at = Start.toJavaInstant())),
        ),
    )
    val cup = SceneNode(x = num(36f), y = num(36f), fill = "primary", shape = SceneShape(w = num(30f)), tap = tap)
    val device = DeviceId("desk".encodeUtf8())
    val listed = listOf(Device(device_id = device.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP))
    val sent = Card(name = NAME, devices = listed, layout = Layout(row = listOf(widget("cup", "Cup")), detail = listOf(widget("more", "More"))))
    val elements = mapOf(device to mapOf(drawn("cup", cup), drawn("more", cup.copy(tap = null))))
    return PersonUi(AccountId(ByteString.EMPTY), me, resolveCard(sent, setOf(device), elements, Start), MemberPresence.Online)
}

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
class PersonCardToggleTest {
    private val felt = FeltHaptics()

    private fun runBare(block: ComposeUiTest.() -> Unit) = runComposeUiTest { block() }

    private val marked = mutableMapOf<String, String?>()
    private val actions = mutableListOf<String?>()
    private var mediaScreen: MediaScreen? = null
    private val back = TestBack()
    private val marks = FrameMarks { key, value ->
        marked[key] = value
        if (key == FRAME_ACTION) actions += value
    }

    @Suppress("ktlint:standard:max-line-length")
    private fun cards(
        test: ComposeUiTest,
        seen: SeenMedia? = null,
        tileMotion: Boolean = false,
        fetched: Boolean = false,
        alone: Boolean = false,
        joining: Boolean = false,
        only: AccountId? = null,
        sky: Boolean = true,
        decoder: ClipDecoder? = null,
        stills: ClipStills = ClipStills.Shared,
        inRoom: RoomId = Sample.friends,
        wide: Boolean = false,
        picture: File? = null,
        prepare: suspend SampleAgent.() -> Unit = {},
    ) = with(test) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.prepare() }
        if (!sky) runBlocking { agent.dropOwnWeatherTiles() }
        val room = checkNotNull(roomUi(agent.model.value, inRoom, Start)).let { shown ->
            when {
                joining -> shown.copy(joining = true)
                alone -> shown.copy(cards = shown.cards.filter { it is PersonUi && it.me })
                only != null -> shown.copy(cards = shown.cards.filter { it.account == only })
                else -> shown
            }
        }
        val files = if (fetched) fetchedMedia(agent, picture) else null
        val ticker = mutableStateOf(Start)
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(back)
                onDispose { dispatcher?.removeInput(back) }
            }
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(
                    ticker,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(ticker),
                    LocalTileMotion provides tileMotion,
                    LocalFrameMarks provides marks,
                    LocalSeenMedia provides seen,
                    *LocalCardAmbient providesWithMedia remember { CardAmbient(decoder, stills) },
                ) {
                    if (only != null) {
                        MediaScreenLayout(if (wide) Modifier.fillMaxSize() else Modifier) {
                            mediaScreen = LocalMediaScreen.current
                            RoomCards(room, onUpdate = {}, onLeave = {}, media = files)
                        }
                    } else {
                        RoomCards(room, onUpdate = {}, onLeave = {}, media = files)
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun SampleAgent.servingEveryPostFrom(picture: File): MediaPosting {
        val media = model.value.media
        val paths = media.items.values.flatten().associate { it.ref.id to picture.absolutePath }
        val served = MutableStateFlow(model.value.copy(media = media.copy(files = paths)))
        return object : MediaPosting by this {
            override val model: StateFlow<AppModel> = served
        }
    }

    private fun warmStripes(): File = File.createTempFile("warm-stripes", ".png").apply {
        deleteOnExit()
        val image = BufferedImage(WARM_PICTURE_WIDTH, WARM_PICTURE_HEIGHT, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        for (left in 0 until image.width step WARM_STRIPE) {
            graphics.color = if (left / WARM_STRIPE % 2 == 0) java.awt.Color.ORANGE else java.awt.Color.RED
            graphics.fillRect(left, 0, WARM_STRIPE, image.height)
        }
        graphics.dispose()
        ImageIO.write(image, "png", this)
    }

    private fun ComposeUiTest.fetchedMedia(agent: SampleAgent, picture: File?): MediaFiles {
        val confined = Dispatchers.Default.limitedParallelism(1)
        val files = MediaFiles(picture?.let { agent.servingEveryPostFrom(it) } ?: agent, CoroutineScope(SupervisorJob() + confined))
        val posts = agent.model.value.media.items.values.flatten().map { it.ref.id }
        runBlocking(confined) { files.show("card", posts.toSet()) }
        waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { posts.all { files.file(it.bytes.hex()) != null } }
        return files
    }

    @Test
    fun tapOnTheCardBodyTogglesTheDetail() = runBare {
        cards(this)
        onNodeWithText(DETAIL_TEXT).assertDoesNotExist()
        onNodeWithText(NAME).performClick()
        waitForIdle()
        onNodeWithText(DETAIL_TEXT).assertIsDisplayed()
        onNodeWithText(NAME).performClick()
        waitForIdle()
        onNodeWithText(DETAIL_TEXT).assertDoesNotExist()
    }

    @Test
    fun anOwnCardAloneInARoomComesInOpenSoTheFirstRoomDoesNotShrinkTheStarterCard() = runBare {
        cards(this, alone = true)
        onNodeWithText(DETAIL_TEXT).assertIsDisplayed()
    }

    @Test
    fun anOwnCardAmongFriendsComesInClosed() = runBare {
        cards(this)
        onNodeWithText(DETAIL_TEXT).assertDoesNotExist()
    }

    @Test
    fun anOwnCardStaysOpenInARoomThatWaitsForItsInviter() = runBare {
        cards(this, joining = true)
        onNodeWithText(DETAIL_TEXT).assertIsDisplayed()
    }

    private fun ComposeUiTest.card(me: Boolean, menu: HoldMenu?, starter: Boolean = true) {
        val sent = Card(name = NAME)
        val person = PersonUi(AccountId(ByteString.EMPTY), me, resolveCard(sent, emptySet(), emptyMap(), Start), MemberPresence.Online)
        val ticker = mutableStateOf(Start)
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                    PersonCard(person, hold = menu, openAtStart = starter)
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun theOwnWeatherTileSaysItIsComingForAMinuteAndAFriendsKeepsItsName() = runBare {
        val weather = tile(WidgetKind.WEATHER, place = Place(col = 0, row = 0, cols = 4, rows = 1), form = Form.FORM_SKY, onMissing = OnMissing.ON_MISSING_DIM)
        val pc = DeviceId("pc".encodeUtf8())
        val devices = listOf(Device(device_id = pc.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP))
        val card = resolveCard(Card(name = NAME, devices = devices, layout = Layout(row = listOf(weather))), setOf(pc), mapOf(pc to emptyMap()), Start)
        val mine = PersonUi(AccountId("me".encodeUtf8()), true, card, MemberPresence.Online)
        val friend = PersonUi(AccountId("friend".encodeUtf8()), false, card, MemberPresence.Online)
        val now = mutableStateOf(Start)
        tiled(now) {
            Column {
                PersonCard(mine, openAtStart = false)
                PersonCard(friend, openAtStart = false)
            }
        }
        onAllNodesWithText(WAITING, useUnmergedTree = true).assertCountEquals(1)
        onAllNodesWithText(WEATHER, useUnmergedTree = true).assertCountEquals(1)

        now.value = Start + 61.seconds
        waitForIdle()
        onAllNodesWithText(WAITING, useUnmergedTree = true).assertCountEquals(0)
        onAllNodesWithText(WEATHER, useUnmergedTree = true).assertCountEquals(2)
    }

    @Test
    fun anOnlinePersonWithOldValuesReadsJustOnlineUnderTheName() = runBare {
        val cards = checkNotNull(roomUi(SampleAgent(DemoClock()).model.value, Sample.friends, Start)).cards
        val ilya = cards.single { it.account == Sample.ilya } as PersonUi
        tiled { PersonCard(ilya.copy(presence = MemberPresence.Online), openAtStart = false) }

        onNodeWithText(ONLINE, useUnmergedTree = true).assertExists()
    }

    private fun ComposeUiTest.cardWithIdleMusic(onMissing: OnMissing) {
        val pc = DeviceId("pc".encodeUtf8())
        val music = tile(WidgetKind.MEDIA, place = Place(col = 0, row = 0, cols = 4, rows = 1), form = Form.FORM_PLAYER, onMissing = onMissing)
        val devices = listOf(Device(device_id = pc.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP))
        val sent = Card(name = NAME, devices = devices, layout = Layout(row = listOf(music)))
        val resolved = resolveCard(sent, setOf(pc), mapOf(pc to emptyMap()), Start)
        val person = PersonUi(AccountId(ByteString.EMPTY), true, resolved, MemberPresence.Online)
        val ticker = mutableStateOf(Start)
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                    PersonCard(person, hold = HoldMenu(), openAtStart = false)
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun idleMusicTileSetToDimStaysOnOwnHomeCard() = runBare {
        cardWithIdleMusic(OnMissing.ON_MISSING_DIM)
        onNodeWithTag(CARD_ROW_TAG, useUnmergedTree = true).assertExists()
    }

    @Test
    fun idleMusicTileSetToHideLeavesOwnHomeCard() = runBare {
        cardWithIdleMusic(OnMissing.ON_MISSING_UNSPECIFIED)
        onNodeWithTag(CARD_ROW_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aTapOnAnActRunsItAndATapBesideItOpensTheCard() = runBare {
        val acts = mutableListOf<String>()
        cardWithActs(HoldMenu(), acts)
        onNode(hasContentDescription("Cup") and hasClickAction(), useUnmergedTree = true).performTouchInput { click() }
        waitForIdle()
        assertEquals(listOf("cup"), acts)
        assertEquals(listOf(Haptic.TILE_TAPPED), felt.played)
        onNodeWithContentDescription("More", useUnmergedTree = true).assertDoesNotExist()

        onAllNodesWithContentDescription("Cup", useUnmergedTree = true).onFirst().performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
        waitForIdle()
        assertEquals(listOf("cup"), acts)
        onNodeWithContentDescription("More", useUnmergedTree = true).assertExists()
    }

    @Test
    fun aHoldOnAnActOpensTheCardMenuAndRunsNothing() = runBare {
        val acts = mutableListOf<String>()
        val menu = HoldMenu()
        cardWithActs(menu, acts)
        onNode(hasContentDescription("Cup") and hasClickAction(), useUnmergedTree = true).performTouchInput { longClick(durationMillis = 800) }
        waitForIdle()
        assertTrue(menu.open, "the hold did not reach the card")
        assertEquals(emptyList(), acts)
    }

    @Test
    fun aTapOnATileWithABackTurnsItAndDoesNotOpenTheCard() = runBare {
        cardWithActs(HoldMenu(), mutableListOf(), back = SceneBack())
        onAllNodesWithContentDescription("Cup", useUnmergedTree = true).onFirst().performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
        waitForIdle()
        onNodeWithContentDescription("More", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aFriendTileWithAnActRunsNothingAndTheTapOpensTheCard() = runBare {
        val acts = mutableListOf<String>()
        cardWithActs(HoldMenu(), acts, me = false)
        onNodeWithContentDescription("Cup", useUnmergedTree = true).performTouchInput { click() }
        waitForIdle()
        assertEquals(emptyList(), acts)
        onNodeWithContentDescription("More", useUnmergedTree = true).assertExists()
    }

    @Test
    fun aFriendTileWithABackTurns() = runBare {
        cardWithActs(HoldMenu(), mutableListOf(), back = SceneBack(), me = false)
        onAllNodesWithContentDescription("Cup", useUnmergedTree = true).onFirst().performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
        waitForIdle()
        onNodeWithContentDescription("More", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aTapOnATileWithABackReachesWhatHoldsItWhereTouchesAreOff() = runBare {
        var reached = 0
        val row = cupCard(me = true, back = SceneBack()).card.row
        tiled { Box(Modifier.pointerInput(Unit) { detectTapGestures { reached++ } }) { CardGrid(row, GridKind.ROW, null, null) } }
        onNodeWithContentDescription("Cup", useUnmergedTree = true).performTouchInput { click() }
        waitForIdle()
        assertEquals(1, reached)
    }

    @Test
    fun aTapOnALinkHandsItToThePlatformAndRunsNoAct() = runBare {
        val acts = mutableListOf<String>()
        val opened = mutableListOf<String>()
        cardWithActs(HoldMenu(), acts, tap = Tap(open_ = "https://a.example/"), opened = opened)
        onNode(hasContentDescription("Cup") and hasClickAction(), useUnmergedTree = true).performTouchInput { click() }
        waitForIdle()
        assertEquals(listOf("https://a.example/"), opened)
        assertEquals(emptyList(), acts)
        assertEquals(listOf(Haptic.TILE_TAPPED), felt.played)
    }

    @Test
    fun aFriendsLinkIsAskedAboutAndLeavesTheCardClosed() = runBare {
        val opened = mutableListOf<String>()
        val links = linkAsk()
        val acts = mutableListOf<String>()
        cardWithActs(HoldMenu(), acts, me = false, tap = Tap(open_ = "https://a.example/", friends = true), opened = opened, friendLinks = links)
        onNode(hasContentDescription("Cup") and hasClickAction(), useUnmergedTree = true).performTouchInput { click() }
        waitForIdle()
        assertEquals("a.example", links.question?.host)
        assertEquals(emptyList(), opened)
        assertEquals(emptyList(), acts)
        onNodeWithContentDescription("More", useUnmergedTree = true).assertDoesNotExist()
        links.open()
        assertEquals(listOf("https://a.example/"), opened)
    }

    private fun ComposeUiTest.cardWithActs(
        menu: HoldMenu,
        ran: MutableList<String>,
        back: SceneBack? = null,
        me: Boolean = true,
        tap: Tap = Tap(act = "cup"),
        opened: MutableList<String> = mutableListOf(),
        friendLinks: TileLinkAsk = linkAsk(),
    ) {
        val person = cupCard(me, back, tap)
        val links = object : UriHandler {
            override fun openUri(uri: String) {
                opened.add(uri)
            }
        }
        val acts = object : TileActs {
            override fun allows(tile: String) = tile == "cup"

            override fun act(tile: String, tap: Tap) {
                ran.add(tap.act)
            }
        }
        tiled {
            CompositionLocalProvider(LocalTileActs provides acts, LocalFriendLinks provides friendLinks, LocalUriHandler provides links) {
                PersonCard(person, hold = menu, openAtStart = false)
            }
        }
    }

    private fun linkAsk(): TileLinkAsk {
        val agent = SampleAgent(DemoClock())
        return TileLinkAsk({ agent.model.value.config }, agent::editConfig, CoroutineScope(Dispatchers.Unconfined))
    }

    @Test
    fun theUndoPillRunsOneUndoAndLeavesTheCardClosedAndItsTilesInPlace() = runBare {
        val tiles = FakeTiles(placedTile("cup"))
        val menu = HoldMenu()
        ownCardWithUndo(tiles, menu)
        fun tile() = onNode(hasContentDescription("Cup") and hasClickAction(), useUnmergedTree = true)
        val before = tile().fetchSemanticsNode().boundsInRoot
        tile().performTouchInput { click() }
        waitForIdle()
        assertEquals(before, tile().fetchSemanticsNode().boundsInRoot, "the pill moved the first tile")

        val pill = onNodeWithContentDescription("Undo: cup")
        pill.performTouchInput { longClick(durationMillis = 800) }
        waitForIdle()
        assertFalse(menu.open, "a hold on the pill opened the card menu")
        assertEquals(0, tiles.undone.size)
        pill.performTouchInput { click() }
        waitForIdle()
        assertEquals(1, tiles.undone.size)
        pill.assertDoesNotExist()
        assertEquals(before, tile().fetchSemanticsNode().boundsInRoot)
        onNodeWithContentDescription("More", useUnmergedTree = true).assertDoesNotExist()
    }

    private fun quickMenu(own: OwnQuickAction = OwnQuickAction.OWN_QUICK_ACTION_UNSPECIFIED, sticker: Boolean = false) = HoldMenu { QuickActions(own, sticker) }

    @Test
    fun withoutAChoiceNoCardHasAQuickButton() = runBare {
        ownCardWithUndo(FakeTiles(placedTile("cup")), HoldMenu())
        onNodeWithContentDescription("Edit card").assertDoesNotExist()
        onNodeWithContentDescription("Hide").assertDoesNotExist()
    }

    @Test
    fun aPointerOverTheQuickButtonOnlyBrightensItsIcon() = quickButtonAnswersWithItsIconOnly { performMouseInput { moveTo(center) } }

    @Test
    fun aPressOnTheQuickButtonDrawsNoCircleAroundItsIcon() = quickButtonAnswersWithItsIconOnly { performTouchInput { down(center) } }

    private fun quickButtonAnswersWithItsIconOnly(act: SemanticsNodeInteraction.() -> Unit) = runBare {
        ownCardWithUndo(FakeTiles(placedTile("cup")), quickMenu(OwnQuickAction.OWN_QUICK_ACTION_EDIT))
        waitForIdle()
        val button = onNodeWithContentDescription("Edit card")
        val rest = button.captureToImage().toPixelMap()

        button.act()
        mainClock.advanceTimeBy(QUICK_ANSWER_MS)
        waitForIdle()

        val answered = button.captureToImage().toPixelMap()
        val changed = (0 until rest.height).flatMap { y -> (0 until rest.width).map { x -> x to y } }.filter { (x, y) -> rest[x, y] != answered[x, y] }
        assertTrue(changed.isNotEmpty(), "the icon answers")
        val glyph = with(density) { 18.dp.toPx() } / 2 + 1
        val away = changed.filter { (x, y) -> abs(x - rest.width / 2f) > glyph || abs(y - rest.height / 2f) > glyph }
        assertEquals(emptyList(), away, "something is drawn around the icon")
    }

    @Test
    fun onAComputerThePencilIsOnTheOwnCardOnlyUnderThePointer() = runBare {
        val menu = quickMenu().apply { pointerHover = true }
        val picked = mutableListOf<HoldItem>()
        menu.onPick = { picked += it }
        ownCardWithUndo(FakeTiles(placedTile("cup")), menu)
        val pencil = onNodeWithContentDescription("Edit card")
        pencil.assertDoesNotExist()

        onNodeWithText(NAME).performMouseInput { moveTo(center) }
        waitForIdle()
        pencil.performMouseInput { click() }
        waitForIdle()
        assertEquals(listOf<HoldItem>(HoldItem.EditCard), picked)

        onRoot().performMouseInput { exit(Offset(-1f, -1f)) }
        waitForIdle()
        pencil.assertDoesNotExist()
    }

    @Test
    fun thePencilTurnedOffStaysAwayFromThePointer() = runBare {
        ownCardWithUndo(FakeTiles(placedTile("cup")), quickMenu(OwnQuickAction.OWN_QUICK_ACTION_NONE).apply { pointerHover = true })
        onNodeWithText(NAME).performMouseInput { moveTo(center) }
        waitForIdle()
        onNodeWithContentDescription("Edit card").assertDoesNotExist()
    }

    @Test
    fun theUndoTakesThePlaceOfTheEditButtonAndALateTapForItDoesNotEdit() = runBare {
        val tiles = FakeTiles(placedTile("cup"))
        val menu = quickMenu(OwnQuickAction.OWN_QUICK_ACTION_EDIT)
        val picked = mutableListOf<HoldItem>()
        menu.onPick = { picked += it }
        ownCardWithUndo(tiles, menu)
        fun edit() = onNodeWithContentDescription("Edit card")
        val place = edit().fetchSemanticsNode().boundsInRoot.center
        fun tapPlace() {
            onRoot().performTouchInput { click(place) }
            mainClock.advanceTimeBy(PILL_LEAVES_MS)
        }

        onNode(hasContentDescription("Cup") and hasClickAction(), useUnmergedTree = true).performTouchInput { click() }
        waitForIdle()
        edit().assertDoesNotExist()
        mainClock.autoAdvance = false
        tapPlace()
        assertEquals(1, tiles.undone.size, "the undo pill does not take a tap on the button's place")

        tapPlace()
        assertEquals(emptyList(), picked, "a late tap for the undo opened the editor")

        mainClock.advanceTimeBy(LATE_TAP_MS + 100L)
        tapPlace()
        assertEquals(listOf<HoldItem>(HoldItem.EditCard), picked)
        assertFalse(menu.open)
        onNodeWithContentDescription("More", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun theHideButtonOpensTheMenuAtTheDurationsAndHidesNothingYet() = runBare {
        val menu = quickMenu(OwnQuickAction.OWN_QUICK_ACTION_HIDE)
        val picked = mutableListOf<HoldItem>()
        menu.onPick = { picked += it }
        ownCardWithUndo(FakeTiles(placedTile("cup")), menu)
        onNodeWithContentDescription("Hide").performTouchInput { click() }
        waitForIdle()
        assertTrue(menu.open)
        assertEquals(HoldStep.HIDE, menu.step)
        assertEquals(emptyList(), picked)
        onNodeWithContentDescription("Hide").assertDoesNotExist()
    }

    @Test
    fun theStickerButtonIsOnlyOnAFriendsCardAndStartsAStickerForThem() = runBare {
        val menu = quickMenu(sticker = true)
        val asked = mutableListOf<HoldTarget.Friend>()
        menu.stickerEntry { asked += it }
        ownCardWithUndo(FakeTiles(placedTile("cup")), menu, me = false)
        onNodeWithContentDescription("Sticker").performTouchInput { click() }
        waitForIdle()
        assertEquals(1, asked.size)
        assertFalse(menu.open)
        onNodeWithContentDescription("More", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aFastSecondTapWhereTheTileNoLongerTakesItDoesNotFoldOrOpenTheCard() = runBare {
        val acts = ownCardWithUndo(FakeTiles(placedTile("cup")), HoldMenu())
        fun tapBeside() = onAllNodesWithContentDescription("Cup", useUnmergedTree = true).onFirst()
            .performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
        onNode(hasContentDescription("Cup") and hasClickAction(), useUnmergedTree = true).performTouchInput { click() }
        waitForIdle()
        tapBeside()
        waitForIdle()
        onNodeWithContentDescription("More", useUnmergedTree = true).assertDoesNotExist()

        runOnIdle { acts().undo() }
        waitForIdle()
        tapBeside()
        waitForIdle()
        onNodeWithContentDescription("More", useUnmergedTree = true).assertExists()
    }

    @Test
    fun aFriendCardNeverShowsTheUndoPill() = runBare {
        val tiles = FakeTiles(placedTile("cup"))
        val acts = ownCardWithUndo(tiles, HoldMenu(), me = false)
        runOnIdle { acts().act("cup", Tap(act = "cup")) }
        waitForIdle()
        assertNotNull(acts().last)
        onNodeWithContentDescription("Undo: cup").assertDoesNotExist()
    }

    @Test
    fun aLongNameLeavesTheUndoPillWholeOnANarrowPhoneWithLargeText() = runBare {
        val name = "Maximiliana Konstantinopolskaya-Voskresen"
        val tiles = FakeTiles(placedTile("cup"))
        val acts = ownCardWithUndo(tiles, HoldMenu(), width = 320.dp, fontScale = 1.3f, name = name)
        runOnIdle { acts().act("cup", Tap(act = "cup")) }
        waitForIdle()
        val pill = onNodeWithContentDescription("Undo: cup").fetchSemanticsNode().boundsInRoot
        val title = onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        with(density) {
            assertTrue(pill.width >= 116.dp.toPx() - 1f, "the pill is squeezed to ${pill.width.toDp()}")
            assertTrue(pill.height >= 48.dp.toPx() - 1f, "the target is ${pill.height.toDp()} tall")
            assertTrue(pill.right <= 320.dp.toPx() && title.right <= pill.left, "pill $pill, name $title")
        }
    }

    private fun ComposeUiTest.ownCardWithUndo(
        tiles: FakeTiles,
        menu: HoldMenu,
        me: Boolean = true,
        width: Dp = 400.dp,
        fontScale: Float = 1f,
        name: String? = null,
    ): () -> OwnTileActs {
        val person = cupCard(me, back = null).let { if (name == null) it else it.copy(card = it.card.copy(name = AccountName(name))) }
        lateinit var acts: OwnTileActs
        tiled {
            val runner = LocalRunner.current
            acts = remember { OwnTileActs(tiles, runner.actions, { _, _, _ -> }) }
            val density = LocalDensity.current
            val ambient = remember { CardAmbient() }
            val scaled = Density(density.density, fontScale)
            CompositionLocalProvider(LocalDensity provides scaled, LocalCardAmbient provides ambient, LocalTileActs provides acts) {
                Box(Modifier.width(width)) { PersonCard(person, hold = menu, openAtStart = false) }
            }
        }
        return { acts }
    }

    private fun ComposeUiTest.tiled(ticker: State<Instant> = mutableStateOf(Start), content: @Composable () -> Unit) {
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(
                    ticker,
                    LocalHaptics provides felt.haptics,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(ticker),
                    LocalTileMotion provides false,
                ) {
                    content()
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun anOwnStarterCardSaysOnlineAndATapOnItsLineOpensNoMenu() = runBare {
        val menu = HoldMenu()
        card(me = true, menu)
        onNodeWithText("Online").assertIsDisplayed().performClick()
        waitForIdle()
        assertFalse(menu.open, "a tap on the header line opened the hold menu")
    }

    @Test
    fun aFriendCardSaysOnline() = runBare {
        card(me = false, HoldMenu())
        onNodeWithText("Online").assertIsDisplayed()
    }

    @Test
    fun anOwnCardInARoomKeepsOnlineAsItsLine() = runBare {
        card(me = true, HoldMenu(), starter = false)
        onNodeWithText("Online").assertIsDisplayed()
    }

    @Test
    fun aToggleIsMarkedWhileTheDetailMovesAndTheOpenCardIsCounted() = runBare {
        cards(this)
        assertTrue(actions.none { it != null })
        assertEquals("0", marked["expanded_cards"])
        onNodeWithText(NAME).performClick()
        waitForIdle()
        assertTrue(actions.any { "card_toggle" in it.orEmpty() }, "marked: $actions")
        assertNull(actions.last())
        assertEquals("1", marked["expanded_cards"])
        onNodeWithText(NAME).performClick()
        waitForIdle()
        assertEquals("0", marked["expanded_cards"])
    }

    @Test
    fun aSampleCardBelowTheListScrollsClearOfTheBottomPaddingWhenItOpens() = runBare {
        val room = checkNotNull(roomUi(sampleModel(Start), Sample.friends, Start))
        val ticker = mutableStateOf(Start)
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                    RoomCards(
                        room,
                        onUpdate = {},
                        onLeave = {},
                        Modifier.height(VIEWPORT),
                        contentPadding = PaddingValues(bottom = CLEARANCE),
                        samples = SamplesPlace.Below { follow -> SampleCards(sampleFriends(Start), follow = follow) },
                    )
                }
            }
        }
        waitForIdle()
        onNodeWithText("Nora").performScrollTo().performClick()
        waitForIdle()
        val chevron = onAllNodesWithContentDescription("Details").filter(hasAnyAncestor(hasText("Nora"))).onLast()
        val gap = VIEWPORT - chevron.getUnclippedBoundsInRoot().bottom
        val expected = CLEARANCE + CARD_INSET
        assertTrue(abs((gap - expected).value) <= 1f, "the chevron of the open card ends $gap above the viewport bottom, expected $expected")
    }

    @Test
    fun aStickerStuckOnACardBelowTheListScrollsTheCardAndItsNoteRowClearOfTheBottomPadding() = runBare {
        val room = checkNotNull(roomUi(sampleModel(Start), Sample.friends, Start))
        val last = room.cards.filterIsInstance<PersonUi>().last()
        val ticker = mutableStateOf(Start)
        var incoming by mutableStateOf<NoteInFlight?>(null)
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                    RoomCards(
                        room,
                        onUpdate = {},
                        onLeave = {},
                        Modifier.width(STICKERED_CARD_WIDTH).height(NOTED_VIEWPORT),
                        contentPadding = PaddingValues(bottom = CLEARANCE),
                        incomingSticker = incoming,
                    )
                }
            }
        }
        waitForIdle()
        val cardId = checkNotNull(onAllNodesWithContentDescription("Details").onLast().fetchSemanticsNode().parent).id
        val card = onNode(SemanticsMatcher("card $cardId") { it.id == cardId })
        assertTrue(card.getUnclippedBoundsInRoot().bottom > NOTED_VIEWPORT, "the last card already fits the viewport: ${card.getUnclippedBoundsInRoot()}")
        incoming = NoteInFlight(last.account, ByteString.EMPTY)
        waitForIdle()
        val noteBottom = card.getUnclippedBoundsInRoot().bottom + NoteOverhang
        assertTrue(noteBottom <= NOTED_VIEWPORT - CLEARANCE + 0.5.dp, "the note row ends at $noteBottom, below ${NOTED_VIEWPORT - CLEARANCE}")
    }

    @Test
    fun aCardClosingAtTheListEndKeepsItsBottomThereWhileTheCardsAboveFollowItDown() = runBare {
        val room = checkNotNull(roomUi(sampleModel(Start), Sample.friends, Start))
        val ticker = mutableStateOf(Start)
        lateinit var scroll: ScrollState
        setContent {
            MaterialTheme {
                scroll = rememberScrollState()
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                    RoomCards(room, onUpdate = {}, onLeave = {}, Modifier.height(SHORT_VIEWPORT), scroll = scroll)
                }
            }
        }
        waitForIdle()
        onNodeWithText("Nora").performScrollTo().performClick()
        waitForIdle()
        val chevron = onAllNodesWithContentDescription("Details").onLast()
        runOnIdle { runBlocking { scroll.scrollTo(scroll.maxValue) } }
        waitForIdle()
        val cardId = checkNotNull(chevron.fetchSemanticsNode().parent).id
        val card = onNode(SemanticsMatcher("card $cardId") { it.id == cardId })
        val end = card.getUnclippedBoundsInRoot().bottom
        val openTop = card.getUnclippedBoundsInRoot().top
        assertTrue(scroll.value > 0 && scroll.value == scroll.maxValue, "the list is not scrolled to its end: ${scroll.value} of ${scroll.maxValue}")
        mainClock.autoAdvance = false
        chevron.performSemanticsAction(SemanticsActions.OnClick)
        val frames = List(PILL_OPEN_FRAMES) {
            mainClock.advanceTimeBy(TOGGLE_FRAME_MS)
            card.getUnclippedBoundsInRoot()
        }
        val bottoms = frames.map { it.bottom }
        val tops = listOf(openTop) + frames.map { it.top }
        assertTrue(bottoms.all { abs((it - end).value) <= 0.5f }, "the card ended at $end and its bottom went through $bottoms")
        assertTrue(tops.zipWithNext().all { (before, after) -> after >= before }, "the card top went back up: $tops")
        assertTrue(tops.last() > openTop, "the list above did not follow the card down: $tops")
    }

    @Test
    fun aSwipeDownOverACardThatIsStillOpeningScrollsTheListInsteadOfBeingCancelledByTheFollow() = runBare {
        val room = checkNotNull(roomUi(sampleModel(Start), Sample.friends, Start))
        val ticker = mutableStateOf(Start)
        lateinit var scroll: ScrollState
        setContent {
            MaterialTheme {
                scroll = rememberScrollState()
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                    RoomCards(
                        room,
                        onUpdate = {},
                        onLeave = {},
                        Modifier.height(VIEWPORT),
                        contentPadding = PaddingValues(bottom = CLEARANCE),
                        scroll = scroll,
                        samples = SamplesPlace.Below { follow -> SampleCards(sampleFriends(Start), follow = follow) },
                    )
                }
            }
        }
        waitForIdle()
        val nora = onNodeWithText("Nora").performScrollTo()
        mainClock.autoAdvance = false
        val rest = scroll.value
        nora.performClick()
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * SWIPE_START_FRAMES)
        val before = scroll.value
        assertTrue(before > rest, "the open follow did not move the list: $rest -> $before of ${scroll.maxValue}")
        onRoot().performTouchInput { down(Offset(centerX, height * 0.25f)) }
        (1..SWIPE_STEPS).forEach {
            onRoot().performTouchInput { moveTo(Offset(centerX, height * 0.25f + it * SWIPE_STEP_PX)) }
            mainClock.advanceTimeBy(TOGGLE_FRAME_MS)
        }
        onRoot().performTouchInput { up() }
        assertTrue(scroll.value < before, "the swipe down left the list at $before, now ${scroll.value}: the open follow pushed it back")
    }

    @Test
    fun chevronTogglesTheDetail() = runBare {
        cards(this, inRoom = Sample.office)
        onAllNodesWithContentDescription("Details").onFirst().performClick()
        waitForIdle()
        onNodeWithText(DETAIL_TEXT).assertIsDisplayed()
    }

    @Test
    fun theChevronTurnsWithTheCardDetailInEveryFrameOfTheOpenAndClose() = runBare {
        cards(this)
        val chevron = onAllNodesWithContentDescription(DETAIL_LABEL).onFirst()
        val cardId = checkNotNull(chevron.fetchSemanticsNode().parent).id
        val card = onNode(SemanticsMatcher("card $cardId") { it.id == cardId })
        fun turn() = chevron.fetchSemanticsNode().config.getOrNull(ChevronTurn)!!.invoke() / CHEVRON_HALF_TURN
        fun cardHeight() = card.getUnclippedBoundsInRoot().let { (it.bottom - it.top).value }
        val closed = cardHeight()
        mainClock.autoAdvance = false
        chevron.performClick()
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 120)
        val open = cardHeight()
        assertTrue(open > closed, "the card did not open: $closed to $open")
        assertEquals(1f, turn(), "the chevron is not turned at rest open")
        fun frames() = List(PILL_OPEN_FRAMES) {
            mainClock.advanceTimeBy(TOGGLE_FRAME_MS)
            ((cardHeight() - closed) / (open - closed)) to turn()
        }
        chevron.performClick()
        val closing = frames()
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 120)
        assertEquals(0f, turn(), "the chevron is not back at rest closed")
        chevron.performClick()
        val opening = frames()
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 120)
        assertEquals(1f, turn(), "the chevron is not turned at rest open")
        chevron.performClick()
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 120)
        assertEquals(0f, turn(), "the chevron is not back at rest closed")
        for ((name, sampled) in listOf("close" to closing, "open" to opening)) {
            assertTrue(sampled.any { (fraction, _) -> fraction in 0.1f..0.9f }, "the $name never passed through the middle: $sampled")
            val apart = sampled.filter { (fraction, turned) -> abs(fraction - turned) > CHEVRON_SLACK }
            assertTrue(apart.isEmpty(), "the chevron left the card detail in the $name, as (detail, chevron): $apart of $sampled")
        }
    }

    @Test
    fun aPressOnTheChevronPressesTheWholeCardInsteadOfHighlightingOnlyTheArrow() = runBare {
        cards(this)
        val chevron = onAllNodesWithContentDescription(DETAIL_LABEL).onFirst()
        val cardId = checkNotNull(chevron.fetchSemanticsNode().parent).id
        fun cardWidth() = onNode(SemanticsMatcher("card $cardId") { it.id == cardId }).fetchSemanticsNode().boundsInRoot.width
        val rest = cardWidth()
        mainClock.autoAdvance = false
        chevron.performTouchInput { down(center) }
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * PRESS_FRAMES)
        val pressed = cardWidth()
        assertTrue(pressed < rest - PRESS_SHRINK_PX, "the card kept its width $rest while the chevron was held, $pressed")
        chevron.performTouchInput { up() }
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 120)
    }

    @Test
    fun theDetailComposedAtThePressStaysThroughTheReleaseSoTheOpenComposesNoDetailText() = runBare {
        cards(this)
        mainClock.autoAdvance = false
        val present = mutableListOf<Int>()
        val runs = composedFrames(PRESS_FRAMES + OPEN_FRAMES, TOGGLE_FRAME_MS) { frame ->
            if (frame == 0) onNodeWithText(NAME).performTouchInput { down(center) }
            if (frame == PRESS_FRAMES) onNodeWithText(NAME).performTouchInput { up() }
            if (frame > WARMED_BY_FRAME) present += onAllNodesWithText(DETAIL_TEXT).fetchSemanticsNodes().size
        }
        assertTrue(present.all { it == 1 }, "the detail text left the composition between the press and the end of the open: $present")
        assertEquals(emptyList(), runs.framesComposing("CardGrid", afterFrame = PRESS_FRAMES + 1), "the detail grid composed again after the release")
    }

    @Test
    fun aFingerRestingOnACardNeverBuildsItsWholeDetailInOneFrame() = runBare {
        cards(this)
        mainClock.autoAdvance = false
        val runs = composedFrames(PRESS_FRAMES, TOGGLE_FRAME_MS) { frame ->
            if (frame == 0) onNodeWithText(NAME).performTouchInput { down(center) }
        }
        val tiles = runs.framesComposing("GridTile").map { runs.count("GridTile", it) }
        assertTrue(tiles.size > 1, "all tiles of the detail were composed in one frame of the press: $tiles")
    }

    @Test
    fun aCardLetGoBeforeItsDetailIsBuiltOpensWithEveryTileInPlace() = runBare {
        cards(this)
        mainClock.autoAdvance = false
        fun height() = onNodeWithText(NAME).fetchSemanticsNode().size.height
        val rest = height()
        val shown = mutableListOf<Pair<Int, Int>>()
        composedFrames(QUICK_PRESS_FRAMES + OPEN_FRAMES, TOGGLE_FRAME_MS) { frame ->
            if (frame == 0) onNodeWithText(NAME).performTouchInput { down(center) }
            if (frame == QUICK_PRESS_FRAMES) onNodeWithText(NAME).performTouchInput { up() }
            shown += height() - rest to onAllNodesWithText(DETAIL_TEXT, useUnmergedTree = true).fetchSemanticsNodes().size
        }
        assertTrue(shown.any { it.first > 0 }, "the card did not open: $shown")
        assertTrue(shown.filter { it.first > 0 }.all { it.second == 1 }, "the card grew before its detail was built: $shown")
    }

    @Test
    fun theDetailIsPlacedWhileTheCardIsStillPressedSoItsFirstDrawIsNotInTheFirstFrameOfTheOpen() = runBare {
        cards(this)
        mainClock.autoAdvance = false
        val placed = mutableListOf<Boolean>()
        composedFrames(PRESS_FRAMES, TOGGLE_FRAME_MS) { frame ->
            if (frame == 0) onNodeWithText(NAME).performTouchInput { down(center) }
            if (frame > WARMED_BY_FRAME) placed += onAllNodesWithText(DETAIL_TEXT, useUnmergedTree = true).fetchSemanticsNodes().single().layoutInfo.isPlaced
        }
        assertTrue(placed.isNotEmpty() && placed.all { it }, "the detail was not placed in the frames of the press: $placed")
    }

    @Test
    fun theTapThatCollapsesTheCardComposesTheCardOnceAndNoTile() = runBare {
        cards(this, fetched = true)
        onNodeWithText(NAME).performClick()
        waitForIdle()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(2 * OPEN_FRAMES * TOGGLE_FRAME_MS)
        val runs = composedFrames(PRESS_FRAMES, TOGGLE_FRAME_MS) { frame -> if (frame == 0) onNodeWithText(NAME).performClick() }
        assertEquals(1, runs.count("PersonCard", 0), "the card did not recompose once in the tap frame")
        assertEquals(emptyList(), runs.framesComposing("PersonCard", afterFrame = 0), "the card recomposed after the tap frame")
        assertEquals(emptyList(), runs.framesComposing("CardGrid", afterFrame = -1), "a tile grid composed in the collapse")
    }

    @Test
    fun theCardRecomposesInAtMostTwoFramesOfTheOpenMove() = runBare {
        cards(this, fetched = true)
        mainClock.autoAdvance = false
        val runs = composedFrames(PRESS_FRAMES + OPEN_FRAMES, TOGGLE_FRAME_MS) { frame ->
            if (frame == 0) onNodeWithText(NAME).performTouchInput { down(center) }
            if (frame == PRESS_FRAMES) onNodeWithText(NAME).performTouchInput { up() }
        }
        val composing = runs.framesComposing("PersonCard", afterFrame = PRESS_FRAMES + 1)
        assertTrue(composing.size <= MOVE_RECOMPOSITIONS, "PersonCard composed in frames $composing of the open move")
    }

    @Test
    fun aDragThatCrossesTheSlopOnItsFirstMoveComposesNoDetailGrid() = runBare {
        cards(this)
        mainClock.autoAdvance = false
        val runs = composedFrames(PRESS_FRAMES, TOGGLE_FRAME_MS) { frame ->
            if (frame == 0) onNodeWithText(NAME).performTouchInput { down(center) }
            if (frame == 1) onNodeWithText(NAME).performTouchInput { moveBy(Offset(0f, -viewConfiguration.touchSlop * 3)) }
            if (frame == PRESS_FRAMES - 1) onNodeWithText(NAME).performTouchInput { up() }
        }
        assertEquals(emptyList(), runs.framesComposing("CardGrid", afterFrame = -1), "the detail grid composed for a drag")
        onNodeWithText(DETAIL_TEXT).assertDoesNotExist()
    }

    @Test
    fun aTapThatLiftsBeforeTheStillnessWindowStillOpensTheDetail() = runBare {
        cards(this)
        mainClock.autoAdvance = false
        onNodeWithText(NAME).performTouchInput { down(center) }
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS)
        onNodeWithText(NAME).performTouchInput { up() }
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 120)
        onNodeWithText(DETAIL_TEXT).assertIsDisplayed()
    }

    @Test
    fun aRestingExpandedCardWithStillTilesRequestsNoFrame() = runBare {
        cards(this)
        onNodeWithText(NAME).performClick()
        waitForIdle()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(2000)
        assertEquals(0, framesRequested(5000))
    }

    @Test
    fun aRestingExpandedCardRequestsNoFrameAfterItsMovingTilesFinish() = runBare {
        mainClock.autoAdvance = false
        cards(this, tileMotion = true, fetched = true, sky = false)
        onNodeWithText(NAME).performClick()
        mainClock.advanceTimeBy(30_000)
        assertEquals(0, framesRequested(5000))
    }

    @Test
    fun aPhotoStillFetchingKeepsItsSpinnerRunningPastTheMovingTilesLimit() = runBare {
        mainClock.autoAdvance = false
        cards(this, tileMotion = true)
        onNodeWithText(NAME).performClick()
        mainClock.advanceTimeBy(30_000)
        assertTrue(framesRequested(1000) > 0, "the fetch spinner of a photo without a file stopped")
    }

    @Test
    fun aTapDuringTheOpeningTurnsTheDetailBackAndItEndsClosed() = runBare {
        cards(this)
        mainClock.autoAdvance = false
        onNodeWithText(NAME).performClick()
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 6)
        onNodeWithText(DETAIL_TEXT).assertIsDisplayed()
        onNodeWithText(NAME).performClick()
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 120)
        onNodeWithText(DETAIL_TEXT).assertDoesNotExist()
        assertNull(actions.last())
    }

    @Test
    fun aDetailPostOpenedFromThePillLeavesTheCardFoldedBehindTheViewer() = runBare {
        cards(this, MemorySeenMedia(), fetched = true, only = Sample.nora)
        mainClock.autoAdvance = false
        val pill = onNodeWithText(PILL_TEXT)
        val cardId = checkNotNull(pill.fetchSemanticsNode().parent).id
        val card = onNode(SemanticsMatcher("card $cardId") { it.id == cardId })
        val closed = card.getUnclippedBoundsInRoot().rectHeight
        pill.performSemanticsAction(SemanticsActions.OnClick)
        val heights = List(PILL_OPEN_FRAMES) {
            mainClock.advanceTimeBy(TOGGLE_FRAME_MS)
            card.getUnclippedBoundsInRoot().rectHeight
        }
        mainClock.autoAdvance = true
        awaitViewerOpen()
        assertTrue(heights.all { it == closed }, "the card was $closed tall and went through $heights while the viewer opened")
    }

    @Test
    fun theFreshPillOfACardWithOnlyItsTopRowDrawsNoExpandArrow() = runBare {
        cards(this, MemorySeenMedia(), only = Sample.maya, inRoom = Sample.weekend)
        onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).assertExists()
        onNodeWithTag(FRESH_ARROW_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun theFreshPillOfACardWithADetailDrawsTheExpandArrow() = runBare {
        cards(this, MemorySeenMedia(), only = Sample.nora)
        onNodeWithTag(FRESH_ARROW_TAG, useUnmergedTree = true).assertExists()
    }

    @Test
    fun theFreshPillHasTheSameRoomAboveItAsBelowIt() = runBare {
        cards(this, MemorySeenMedia())
        val pill = onAllNodesWithText(PILL_TEXT).onFirst().fetchSemanticsNode()
        val card = generateSequence(pill) { it.parent }.first { node -> node.size.height > pill.size.height * 4 }
        val rows = onAllNodesWithTag(CARD_ROW_TAG, useUnmergedTree = true).fetchSemanticsNodes()
        val row = rows
            .filter { it.boundsInRoot.bottom <= pill.boundsInRoot.top && it.boundsInRoot.top >= card.boundsInRoot.top }
            .maxBy { it.boundsInRoot.bottom }
        val above = pill.boundsInRoot.top - row.boundsInRoot.bottom
        val below = card.boundsInRoot.bottom - pill.boundsInRoot.bottom
        assertTrue(abs(above - below) <= 1f, "the pill has $above px above and $below px below")
    }

    @Test
    fun theFreshPillFadesIntoTheNeutralPillWhenItsLastFreshItemIsSeenWithBothDrawn() = runBare {
        val seen = SeeAll()
        cards(this, seen)
        mainClock.autoAdvance = false
        val pills = onAllNodesWithText(PILL_TEXT)
        val before = pills.fetchSemanticsNodes().size
        assertTrue(before > 0, "the sample has no card with a fresh pill")
        seen.seeAll()
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS)
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS)
        assertEquals(before, pills.fetchSemanticsNodes().size, "the pill was cut when its items were seen")
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 120)
        assertEquals(0, pills.fetchSemanticsNodes().size)
        assertTrue(onAllNodesWithText("Photo and clip").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun theFreshPillKeepsItsThumbsWhenItsPhotosAreSeenAndOnlyTheClipKeepsItFresh() = runBare {
        val model = SampleAgent(DemoClock()).model.value
        val photos = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.maya }.card.posts.mapNotNull { it.seriesItem(null) }.filterIsInstance<SeriesItem.Shot>()
        val seen = MemorySeenMedia()
        cards(this, seen, only = Sample.maya)
        mainClock.autoAdvance = false
        val thumbs = onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true)
        val before = thumbs.fetchSemanticsNodes().size
        onNodeWithText(PILL_TEXT, useUnmergedTree = true).assertExists()
        runBlocking { seen.update { it + photos.associate { photo -> photo.id to photo.expiresAt } } }
        repeat(OPEN_FRAMES * 2) { mainClock.advanceTimeBy(TOGGLE_FRAME_MS) }
        assertEquals(before, thumbs.fetchSemanticsNodes().size, "seeing the photos changed the thumbs of the pill")
        onNodeWithText(PILL_TEXT, useUnmergedTree = true).assertExists()
    }

    @Test
    fun aPhotoNotDownloadedYetIsNotABlankSpotInTheFreshPill() = runBare {
        cards(this, only = Sample.ilya)
        val image = onRoot().captureToImage().toPixelMap()
        val thumb = newestThumbCentre()
        val marked = image.countIn(thumb) { it != image[thumb.left, thumb.top] }
        assertTrue(marked > 0, "the thumb of an unfetched photo is one flat colour")
    }

    private suspend fun SampleAgent.postOwn(kind: Kind, path: String) {
        post(LocalFile(path), kind, setOf(Sample.friends), 1.hours, notify = false)
    }

    @Test
    fun thePillCountsEveryPostNotOnlyTheThumbsItShows() = runBare {
        cards(this, MemorySeenMedia()) { repeat(2) { postOwn(Kind.KIND_PHOTO, "more-$it.jpg") } }
        onNodeWithText("4 photos", useUnmergedTree = true).assertExists()
    }

    @Test
    fun theOwnCardShowsItsLiveClipThatHasNoTileInTheRow() = runBare {
        cards(this, MemorySeenMedia()) { postOwn(Kind.KIND_CLIP, "clip.mp4") }
        onNodeWithText("Photo and clip", useUnmergedTree = true).assertExists()
    }

    @Test
    fun aTapOnTheOwnCardPillOpensTheViewerOnTheNewestOwnPost() = runBare {
        cards(this, MemorySeenMedia(), fetched = true, only = Sample.me, inRoom = Sample.weekend)
        onNodeWithText("2 photos").performClick()
        awaitViewerOpen()
        assertEquals(1, mediaScreen?.opened?.single()?.screenPager?.settledPage)
    }

    @Test
    fun theNeutralPillLetsASeenPostBeRewatched() = runBare {
        val seen = MemorySeenMedia()
        cards(this, seen, fetched = true, only = Sample.ilya)
        onNodeWithText("New photo").performClick()
        waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { seen.expiries.value.size == 1 }
        swipeTheViewedMedia(toLeft = true)
        waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { seen.expiries.value.size == 2 }
        back.back()
        waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { mediaScreen?.opened?.isEmpty() == true }
        onNodeWithText("2 photos").assertIsDisplayed().performClick()
        awaitViewerOpen()
        assertEquals(0, mediaScreen?.opened?.single()?.screenPager?.settledPage, "rewatch starts on the first post")
        assertEquals(2, seen.expiries.value.size)
    }

    @Test
    fun aTapOnThePillOpensTheFirstPostThoughItIsSeen() = runBare {
        val posts = ilyaPosts()
        cards(this, MemorySeenMedia(mapOf(posts.first().id to posts.first().expiresAt)), fetched = true, only = Sample.ilya)
        onNodeWithText("New photo").performTouchInput { click() }
        awaitViewerOpen()
        assertEquals(0, mediaScreen?.opened?.single()?.screenPager?.settledPage)
    }

    @Test
    fun aTapOnAPillThumbnailOpensThatPost() = runBare {
        val posts = ilyaPosts()
        val seen = MemorySeenMedia()
        cards(this, seen, fetched = true, only = Sample.ilya)
        pillThumbs()[1].performTouchInput { click() }
        awaitViewerOpen()
        assertEquals(1, mediaScreen?.opened?.single()?.screenPager?.settledPage)
        assertEquals(setOf(posts[1].id), seen.expiries.value.keys)
    }

    private fun ilyaPosts() = checkNotNull(roomUi(SampleAgent(DemoClock()).model.value, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
        .single { it.account == Sample.ilya }.card.posts.mapNotNull { it.seriesItem(null) }.sortedWith(SeriesOrder)

    @Test
    fun aViewerOpenedFromThePillLandsOnThePictureOfTheThumbItWasPagedTo() = runBare {
        val model = SampleAgent(DemoClock()).model.value
        val posts = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.ilya }.card.posts.mapNotNull { it.seriesItem(null) }
        val flights = mutableListOf<List<Rect>>()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) flights += samples.drawn.take(samples.size).filterNotNull()
        }
        try {
            cards(this, MemorySeenMedia(posts.associate { it.id to it.expiresAt }), fetched = true, only = Sample.ilya)
            openAndClose(page = 1, paged = {})
            openAndClose(page = 0, paged = { swipeTheViewedMedia(toLeft = false) })
        } finally {
            FrameMarks.motionLog = null
        }
        val ends = flights.filter { it.isNotEmpty() }.map { it.last() }
        assertEquals(4, ends.size, "two opens and two closes, flights ending at $ends")
        val (newest, oldest) = ends[1] to ends[3]
        val picture = with(density) { (ThumbSize - ThumbRing.roundToPx().toDp() * 2).toPx() }
        assertEquals(picture, newest.width, LANDING_SLACK_PX, "the newest photo lands on its thumb box $newest instead of the picture inside the ring")
        assertEquals(picture, oldest.width, LANDING_SLACK_PX, "the oldest photo lands on its thumb box $oldest instead of the picture inside the ring")
        val step = with(density) { (ThumbSize - ThumbOverlap).toPx() }
        assertEquals(newest.center.x - step, oldest.center.x, LANDING_SLACK_PX, "the oldest photo lands at $oldest, not left of the newest at $newest")
    }

    @Test
    fun aFreshPhotoClosedIntoThePillLandsOnItsThumbInsteadOfAGapItLeftWhenSeen() = runBare {
        cards(this, MemorySeenMedia(), fetched = true, only = Sample.ilya)
        val before = onNodeWithText(FRESH_PHOTO_TEXT).getUnclippedBoundsInRoot()
        onNodeWithText(FRESH_PHOTO_TEXT).performClick()
        awaitViewerOpen()
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        mainClock.autoAdvance = false
        back.back()
        mainClock.advanceTimeUntil(FETCH_TIMEOUT_MS) { mediaScreen?.opened?.isEmpty() == true }
        val landed = onNodeWithText(FRESH_PHOTO_TEXT).getUnclippedBoundsInRoot()
        mainClock.autoAdvance = true
        assertEquals(
            before.left.value,
            landed.left.value,
            1f,
            "the pill moved from $before to $landed while the viewer was up, so its viewed thumb was gone before the photo landed",
        )
    }

    @Test
    fun aDetailPostOpenedFromThePillFliesOutOfItsThumbAndLandsBackOnIt() = runBare {
        opensFromThePillThumb(backAfterMs = LANDING_SETTLE_MS)
    }

    @Test
    fun aBackMidFlightFromThePillLandsBackOnItsThumb() = runBare {
        opensFromThePillThumb(backAfterMs = MID_FLIGHT_MS)
    }

    @Test
    fun aPillViewerSwipedWhileItOpensClosesByShrinkingTheFullWidthPhotoInsteadOfVanishing() {
        for (pagedAfterMs in PAGED_WHILE_OPENING_MS) runBare { closesAfterPagingWhileOpening(pagedAfterMs) }
    }

    private fun ComposeUiTest.closesAfterPagingWhileOpening(pagedAfterMs: Long) {
        val model = SampleAgent(DemoClock()).model.value
        val posts = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.ilya }.card.posts.mapNotNull { it.seriesItem(null) }
        val flights = mutableListOf<List<Rect>>()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) flights += samples.drawn.take(samples.size).filterNotNull()
        }
        try {
            cards(this, MemorySeenMedia(posts.associate { it.id to it.expiresAt }), fetched = true, only = Sample.ilya)
            openNewestThumb()
            mainClock.autoAdvance = false
            mainClock.advanceTimeUntil(FETCH_TIMEOUT_MS) { mediaScreen?.flying == true }
            mainClock.advanceTimeBy(pagedAfterMs)
            val flying = mediaScreen?.flying == true
            swipeTheViewedMedia(toLeft = false)
            mainClock.advanceTimeBy(LANDING_SETTLE_MS)
            assertEquals(
                if (flying) 1 else 0,
                mediaScreen?.opened?.single()?.screenPager?.settledPage,
                "a swipe ${pagedAfterMs}ms into the open (flying=$flying) paged wrongly",
            )
            back.back()
            mainClock.advanceTimeUntil(FETCH_TIMEOUT_MS) { mediaScreen?.opened?.isEmpty() == true }
            mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        } finally {
            mainClock.autoAdvance = true
            FrameMarks.motionLog = null
        }
        val grown = flights.filter { it.isNotEmpty() }
        val (open, close) = grown.first() to grown.last()
        val full = open.maxOf { it.width }
        val widths = grown.map { flight -> flight.map { it.width.toInt() } }
        assertTrue(
            grown.size == 2 && open.last().width >= full * CLOSE_STARTS_AT_SHARE,
            "paged ${pagedAfterMs}ms into the open the flights are $widths",
        )
        assertTrue(
            close.first().width >= full * CLOSE_STARTS_AT_SHARE,
            "paged ${pagedAfterMs}ms into the open the close starts at ${close.first()}, not at the full-size photo of width $full",
        )
    }

    @Test
    fun aPostSeenOutOfTheFreshPillAndPagedBackToLandsInThePillInsteadOfTheScreenCorner() = runBare {
        val flights = mutableListOf<List<Rect>>()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) flights += samples.drawn.take(samples.size).filterNotNull()
        }
        val pill = try {
            cards(this, MemorySeenMedia(), fetched = true, only = Sample.maya)
            val node = onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true)
            val bounds = node.getUnclippedBoundsInRoot()
            fun openPill() {
                node.performClick()
                awaitViewerOpen()
                mainClock.advanceTimeBy(LANDING_SETTLE_MS)
            }
            fun close() {
                back.back()
                waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { mediaScreen?.opened?.isEmpty() == true }
                mainClock.advanceTimeBy(LANDING_SETTLE_MS)
            }
            openPill()
            close()
            openPill()
            swipeTheViewedMedia(toLeft = false)
            mainClock.advanceTimeBy(LANDING_SETTLE_MS)
            assertEquals(0, mediaScreen?.opened?.single()?.screenPager?.settledPage, "the viewer was not paged to the seen post")
            close()
            with(density) { Rect(bounds.left.toPx(), bounds.top.toPx(), bounds.right.toPx(), bounds.bottom.toPx()) }
        } finally {
            FrameMarks.motionLog = null
        }
        val landed = flights.last { it.isNotEmpty() }.last()
        val thumb = with(density) { ThumbSize.toPx() }
        assertTrue(landed.width <= thumb && pill.contains(landed.center), "the close lands at $landed, not on a thumb of the pill $pill")
    }

    // The test player decodes no clip, so the clip's flight draws nothing and only its thumb can show the post.
    // Sample files share one path per JVM, so the test keeps its stills apart from what another test decoded for it.
    @Test
    fun aPostFlyingOutOfThePillLeavesItsThumbEmptyInsteadOfShowingItTwice() = runComposeUiTest {
        val model = SampleAgent(DemoClock()).model.value
        val posts = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.maya }.card.posts.mapNotNull { it.seriesItem(null) }
        cards(this, MemorySeenMedia(posts.associate { it.id to it.expiresAt }), fetched = true, only = Sample.maya, stills = ClipStills())
        val thumb = newestThumbCentre()
        waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { !onRoot().captureToImage().toPixelMap().flatIn(thumb) }
        mainClock.autoAdvance = false
        openNewestThumb()
        mainClock.advanceTimeUntil(FETCH_TIMEOUT_MS) { mediaScreen?.flying == true }
        val frames = buildList {
            while (mediaScreen?.flying == true) {
                mainClock.advanceTimeByFrame()
                add(onRoot().captureToImage().toPixelMap())
            }
        }
        mainClock.autoAdvance = true
        val drawn = frames.indices.filter { !frames[it].flatIn(thumb) }
        assertEquals(emptyList(), drawn, "frames $drawn of ${frames.size} of the open flight still draw the post or its play glyph in its pill thumb")
    }

    @Test
    fun aPostFlyingOutOfThePillLeavesItsThumbEmptyAfterAnEarlierTestDecodedItsClip() {
        PersonCardToggleTest().aClipClosedIntoThePillShowsTheFrameItWasLeftOnFromTheLandingWithoutAFrameOfItsFirstFrameStill()
        PersonCardToggleTest().aPostFlyingOutOfThePillLeavesItsThumbEmptyInsteadOfShowingItTwice()
    }

    // A phone decodes the viewer's still in about 270 ms, past most of the flight, so every decode after the pill's is held.
    @Test
    fun aClipOpenedFromThePillFliesSharpInsteadOfAsItsThumbBlownUp() = runComposeUiTest {
        val model = SampleAgent(DemoClock()).model.value
        val posts = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.maya }.card.posts.mapNotNull { it.seriesItem(null) }
        val held = CountDownLatch(1)
        val holds = AtomicBoolean(false)
        val decoder = FakeClipDecoder(still = { _ ->
            if (holds.get()) held.await()
            lineOnGreen()
        })
        cards(this, MemorySeenMedia(posts.associate { it.id to it.expiresAt }), fetched = true, only = Sample.maya, decoder = decoder, stills = ClipStills())
        mainClock.advanceTimeUntil(FETCH_TIMEOUT_MS) { showsStillGreen(onRoot().captureToImage().toPixelMap()) }
        holds.set(true)
        try {
            mainClock.autoAdvance = false
            openNewestThumb()
            mainClock.advanceTimeUntil(FETCH_TIMEOUT_MS) { mediaScreen?.flying == true }
            var last = onRoot().captureToImage().toPixelMap()
            while (mediaScreen?.flying == true) {
                mainClock.advanceTimeByFrame()
                last = onRoot().captureToImage().toPixelMap()
            }
            val sharp = (0 until last.height).any { y ->
                (SHARP_EDGE until last.width - SHARP_EDGE).any { x ->
                    last[x, y].green < LINE_DARK && isStillGreen(last[x - SHARP_EDGE, y]) && isStillGreen(last[x + SHARP_EDGE, y])
                }
            }
            assertTrue(sharp, "the last frame of the open flight draws the clip's line blurred, as the pill thumb's still scaled up")
        } finally {
            held.countDown()
            mainClock.autoAdvance = true
        }
    }

    private fun showsStillGreen(frame: PixelMap) = frame.countIn(IntRect(0, 0, frame.width, frame.height), ::isStillGreen) > 0

    private fun isStillGreen(pixel: Color) = pixel.green > STILL_GREEN && pixel.red < LINE_DARK && pixel.blue < LINE_DARK

    private fun lineOnGreen() = ImageBitmap(LINE_STILL_SIDE, LINE_STILL_SIDE).apply {
        val canvas = Canvas(this)
        canvas.drawRect(0f, 0f, LINE_STILL_SIDE.toFloat(), LINE_STILL_SIDE.toFloat(), Paint().apply { color = Color.Green })
        val middle = LINE_STILL_SIDE / 2f
        canvas.drawRect(middle - LINE_WIDTH, 0f, middle + LINE_WIDTH, LINE_STILL_SIDE.toFloat(), Paint().apply { color = Color.Black })
    }

    @Test
    fun aClipClosedIntoThePillShowsTheFrameItWasLeftOnFromTheLandingWithoutAFrameOfItsFirstFrameStill() = runComposeUiTest {
        val model = SampleAgent(DemoClock()).model.value
        val posts = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.maya }.card.posts.mapNotNull { it.seriesItem(null) }
        val decoder = FakeClipDecoder(
            still = { solid(Color.Green) },
            frame = { solid(Color.Red) },
            playhead = 5.seconds,
            length = 10.seconds,
            mutedShows = true,
        )
        cards(this, MemorySeenMedia(posts.associate { it.id to it.expiresAt }), fetched = true, only = Sample.maya, decoder = decoder)
        val thumb = newestThumbCentre()
        openNewestThumb()
        mainClock.advanceTimeUntil(FETCH_TIMEOUT_MS) { mediaScreen?.opened?.singleOrNull()?.phase is ViewerPhase.Open && decoder.plays.get() > 0 }
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        mainClock.autoAdvance = false
        back.back()
        val frames = List(CLOSE_FRAMES) {
            mainClock.advanceTimeByFrame()
            onRoot().captureToImage().toPixelMap()
        }
        mainClock.autoAdvance = true
        val firstStill = frames.indices.filter { frames[it].countIn(thumb) { pixel -> pixel.green > 0.8f && pixel.red < 0.2f } > 0 }
        assertEquals(emptyList(), firstStill, "close frames $firstStill show the clip's first-frame still in its thumb instead of the frame it was left on")
        assertTrue(frames.last().countIn(thumb) { it.red > 0.8f && it.green < 0.2f } > 0, "the landed thumb does not show the frame the clip was left on")
    }

    @Test
    fun aClipClosedIntoThePillFadesItsPlayGlyphInOverTheFrameItWasLeftOnInsteadOfPoppingItOverItsFirstFrame() = runComposeUiTest {
        val model = SampleAgent(DemoClock()).model.value
        val posts = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.maya }.card.posts.mapNotNull { it.seriesItem(null) }
        val decoder = FakeClipDecoder(
            still = { solid(Color.Green) },
            frame = { solid(Color.Red) },
            playhead = 5.seconds,
            length = 10.seconds,
            mutedShows = true,
        )
        cards(this, MemorySeenMedia(posts.associate { it.id to it.expiresAt }), fetched = true, only = Sample.maya, decoder = decoder)
        val thumb = newestThumbCentre()
        openNewestThumb()
        mainClock.advanceTimeUntil(FETCH_TIMEOUT_MS) { mediaScreen?.opened?.singleOrNull()?.phase is ViewerPhase.Open && decoder.plays.get() > 0 }
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        mainClock.autoAdvance = false
        back.back()
        val frames = List(CLOSE_FRAMES) {
            mainClock.advanceTimeByFrame()
            onRoot().captureToImage().toPixelMap()
        }
        mainClock.autoAdvance = true
        val firstFrame = frames.indices.filter { frames[it].countIn(thumb) { pixel -> pixel.green > 0.8f && pixel.red < 0.2f } > 0 }
        assertEquals(emptyList(), firstFrame, "close frames $firstFrame show the clip's first frame in its thumb instead of the frame it was left on")
        val glyph = frames.map { it.whiteShareIn(thumb) }
        assertTrue(glyph.last() > 0f, "the landed clip thumb draws no play glyph")
        assertEquals(null, popProblem("pill play glyph", glyph))
    }

    @Test
    fun aPhotoClosedIntoThePillHandsOverToItsThumbWithoutAJumpInShade() = runComposeUiTest {
        val model = SampleAgent(DemoClock()).model.value
        val posts = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.ilya }.card.posts.mapNotNull { it.seriesItem(null) }
        val flights = mutableListOf<List<Rect>>()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) flights += samples.drawn.take(samples.size).filterNotNull()
        }
        val shades = try {
            cards(this, MemorySeenMedia(posts.associate { it.id to it.expiresAt }), fetched = true, only = Sample.ilya)
            val thumb = newestThumbCentre()
            onNodeWithText("2 photos").performClick()
            awaitViewerOpen()
            mainClock.advanceTimeBy(LANDING_SETTLE_MS)
            mainClock.autoAdvance = false
            back.back()
            val shades = List(CLOSE_FRAMES) {
                mainClock.advanceTimeByFrame()
                onRoot().captureToImage().toPixelMap().meanIn(thumb)
            }
            mainClock.autoAdvance = true
            shades
        } finally {
            FrameMarks.motionLog = null
        }
        val landed = flights.last().last()
        val picture = with(density) { (ThumbSize - ThumbRing.roundToPx().toDp() * 2).toPx() }
        assertEquals(picture, landed.width, LANDING_SLACK_PX, "the close flight ends ${landed.width} px wide, so the $picture px thumb snaps in after it")
        val steps = shades.zipWithNext { a, b -> maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) }
        val landingJumps = steps.withIndex().drop(CLOSE_TAIL_FROM).filter { it.value > SHADE_STEP }
        assertEquals(emptyList(), landingJumps.map { it.index }, "the thumb jumps in shade at close frames $landingJumps")
    }

    private fun PixelMap.meanIn(area: IntRect): Color {
        val pixels = (area.left until area.right).flatMap { x -> (area.top until area.bottom).map { y -> this[x, y] } }
        return Color(pixels.map { it.red }.average().toFloat(), pixels.map { it.green }.average().toFloat(), pixels.map { it.blue }.average().toFloat())
    }

    private fun PixelMap.countIn(area: IntRect, matches: (Color) -> Boolean) =
        (area.left until area.right).sumOf { x -> (area.top until area.bottom).count { y -> matches(this[x, y]) } }

    private fun PixelMap.whiteShareIn(area: IntRect) =
        countIn(area) { it.red > 0.95f && it.green > 0.95f && it.blue > 0.95f }.toFloat() / (area.width * area.height)

    private fun solid(color: Color) = ImageBitmap(8, 8).apply { Canvas(this).drawRect(0f, 0f, 8f, 8f, Paint().apply { this.color = color }) }

    private fun ComposeUiTest.newestThumbCentre(): IntRect {
        val bounds = pillThumbs().last().getUnclippedBoundsInRoot()
        return with(density) {
            val quarter = (bounds.right - bounds.left) / 4
            val inner = bounds.copy(left = bounds.left + quarter, top = bounds.top + quarter, right = bounds.right - quarter, bottom = bounds.bottom - quarter)
            IntRect(inner.left.roundToPx(), inner.top.roundToPx(), inner.right.roundToPx(), inner.bottom.roundToPx())
        }
    }

    private class PillFrame(val drawn: List<Boolean>, val bounds: List<Rect>) {
        val stack get() = bounds.map { it.translate(-bounds.first().topLeft) }
    }

    private fun ComposeUiTest.pillLook(): PillFrame {
        val image = onRoot().captureToImage().toPixelMap()
        val nodes = onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().sortedBy { it.boundsInRoot.left }
        val drawn = nodes.map { node ->
            val inner = node.boundsInRoot.deflate(node.boundsInRoot.width / 3)
            !image.flatIn(IntRect(inner.left.roundToInt(), inner.top.roundToInt(), inner.right.roundToInt(), inner.bottom.roundToInt()))
        }
        return PillFrame(drawn, nodes.map { it.boundsInRoot })
    }

    @Test
    fun thePillBehindAViewerThatPagesLeavesEmptyTheThumbOfThePageShownAndKeepsTheOthersStacked() = runComposeUiTest {
        cards(this, MemorySeenMedia(), fetched = true, only = Sample.ilya)
        onNodeWithText(FRESH_PHOTO_TEXT).performClick()
        awaitViewerOpen()
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        val looks = mutableListOf(pillLook())
        for (toLeft in listOf(true, false)) {
            mainClock.autoAdvance = true
            swipeTheViewedMedia(toLeft)
            mainClock.autoAdvance = false
            repeat(PAGING_FRAMES) {
                mainClock.advanceTimeByFrame()
                looks += pillLook()
            }
        }
        mainClock.autoAdvance = true
        assertEquals(0, mediaScreen?.opened?.single()?.screenPager?.settledPage, "the viewer was not paged back")
        assertEquals(1, looks.first().drawn.count { !it }, "the pill thumb of the opened post is not the one left empty: ${looks.first().drawn}")
        val empty = looks.map { look -> look.drawn.indexOfFirst { !it } }
        val owners = empty.filter { it >= 0 }.fold(emptyList<Int>()) { runs, at -> if (runs.lastOrNull() == at) runs else runs + at }
        assertEquals(listOf(0, 1, 0), owners, "the empty thumb does not follow the page shown, per frame: $empty")
        val shared = looks.indices.filter { looks[it].drawn.count { drawn -> !drawn } != 1 }
        assertEquals(emptyList(), shared, "frames where the viewer is not hosted by exactly one pill thumb, so the post is drawn twice or in none")
        val restacked = looks.indices.filter { looks[it].stack != looks.first().stack }
        assertEquals(emptyList(), restacked, "frames where the pill thumbs are stacked differently than at the open")
    }

    @Test
    fun thePillKeepsItsThumbsAndTheirOrderAcrossOpenPageCloseAndSeen() = runComposeUiTest {
        val seen = MemorySeenMedia()
        cards(this, seen, fetched = true, only = Sample.ilya)
        val unseen = pillLook()
        assertEquals(2, unseen.bounds.size)
        onNodeWithText(FRESH_PHOTO_TEXT).performClick()
        awaitViewerOpen()
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        swipeTheViewedMedia(toLeft = true)
        waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { seen.expiries.value.size == 2 }
        mainClock.autoAdvance = false
        val looks = mutableListOf(pillLook())
        back.back()
        repeat(CLOSE_FRAMES) {
            mainClock.advanceTimeByFrame()
            looks += pillLook()
        }
        mainClock.autoAdvance = true
        waitForIdle()
        looks += pillLook()
        onNodeWithText("2 photos").assertExists()
        assertEquals(
            emptyList(),
            looks.indices.filter {
                looks[it].stack != unseen.stack
            },
            "frames where the thumbs of the pill differ from those before the open",
        )
        assertTrue(looks.last().drawn.all { it }, "the thumbs after the close: ${looks.last().drawn}")
    }

    private fun ComposeUiTest.awaitViewerOpen() {
        var frames = 0
        while (mediaScreen?.opened?.singleOrNull()?.phase !is ViewerPhase.Open) {
            check(++frames <= VIEWER_OPEN_FRAMES) { "the viewer did not open in $VIEWER_OPEN_FRAMES frames" }
            waitForIdle()
            mainClock.advanceTimeByFrame()
        }
    }

    private var flown = emptyList<Rect>()

    private fun logFlights() {
        flown = emptyList()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) flown = samples.drawn.take(samples.size).filterNotNull()
        }
    }

    @AfterTest
    fun flightLogOff() {
        FrameMarks.motionLog = null
    }

    private class CloseFrame(val image: PixelMap, val flight: Rect?)

    private fun ComposeUiTest.recordFrames(frames: Int, start: () -> Unit): List<CloseFrame> {
        mainClock.autoAdvance = false
        try {
            start()
            val taken = List(frames) {
                mainClock.advanceTimeByFrame()
                val moving = mediaScreen?.flying == true
                onRoot().captureToImage().toPixelMap() to moving
            }
            val first = taken.indexOfFirst { it.second }
            return taken.mapIndexed { at, (image, moving) -> CloseFrame(image, if (moving) flown.getOrNull(at - first) else null) }
        } finally {
            mainClock.autoAdvance = true
        }
    }

    private fun ComposeUiTest.thumbAreas(inset: Float = 4f): List<IntRect> =
        onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().sortedBy { it.boundsInRoot.left }.map { node ->
            val inner = node.boundsInRoot.deflate(node.boundsInRoot.width / inset)
            IntRect(inner.left.roundToInt(), inner.top.roundToInt(), inner.right.roundToInt(), inner.bottom.roundToInt())
        }

    private fun IntRect.toRect() = Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

    private fun ComposeUiTest.ilyaPillPagedToTheOtherPhoto(seen: Boolean): List<IntRect> {
        val model = SampleAgent(DemoClock()).model.value
        val posts = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.ilya }.card.posts.mapNotNull { it.seriesItem(null) }
        cards(this, MemorySeenMedia(if (seen) posts.associate { it.id to it.expiresAt } else emptyMap()), fetched = true, only = Sample.ilya)
        val areas = thumbAreas()
        if (seen) openNewestThumb() else onNodeWithText(FRESH_PHOTO_TEXT).performClick()
        awaitViewerOpen()
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        return areas
    }

    @Test
    fun theOpenedPillThumbKeepsItsPictureWhenTheViewerClosesOnAnotherPost() = runComposeUiTest {
        logFlights()
        val areas = ilyaPillPagedToTheOtherPhoto(seen = true)
        swipeTheViewedMedia(toLeft = false)
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        assertEquals(0, mediaScreen?.opened?.single()?.screenPager?.settledPage, "the viewer was not paged to the other post")
        val frames = recordFrames(CLOSE_FRAMES) { back.back() }
        val bare = frames.indices.filter { frames[it].image.flatIn(areas.last()) }
        assertEquals(emptyList(), bare, "close frames $bare draw the opened post's pill thumb bare while the viewer lands on another")
    }

    @Test
    fun aPillThumbIsDrawnAgainTheFrameItsPostHasLanded() = runComposeUiTest {
        logFlights()
        val areas = ilyaPillPagedToTheOtherPhoto(seen = true)
        swipeTheViewedMedia(toLeft = false)
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        val frames = recordFrames(CLOSE_FRAMES) { back.back() }
        val landed = frames.indexOfLast { it.flight != null }
        assertTrue(landed in 0 until frames.lastIndex, "the close flight never started or never ended: $landed")
        val bare = frames.indices.filter { it > landed && areas.any { area -> frames[it].image.flatIn(area) } }
        assertEquals(emptyList(), bare, "frames $bare after the landing at $landed leave a pill thumb bare")
    }

    @Test
    fun aPillTapKeepsTheThumbsStackedUntilTheFlightLeaves() = runComposeUiTest {
        logFlights()
        cards(this, MemorySeenMedia(), fetched = true, only = Sample.ilya)
        val bounds = onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().sortedBy { it.boundsInRoot.left }.map { it.boundsInRoot }
        val overlap = IntRect(bounds[1].left.roundToInt(), bounds[1].top.roundToInt() + 2, bounds[0].right.roundToInt(), bounds[1].bottom.roundToInt() - 2)
        assertTrue(overlap.width > 0, "the first two thumbs of the pill do not overlap: $bounds")
        fun PixelMap.ink() = (overlap.left until overlap.right).flatMap { x -> (overlap.top until overlap.bottom).map { y -> this[x, y].toArgb() } }
        val before = onRoot().captureToImage().toPixelMap().ink()
        val frames = recordFrames(PILL_OPEN_FRAMES) { onNodeWithText(FRESH_PHOTO_TEXT).performSemanticsAction(SemanticsActions.OnClick) }
        val takeoff = frames.indexOfFirst { it.flight != null }
        assertTrue(takeoff > 0, "no flight left the pill: $takeoff")
        val restacked = (0 until takeoff).filter { frames[it].image.ink() != before }
        assertEquals(emptyList(), restacked, "frames $restacked before the flight at $takeoff draw the overlap of the pill thumbs differently than at the tap")
    }

    @Test
    fun aClipOpenedFromThePillAndPagedToAPhotoLeavesItsGlyphOnTheClip() = runComposeUiTest {
        logFlights()
        val model = SampleAgent(DemoClock()).model.value
        val posts = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.maya }.card.posts.mapNotNull { it.seriesItem(null) }
        cards(this, MemorySeenMedia(posts.associate { it.id to it.expiresAt }), fetched = true, only = Sample.maya, stills = ClipStills())
        val areas = thumbAreas()
        fun PixelMap.glyph(area: IntRect) = (area.left until area.right).sumOf { x ->
            (area.top until area.bottom).count { y ->
                this[x, y].let { c ->
                    c.red >
                        0.95f &&
                        c.green > 0.95f &&
                        c.blue > 0.95f
                }
            }
        }
        val resting = onRoot().captureToImage().toPixelMap()
        val clip = areas.indices.maxBy { resting.glyph(areas[it]) }
        val photos = areas.indices.filter { it != clip }
        openNewestThumb()
        awaitViewerOpen()
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        val opened = checkNotNull(mediaScreen?.opened?.single()?.screenPager?.settledPage)
        swipeTheViewedMedia(toLeft = opened == 0)
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        val frames = recordFrames(CLOSE_FRAMES) { back.back() }
        val away = frames.indices.filter { at ->
            photos.any { photo ->
                frames[at].flight?.overlaps(areas[photo].toRect()) != true &&
                    frames[at].image.glyph(areas[photo]) > resting.glyph(areas[photo])
            }
        }
        assertEquals(emptyList(), away, "close frames $away draw the clip's play glyph on the photo thumb (clip thumb $clip, opened page $opened)")
    }

    @Test
    fun aPhotoClosedIntoThePillLandsAsAThumbSizedCircle() = runComposeUiTest {
        logFlights()
        val areas = ilyaPillPagedToTheOtherPhoto(seen = true)
        val frames = recordFrames(CLOSE_FRAMES) { back.back() }
        val landed = checkNotNull(frames.last { it.flight != null }.flight)
        val picture = with(density) { (ThumbSize - ThumbRing.roundToPx().toDp() * 2).toPx() }
        assertEquals(picture, landed.width, LANDING_SLACK_PX, "the close flight ends ${landed.width} px wide, not the $picture px of the thumb picture")
        assertEquals(landed.width, landed.height, LANDING_SLACK_PX, "the close flight ends $landed, which is not a circle's square")
        assertTrue(areas.last().toRect().inflate(LANDING_SLACK_PX).contains(landed.center), "the close lands at $landed, off the thumb ${areas.last()}")
    }

    @Test
    fun aPostClosedIntoThePillArrivesOnItsThumbInsteadOfCreepingTheLastStretch() = runComposeUiTest {
        logFlights()
        ilyaPillPagedToTheOtherPhoto(seen = true)
        val widths = recordFrames(CLOSE_FRAMES) { back.back() }.mapNotNull { it.flight?.width }
        val near = widths.indexOfFirst { it <= widths.last() * LANDING_NEAR }
        val tail = widths.lastIndex - near
        assertTrue(tail <= LANDING_TAIL_FRAMES, "the close flight takes $tail frames from twice the thumb to landing on it: ${widths.map { it.roundToInt() }}")
    }

    private class OpenFrame(val thumbs: List<Boolean>, val photoInk: Int, val scrim: Float, val box: Float)

    private companion object {
        var recordedOpenFrames: List<OpenFrame>? = null
    }

    private fun PixelMap.warmInk(): Int = (0 until width step 2).sumOf { x ->
        (0 until height step 2).count { y -> this[x, y].let { it.red > WARM_RED && it.red - it.blue > WARM_OVER_BLUE } }
    }

    private fun ComposeUiTest.openFramesFromThePill(): List<OpenFrame> = recordedOpenFrames ?: recordOpenFramesFromThePill().also { recordedOpenFrames = it }

    private fun ComposeUiTest.recordOpenFramesFromThePill(): List<OpenFrame> {
        cards(this, MemorySeenMedia(), fetched = true, only = Sample.ilya, wide = true, picture = warmStripes())
        val before = onRoot().captureToImage().toPixelMap().warmInk()
        mainClock.autoAdvance = false
        onNodeWithText(FRESH_PHOTO_TEXT).performSemanticsAction(SemanticsActions.OnClick)
        val frames = List(PILL_OPEN_FRAMES) {
            mainClock.advanceTimeByFrame()
            val pixels = onRoot().captureToImage().toPixelMap()
            val boxAt = pixels[pixels.width / 2, pixels.height * BOX_PROBE_HEIGHT / 100]
            OpenFrame(pillLook().drawn, pixels.warmInk() - before, pixels[pixels.width - 5, pixels.height - 5].alpha, boxAt.alpha)
        }
        mainClock.autoAdvance = true
        return frames
    }

    @Test
    fun theOpenFromThePillOnADesktopWindowNeverEmptiesTheThumbBeforeTheFlyingPhotoIsDrawn() = runSkikoComposeUiTest(Size(DESKTOP_WIDTH, DESKTOP_HEIGHT)) {
        val frames = openFramesFromThePill()
        val blank = frames.indices.filter { !frames[it].thumbs.first() && frames[it].photoInk < FLYING_PHOTO_MIN_INK }
        assertEquals(emptyList(), blank, "frames where the opened thumb is empty and no photo is flying: ${blank.map { frames[it].photoInk }}")
        val emptied = frames.indexOfFirst { !it.thumbs.first() }
        val refilled = frames.indices.filter { it > emptied && frames[it].thumbs.first() }
        assertEquals(emptyList(), refilled, "frames where the opened thumb is drawn again after it emptied for the flight")
    }

    @Test
    fun theLightboxBoxOfAnOpenFromThePillFadesInWithoutAStep() = runSkikoComposeUiTest(Size(DESKTOP_WIDTH, DESKTOP_HEIGHT)) {
        val frames = openFramesFromThePill()
        val box = frames.map { (it.box - it.scrim) / (1f - it.scrim) }
        val steps = box.zipWithNext { a, b -> b - a }
        assertTrue(steps.all { it >= -BOX_NOISE }, "the box fades back during the open: $box")
        assertTrue(steps.max() <= MAX_BOX_STEP, "the box steps in by ${steps.max()} between two frames: $box")
        val scrim = frames.map { it.scrim }
        assertTrue(scrim.zipWithNext().all { (a, b) -> b >= a }, "the scrim fades back during the open: $scrim")
    }

    @Test
    fun aPillOpenPagedToTheSecondPhotoClosesIntoTheSecondThumbWithBothThumbsDrawnAfterwards() = runSkikoComposeUiTest(Size(DESKTOP_WIDTH, DESKTOP_HEIGHT)) {
        val flights = mutableListOf<List<Rect>>()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) flights += samples.drawn.take(samples.size).filterNotNull()
        }
        try {
            cards(this, MemorySeenMedia(), fetched = true, only = Sample.ilya, wide = true)
            val thumbs = onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.left }
            onNodeWithText(FRESH_PHOTO_TEXT).performClick()
            awaitViewerOpen()
            mainClock.advanceTimeBy(LANDING_SETTLE_MS)
            swipeTheViewedMedia(toLeft = true)
            mainClock.advanceTimeBy(LANDING_SETTLE_MS)
            assertEquals(1, mediaScreen?.opened?.single()?.screenPager?.settledPage, "the viewer was not paged to the second photo")
            flights.clear()
            back.back()
            waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { mediaScreen?.opened?.isEmpty() == true }
            mainClock.advanceTimeBy(LANDING_SETTLE_MS)
            val landing = flights.filter { it.isNotEmpty() }.last().last()
            assertTrue(thumbs[1].inflate(PILL_LANDING_SLACK).contains(landing.center), "the close lands at $landing, not on the second thumb ${thumbs[1]}")
            assertEquals(listOf(true, true), pillLook().drawn, "the pill thumbs after the close")
        } finally {
            FrameMarks.motionLog = null
        }
    }

    // The white play glyph rides the flight, so a pixel lifted evenly towards white over the empty slot still counts as empty.
    private fun PixelMap.flatIn(area: IntRect): Boolean {
        val empty = this[area.left, area.top]
        return (area.left until area.right).all { x ->
            (area.top until area.bottom).all { y ->
                val pixel = this[x, y]
                val lift = listOf(pixel.red - empty.red, pixel.green - empty.green, pixel.blue - empty.blue)
                lift.all { it > -COLOR_SLACK } && lift.max() - lift.min() < COLOR_SLACK
            }
        }
    }

    private fun ComposeUiTest.opensFromThePillThumb(backAfterMs: Long) {
        val flights = mutableListOf<List<Rect>>()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) flights += samples.drawn.take(samples.size).filterNotNull()
        }
        val pill = try {
            cards(this, MemorySeenMedia(), fetched = true, only = Sample.nora)
            val bounds = onNodeWithText(PILL_TEXT).getUnclippedBoundsInRoot()
            val pill = with(density) { Rect(bounds.left.toPx(), bounds.top.toPx(), bounds.right.toPx(), bounds.bottom.toPx()) }
            mainClock.autoAdvance = false
            onNodeWithText(PILL_TEXT).performSemanticsAction(SemanticsActions.OnClick)
            mainClock.advanceTimeUntil(FETCH_TIMEOUT_MS) { mediaScreen?.flying == true }
            mainClock.advanceTimeBy(backAfterMs)
            mainClock.autoAdvance = true
            back.back()
            waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { mediaScreen?.opened?.isEmpty() == true }
            mainClock.advanceTimeBy(LANDING_SETTLE_MS)
            pill
        } finally {
            FrameMarks.motionLog = null
        }
        val (open, close) = flights.filter { it.isNotEmpty() }.let { it.first() to it.last() }
        val thumb = with(density) { ThumbSize.toPx() }
        assertTrue(open.first().width <= thumb && pill.contains(open.first().center), "the flight starts at ${open.first()}, not on a thumb of the pill $pill")
        assertTrue(close.last().width <= thumb && pill.contains(close.last().center), "the close lands at ${close.last()}, not on a thumb of the pill $pill")
    }

    private fun ComposeUiTest.swipeTheViewedMedia(toLeft: Boolean) = onRoot().performTouchInput {
        val reach = width / MEDIA_SWIPE_SHARE
        if (toLeft) swipe(center + Offset(reach, 0f), center - Offset(reach, 0f)) else swipe(center - Offset(reach, 0f), center + Offset(reach, 0f))
    }

    private fun ComposeUiTest.openNewestThumb() {
        pillThumbs().last().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun ComposeUiTest.openAndClose(page: Int, paged: ComposeUiTest.() -> Unit) {
        openNewestThumb()
        awaitViewerOpen()
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        paged()
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
        assertEquals(page, mediaScreen?.opened?.single()?.screenPager?.settledPage, "the viewer was not paged")
        back.back()
        waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { mediaScreen?.opened?.isEmpty() == true }
        mainClock.advanceTimeBy(LANDING_SETTLE_MS)
    }

    @Test
    fun thePillOpensTheViewerOnTheFirstPostOfTheFriend() = runBare {
        val model = SampleAgent(DemoClock()).model.value
        val posts = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.maya }.card.posts.mapNotNull { it.seriesItem(null) }.sortedWith(SeriesOrder)
        val seen = MemorySeenMedia()
        cards(this, seen, fetched = true, only = Sample.maya)
        onNodeWithText(PILL_TEXT).performClick()
        waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { posts.first().id in seen.expiries.value }
        awaitViewerOpen()
        onNodeWithTag(POST_RING_NAME).assertTextEquals("Maya")
        assertEquals(setOf(posts.first().id), seen.expiries.value.keys, "only the opened post is marked seen")
    }

    private class SeeAll : SeenMedia {
        private val state = MutableStateFlow<Map<String, Instant>>(mapOf("unrelated" to Start))
        override val expiries: StateFlow<Map<String, Instant>> = state
        override suspend fun update(transform: (Map<String, Instant>) -> Map<String, Instant>) = state.update(transform)

        fun seeAll() {
            state.value = object : AbstractMap<String, Instant>() {
                override val entries: Set<Map.Entry<String, Instant>> = emptySet()
                override val keys: Set<String> = object : AbstractSet<String>() {
                    override val size = 0
                    override fun iterator(): Iterator<String> = emptyList<String>().iterator()
                    override fun contains(element: String) = true
                }
            }
        }
    }

    @Test
    fun theDetailFadesWhileTheCardClipsItSoNoFrameCutsAFullyDrawnLine() = runComposeUiTest {
        cards(this)
        mainClock.autoAdvance = false
        onNodeWithText(TALL_CARD).performClick()
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 120)
        val lineCount = lines(LOWEST_DETAIL_TEXT).size
        val rest = textInk(LOWEST_DETAIL_TEXT)
        assertTrue(rest > 0f, "the detail line has no ink at rest")
        onNodeWithText(TALL_CARD).performClick()
        val inks = mutableListOf<Float>()
        repeat(40) {
            mainClock.advanceTimeBy(TOGGLE_FRAME_MS)
            inks += if (lines(LOWEST_DETAIL_TEXT).size < lineCount) 0f else textInk(LOWEST_DETAIL_TEXT)
        }
        val cut = inks.indexOfFirst { it == 0f }
        assertTrue(cut > 0, "the line was never cut away: $inks")
        assertTrue(inks[cut - 1] <= rest * FADED_BEFORE_THE_CUT, "the line was fully drawn in the frame before the cut: $inks of $rest")
    }

    private fun ComposeUiTest.lines(text: String) = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes()

    private fun ComposeUiTest.textInk(text: String): Float {
        val bounds = lines(text).maxBy { it.boundsInWindow.top }.boundsInWindow
        val pixels = onRoot().captureToImage().toPixelMap()
        val left = bounds.left.roundToInt().coerceAtLeast(0)
        val top = bounds.top.roundToInt().coerceAtLeast(0)
        val right = bounds.right.roundToInt().coerceAtMost(pixels.width)
        val bottom = bounds.bottom.roundToInt().coerceAtMost(pixels.height)
        if (right <= left || bottom <= top) return 0f
        val ground = pixels[left, top]
        var peak = 0f
        for (y in top until bottom) {
            for (x in left until right) {
                val c = pixels[x, y]
                val distance = abs(c.red - ground.red) + abs(c.green - ground.green) + abs(c.blue - ground.blue)
                if (distance > peak) peak = distance
            }
        }
        return peak
    }

    @Test
    fun atScaleZeroTheDetailOpensAndClosesAtOnce() = runComposeUiTest(effectContext = NoMotion) {
        cards(this)
        mainClock.autoAdvance = false
        onNodeWithText(NAME).performClick()
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 8)
        onNodeWithText(DETAIL_TEXT).assertIsDisplayed()
        assertNull(actions.last())
        onNodeWithText(NAME).performClick()
        mainClock.advanceTimeBy(TOGGLE_FRAME_MS * 8)
        onNodeWithText(DETAIL_TEXT).assertDoesNotExist()
    }

    @Test
    fun theChevronStaysPutWhenALandedStickerJoinsTheCard() = runBare {
        val agent = SampleAgent(DemoClock())
        val room = checkNotNull(roomUi(agent.model.value, Sample.friends, Start))
        val theo = room.cards.filterIsInstance<PersonUi>().first { it.account == Sample.theo }
        fun note(seed: Int) = StickerUi(Sticker(id = ByteArray(STICKER_ID_BYTES) { seed.toByte() }.toByteString(), paper = Paper.PAPER_YELLOW), "Maya")
        val two = listOf(note(1), note(2))
        var person by mutableStateOf(theo.copy(stickers = two))
        var incoming by mutableStateOf(true)
        val ticker = mutableStateOf(Start)
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                    PersonCard(person, Modifier.width(STICKERED_CARD_WIDTH), incomingSticker = incoming)
                }
            }
        }
        waitForIdle()
        val chevron = onNodeWithContentDescription(DETAIL_LABEL)
        val before = chevron.getUnclippedBoundsInRoot().left
        mainClock.autoAdvance = false
        person = theo.copy(stickers = two + note(3))
        incoming = false
        val lefts = List(PILL_OPEN_FRAMES) {
            mainClock.advanceTimeByFrame()
            chevron.getUnclippedBoundsInRoot().left
        }
        assertTrue(lefts.all { it == before }, "the chevron moved from $before: $lefts")
    }

    @Test
    fun theNotesStayPutWhenTheStickerIsListedBeforeItsFlightEnds() = runBare {
        val agent = SampleAgent(DemoClock())
        val room = checkNotNull(roomUi(agent.model.value, Sample.friends, Start))
        val theo = room.cards.filterIsInstance<PersonUi>().first { it.account == Sample.theo }
        val words = StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 500, 500, 120))
        fun note(seed: Int): StickerUi {
            val id = ByteArray(STICKER_ID_BYTES) { seed.toByte() }.toByteString()
            return StickerUi(Sticker(id = id, paper = Paper.PAPER_YELLOW, made_at = Start.toWire(), items = listOf(words)), "writer$seed")
        }
        val listed = (1..5).map(::note)
        var person by mutableStateOf(theo.copy(stickers = listed))
        var flight by mutableStateOf<NoteInFlight?>(NoteInFlight(Sample.theo, note(6).sticker.id))
        val ticker = mutableStateOf(Start)
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                    RoomCards(room.copy(cards = listOf(person)), onUpdate = {}, onLeave = {}, Modifier.width(STICKERED_CARD_WIDTH), incomingSticker = flight)
                }
            }
        }
        waitForIdle()
        fun lefts() = listOf(4, 5).map { onNodeWithContentDescription("writer$it", substring = true).getUnclippedBoundsInRoot().left }
        val before = lefts()
        mainClock.autoAdvance = false
        person = theo.copy(stickers = listed + note(6))
        val seen = List(PILL_OPEN_FRAMES) {
            mainClock.advanceTimeByFrame()
            lefts()
        }
        assertTrue(seen.all { it == before }, "the notes moved from $before: ${seen.distinct()}")
        flight = null
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithContentDescription("writer6", substring = true).assertIsDisplayed()
        assertEquals(before, lefts(), "the notes did not stay once the flight ended")
    }
}
