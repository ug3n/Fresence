package app.fresence.ui.rooms

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DeviceView
import app.fresence.model.ElementId
import app.fresence.model.Me
import app.fresence.model.MemberCard
import app.fresence.model.PersonCardView
import app.fresence.model.RoomId
import app.fresence.model.WidgetState
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.ui.Packs
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.builtinSources
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.ownElements
import app.fresence.ui.onboarding.FirstAccountUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.onboarding.starterSets
import app.fresence.ui.onboarding.tryOnLayouts
import app.fresence.ui.platform.LayoutClass
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Battery
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.TimeZone
import kotlinx.coroutines.runBlocking
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class FirstHomeTest {
    @Test
    fun theFirstFriendTakesTheSamplesPlaceWithoutMovingWhatIsBelow() = runComposeUiTest {
        val now = DemoClock().now()
        val samples = sampleFriends(now)
        val friend = roomUi(sampleModel(now), Sample.friends, now)!!.cards.filterIsInstance<PersonUi>().first { it.account == Sample.nora }
        var arrived by mutableStateOf(false)
        var left: Int? = null
        var friendTop = Float.NaN
        val below = mutableListOf<Float>()
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                CompositionLocalProvider(LocalRunner provides runner) {
                    TileTime(now) {
                        Column(Modifier.width(360.dp)) {
                            if (arrived) {
                                SamplesHandoff(samples, friend, follow = null) { left = it }
                            } else {
                                SamplesBlock(samples, onDemo = null)
                            }
                            Box(Modifier.fillMaxWidth().height(1.dp).onGloballyPositioned { below += it.positionInRoot().y })
                        }
                    }
                }
            }
        }
        repeat(30) { mainClock.advanceTimeByFrame() }
        val resting = below.last()
        arrived = true
        repeat(HANDOFF_FRAMES) {
            mainClock.advanceTimeByFrame()
            if (left != null) return@repeat
        }
        onNodeWithText(friend.card.name.value).let { friendTop = it.getBoundsInRoot().top.value }

        assertTrue(below.all { it == resting }, "the space below moved: $below")
        assertTrue((left ?: 0) > 0, "the handoff ended with ${left}px left below the friend")
        assertEquals(0f, friendTop, 40f, "the friend's card ends at the top of the block")
    }

    @Test
    fun theFirstFriendDoesNotJumpWhenTheRoomTakesTheirCardOver() = runComposeUiTest {
        val now = DemoClock().now()
        val samples = sampleFriends(now)
        val home = roomUi(sampleModel(now), Sample.friends, now)!!
        val room = home.copy(cards = home.cards.filter { it.account == Sample.me || it.account == Sample.nora })
        val friend = room.cards.filterIsInstance<PersonUi>().first { it.account == Sample.nora }
        var left by mutableStateOf<Int?>(null)
        mainClock.autoAdvance = false
        setContent {
            TryOnHost(now) {
                Box(Modifier.width(360.dp)) {
                    RoomCards(
                        room,
                        onUpdate = {},
                        onLeave = {},
                        handoff = friend.account.takeIf { left == null },
                        samples = SamplesPlace.Below { follow -> if (left == null) SamplesHandoff(samples, friend, follow) { left = it } },
                    )
                }
            }
        }
        fun top() = onNodeWithText(friend.card.name.value).fetchSemanticsNode().positionInRoot.y
        var before = Float.NaN
        repeat(HANDOFF_FRAMES) {
            if (left == null) before = top()
            mainClock.advanceTimeByFrame()
        }

        assertTrue(left != null, "the handoff did not end in $HANDOFF_FRAMES frames")
        assertEquals(before, top(), "the friend's card jumped when the room took it over")
    }

    @Test
    fun theArrivalRingsAreNotCutAtTheTopEdgeOfTheRoom() = runComposeUiTest {
        val now = DemoClock().now()
        val home = roomUi(sampleModel(now), Sample.friends, now)!!
        val room = home.copy(cards = home.cards.filter { it.account == Sample.me || it.account == Sample.nora })
        var arrived = false
        mainClock.autoAdvance = false
        setContent {
            TryOnHost(now) {
                Box(Modifier.testTag("home").width(WIDE_HOME).height(SHORT_HOME).background(Color.White).padding(top = ABOVE_ROOM)) {
                    RoomCards(
                        room,
                        onUpdate = {},
                        onLeave = {},
                        handoff = Sample.nora,
                        samples = SamplesPlace.Beside(emptyList(), under = {}, onCardHeight = { _, _ -> }, onArrive = { arrived = true }) { _, _ -> },
                        layout = LayoutClass.DESKTOP,
                    )
                }
            }
        }
        var darkest = 1f
        repeat(HANDOFF_FRAMES) {
            mainClock.advanceTimeByFrame()
            val shot = onNodeWithTag("home").captureToImage().toPixelMap()
            val justAboveTheRoom = with(density) { (ABOVE_ROOM - 2.dp).roundToPx() }
            darkest = minOf(darkest, shot[shot.width * 3 / 4, justAboveTheRoom].green)
        }

        assertTrue(arrived, "the rings did not end in $HANDOFF_FRAMES frames")
        assertTrue(darkest < 0.95f, "no ring was drawn above the edge of the room")
    }

    @Test
    fun theReadySwapKeepsClockAndBatteryOnEveryDrawAndKeepsTheCardSize() = runComposeUiTest {
        val now = Instant.parse("2026-11-08T12:00:00Z")
        val previewDevice = DeviceId(ByteString.EMPTY)
        val device = DeviceId("phone".encodeUtf8())
        val set = starterSets(Packs, emptyList()).first()
        val layout = runBlocking { set.layout(device) }
        val readings = listOf(
            Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = 21600)),
            Element(id = "battery", battery = Battery(level = 0.75f)),
        ).associate { ElementId(it.id) to it.copy(observed_at = now.toWire(), valid_for = 1.hours.toWire()) }
        val account = AccountId("account".encodeUtf8())
        val content = AccountContent(
            main_card = Card(name = "Quiet Otter", layout = layout),
            devices = listOf(Device(device_id = device.bytes, name = "Phone", kind = DeviceKind.DEVICE_KIND_PHONE)),
        )
        val model = AppModel.initial(fresence.local.v1.Config()).copy(
            me = Me(account, device, listOf(DeviceView(device, DeviceName("Phone"), DeviceKind.DEVICE_KIND_PHONE)), content, 1, null),
            roomlessReadings = mapOf(device to readings),
        )
        var ready by mutableStateOf(false)
        var keyedToAccount by mutableStateOf(false)
        val draws = mutableListOf<Set<String>>()
        val sizes = mutableListOf<IntSize>()
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                CompositionLocalProvider(LocalRunner provides runner) {
                    TileTime(now) {
                        val preview =
                            previewCard(FirstAccountUi("Quiet Otter"), set, mapOf((if (keyedToAccount) device else previewDevice) to readings), BarePlatform())
                        val own = if (ready) ownCardUi(model, RoomId(ByteString.EMPTY), now) else preview
                        own?.let { card ->
                            PersonCard(
                                card,
                                Modifier.width(360.dp).onSizeChanged { sizes += it }.drawWithContent {
                                    draws += (card.card.row + card.card.detail).flatMap {
                                        (it.state as? WidgetState.Shown)?.elements.orEmpty().values.map { e -> e.element.id }
                                    }.toSet()
                                    drawContent()
                                },
                                openAtStart = true,
                            )
                        }
                    }
                }
            }
        }
        waitUntil(timeoutMillis = 10_000) { draws.isNotEmpty() }
        waitForIdle()
        val previewSize = sizes.last()
        assertTrue(draws.all { it == setOf("time_zone", "battery") }, "$draws")
        runOnIdle { keyedToAccount = true }
        waitForIdle()
        runOnIdle { ready = true }
        repeat(10) { mainClock.advanceTimeByFrame() }
        waitForIdle()

        assertTrue(draws.size > 1)
        assertTrue(draws.all { it == setOf("time_zone", "battery") }, "$draws")
        assertEquals(setOf(previewSize), sizes.toSet())
    }

    @Test
    fun ownCardKeepsItsTilesWhenTheFirstRoomArrivesBeforeItsReadings() {
        val device = DeviceId("phone".encodeUtf8())
        val account = AccountId("account".encodeUtf8())
        val room = RoomId("friends".encodeUtf8())
        val readings = mapOf(ElementId("battery") to Element(id = "battery", battery = Battery(level = 0.75f)))
        val content = AccountContent(main_card = Card(name = "Quiet Otter"))
        val model = AppModel.initial(fresence.local.v1.Config()).copy(
            me = Me(account, device, listOf(DeviceView(device, DeviceName("Phone"), DeviceKind.DEVICE_KIND_PHONE)), content, 1, null),
            roomlessReadings = mapOf(device to readings),
            cards = mapOf(room to mapOf(account to MemberCard(Card(name = "Quiet Otter"), 1, emptyMap<DeviceId, Map<ElementId, Element>>()))),
        )

        assertEquals(mapOf(device to readings), ownElements(model, room))
    }

    @Test
    fun theCardKeepsItsHeightOnEveryTryOnSetAlsoWithAReadingMissing() = runComposeUiTest {
        val now = DemoClock().now()
        var shown by mutableStateOf(tryOnPages(now).take(1))
        var height = 0
        setContent { TryOnHost(now) { key(shown) { TryOnCard(shown, Modifier.onSizeChanged { height = it.height }) } } }
        val heights = mutableMapOf<String, Int>()
        for (missing in listOf(emptySet(), setOf("weather"), setOf("battery"), setOf("weather", "battery"))) {
            tryOnPages(now, missing).forEachIndexed { set, page ->
                shown = listOf(page)
                waitForIdle()
                heights["set $set without $missing"] = height
            }
        }

        assertEquals(1, heights.values.toSet().size, "$heights")
    }

    @Test
    fun aTapAndAVerticalScrollOnTheTryOnWorkAsOnAnyCard() = runComposeUiTest {
        val now = DemoClock().now()
        val pages = tryOnPages(now)
        val picked = mutableListOf<Int>()
        val scroll = ScrollState(0)
        var height = 0
        setContent {
            TryOnHost(now) {
                Column(Modifier.height(SHORT_HOME).verticalScroll(scroll)) {
                    TryOnCard(pages, Modifier.onSizeChanged { height = it.height }) { picked += it }
                    Spacer(Modifier.height(BELOW_CARD))
                }
            }
        }
        waitForIdle()
        val open = height

        onNodeWithTag(TRY_ON_TAG, useUnmergedTree = true).performTouchInput { click() }
        waitForIdle()
        assertTrue(height < open, "a tap on the tiles does not close the card: $open to $height")

        onNodeWithText(pages.first().name.value).performTouchInput { click() }
        waitForIdle()
        assertEquals(open, height, "a tap on the name does not open the card again")

        onNodeWithTag(TRY_ON_TAG, useUnmergedTree = true).performTouchInput { swipeUp() }
        waitForIdle()
        assertTrue(scroll.value > 0, "a vertical drag on the tiles does not scroll the home")
        assertEquals(open, height, "a vertical drag toggled the card")
        assertEquals(emptyList(), picked, "neither a tap nor a vertical drag changes the set")
    }

    @Test
    fun aMouseTurnsTheSetsWithTheArrowsAndFastClicksStopAtTheEnds() = runComposeUiTest {
        val now = DemoClock().now()
        val pages = tryOnPages(now)
        val picked = mutableListOf<Int>()
        setContent { TryOnHost(now) { TryOnCard(pages, arrows = true) { picked += it } } }
        waitForIdle()

        onNodeWithContentDescription("Previous pack").assertIsNotEnabled()
        onNodeWithContentDescription("Next pack").performClick()
        waitForIdle()
        assertEquals(listOf(1), picked)

        mainClock.autoAdvance = false
        repeat(6) {
            onNodeWithContentDescription("Next pack").performClick()
            mainClock.advanceTimeByFrame()
        }
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(pages.lastIndex, picked.last())
        onNodeWithContentDescription("Next pack").assertIsNotEnabled()
    }

    @Test
    fun theTryOnPageChangesThroughAccessibilityActions() = runComposeUiTest {
        val now = DemoClock().now()
        val pages = tryOnPages(now)
        val picked = mutableListOf<Int>()
        setContent { TryOnHost(now) { TryOnCard(pages) { picked += it } } }
        waitForIdle()

        onNodeWithTag(TRY_ON_TAG, useUnmergedTree = true).performSemanticsAction(SemanticsActions.PageRight)
        waitForIdle()
        assertEquals(listOf(1), picked)

        onNodeWithTag(TRY_ON_TAG, useUnmergedTree = true).performSemanticsAction(SemanticsActions.PageLeft)
        waitForIdle()
        assertEquals(listOf(1, 0), picked)
    }
}

internal fun tryOnPages(now: Instant, missing: Set<String> = emptySet()): List<PersonCardView> {
    val device = Sample.phone
    val mine = sampleModel(now).cards.getValue(Sample.friends).getValue(Sample.me)
    val starter = starterSets(Packs, DeviceKind.DEVICE_KIND_PHONE.builtinSources()).first()
    val layouts = runBlocking { tryOnLayouts(starter, device) }
    val elements = mine.elements.mapValues { (_, byId) -> byId.filterKeys { it.value !in missing } }
    return layouts.map { resolveCard(mine.card.copy(layout = it), setOf(device), elements, now) }
}

@Composable
internal fun TryOnHost(now: Instant, content: @Composable () -> Unit) {
    MaterialTheme { WithRunner { TileTime(now, content = content) } }
}

@Composable
internal fun TryOnCard(pages: List<PersonCardView>, modifier: Modifier = Modifier, arrows: Boolean = false, onPick: (Int) -> Unit = {}) {
    PersonCard(
        PersonUi(AccountId(ByteString.EMPTY), me = true, card = pages.first(), presence = MemberPresence.Online, stale = null),
        modifier.width(360.dp),
        openAtStart = true,
        own = OwnCard(tryOn = CardTryOn(pages, 0, arrows, onPick)),
    )
}

private const val HANDOFF_FRAMES = 200
private val SHORT_HOME = 240.dp
private val WIDE_HOME = 860.dp
private val ABOVE_ROOM = 40.dp
private val BELOW_CARD = 600.dp
