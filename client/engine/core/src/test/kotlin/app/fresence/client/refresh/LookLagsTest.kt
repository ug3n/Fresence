package app.fresence.client.refresh

import app.fresence.client.TestClock
import app.fresence.client.TestEpoch
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.runtime.ServerClock
import app.fresence.model.AccountId
import app.fresence.model.CardKey
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.MemberCard
import app.fresence.model.RoomId
import app.fresence.model.scene.LookValues
import app.fresence.model.scene.lookRefs
import app.fresence.model.scene.lookRows
import app.fresence.model.scene.sceneElement
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class LookLagsTest {
    private val phone = DeviceId("phone".encodeUtf8())
    private val battery = ElementId("battery")
    private val drawing = ElementRef(element = "tile_look", device = phone.bytes)
    private val tile = Widget(battery = BatteryTile(devices = listOf(phone.bytes)), drawn = SceneTile(ref = drawing))
    private val card = Card(layout = Layout(detail = listOf(tile)))
    private val home = CardKey(RoomId("home".encodeUtf8()), AccountId("anna".encodeUtf8()))
    private val work = CardKey(RoomId("work".encodeUtf8()), home.account)

    private fun charge(level: Float) =
        Element(id = battery.value, observed_at = wireOf(TestEpoch), valid_for = wireDuration(2.hours), battery = Battery(level = level))

    private fun readings(held: Float, drawn: Float): Map<DeviceId, Map<ElementId, Element>> {
        val rows = lookRows(checkNotNull(tile.lookRefs), TestEpoch) { charge(drawn) }
        val scene = SceneDrawing(tile = "look", scene = Scene(), cols = 1, rows = 1, observed_at = wireOf(TestEpoch), look = rows)
        return mapOf(phone to mapOf(battery to charge(held), ElementId(drawing.element) to checkNotNull(sceneElement("look", listOf(scene)))))
    }

    private fun member(elements: Map<DeviceId, Map<ElementId, Element>>) = MemberCard(card, 1, elements)

    private fun cards(vararg shown: Pair<CardKey, MemberCard>): CardsByRoom = shown.associate { (key, card) -> key.room to mapOf(key.account to card) }

    private fun TestScope.marked(cards: MutableStateFlow<CardsByRoom>) = LookLags<CardKey>(ServerClock(TestClock(testScheduler))).let { lags ->
        combine(cards, lags.due) { shown, _ -> lags.mark(shown) }.stateIn(backgroundScope, SharingStarted.Eagerly, cards.value)
    }

    private fun CardsByRoom.behind(key: CardKey): Set<LookValues> = getValue(key.room).getValue(key.account).behind

    @Test
    fun aDrawingLeftBehindIsMarkedTwoMinutesLaterWithNothingNewArriving() = runTest {
        val cards = MutableStateFlow(cards(home to member(readings(held = 0.5f, drawn = 0.5f))))
        val shown = marked(cards)
        runCurrent()
        advanceTimeBy(10.minutes)

        cards.value = cards(home to member(readings(held = 0.4f, drawn = 0.5f)))
        advanceTimeBy(2.minutes - 1.seconds)
        assertEquals(emptySet(), shown.value.behind(home))

        advanceTimeBy(2.seconds)
        assertEquals(1, shown.value.behind(home).size)

        cards.value = cards(home to member(readings(held = 0.4f, drawn = 0.4f)))
        runCurrent()
        assertEquals(emptySet(), shown.value.behind(home))
    }

    @Test
    fun aRoomThatFellBehindLaterIsCountedFromItsOwnMoment() = runTest {
        val fresh = member(readings(held = 0.5f, drawn = 0.5f))
        val late = member(readings(held = 0.4f, drawn = 0.5f))
        val cards = MutableStateFlow(cards(home to fresh, work to fresh))
        val shown = marked(cards)
        runCurrent()

        cards.value = cards(home to late, work to fresh)
        advanceTimeBy(1.minutes)
        cards.value = cards(home to late, work to late)
        advanceTimeBy(1.minutes + 1.seconds)

        assertEquals(1, shown.value.behind(home).size)
        assertEquals(emptySet(), shown.value.behind(work))
        advanceTimeBy(1.minutes)
        assertEquals(1, shown.value.behind(work).size)
    }

    @Test
    fun readingsThatArriveBeforeTheDrawingDoNotRestartTheCountAfterAStart() = runTest {
        advanceTimeBy(5.minutes)
        val whole = readings(held = 0.4f, drawn = 0.5f)
        val cards = MutableStateFlow(cards(home to member(whole.mapValues { (_, section) -> section - ElementId(drawing.element) })))
        val shown = marked(cards)
        runCurrent()

        cards.value = cards(home to member(whole))
        runCurrent()

        assertEquals(1, shown.value.behind(home).size)
    }
}
