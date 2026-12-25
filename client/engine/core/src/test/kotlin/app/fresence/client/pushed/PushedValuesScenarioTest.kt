package app.fresence.client.pushed

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaTile
import fresence.content.v1.Place
import fresence.content.v1.TextValue
import fresence.content.v1.Value
import fresence.content.v1.Widget
import fresence.local.v1.Command
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import okio.ByteString
import org.junit.ClassRule
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private fun text(value: String) = Value(text = TextValue(text = value))

private fun tile(element: String, device: ByteString = ByteString.EMPTY, col: Int = 0, row: Int = 0) =
    Widget(place = Place(col = col, row = row, cols = 2, rows = 1), measure = MeasureTile(ref = ElementRef(element = element, device = device)))

private fun element(model: AppModel, room: RoomId, author: AccountId, id: String): Element? =
    model.cards[room]?.get(author)?.elements.orEmpty().values.firstNotNullOfOrNull { it[ElementId(id)] }

private fun shownText(model: AppModel, room: RoomId, author: AccountId, id: String = "set_build") = element(model, room, author, id)?.value_?.text?.text

private class Stage(val ann: TestDevice, val bob: TestDevice, val room: RoomId, val annId: AccountId) {
    suspend fun deviceId(): ByteString = checkNotNull(ann.awaitModel { it.me != null }.me).device.bytes

    suspend fun place(vararg widgets: Widget) = ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout(detail = widgets.toList()))) }

    suspend fun bobSees(text: String?) = bob.awaitModel("build = $text") { shownText(it, room, annId) == text }
}

class PushedValuesScenarioTest {
    private suspend fun stage(collector: Collector? = null): Stage {
        val ann = harness.device("ann", collector = collector).also { it.createAccount("Ann") }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        val room = ann.createRoom("Friends")
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        return Stage(ann, bob, room, checkNotNull(ann.awaitModel { it.me != null }.me).account)
    }

    @Test
    fun aValueReachesFriendsOnlyOnceATileNamesItAndNeverTakesOverACommand() = scenario {
        val collector = object : Collector {
            override val changes = MutableSharedFlow<Unit>()

            override suspend fun collect(request: CollectRequest): Readings = Readings.of(Element(id = "cmd_build", value_ = text("command")))

            override fun incognitoStarted(at: Instant) = Unit
        }
        val stage = stage(collector)
        stage.ann.core.stores.config.edit { it.copy(commands = listOf(Command(id = "build", command = "true", interval_s = 3600))) }

        val reply = stage.ann.core.pushed.set("build", text("first"))

        assertEquals(PushReply(onCard = false, hidden = false), reply)
        assertEquals(text("first"), stage.ann.core.pushed.values.value.getValue("build").value)
        stage.place(tile("cmd_build"))
        val before = stage.bob.awaitModel { shownText(it, stage.room, stage.annId, "cmd_build") == "command" }
        assertEquals(null, element(before, stage.room, stage.annId, "set_build"))

        stage.place(tile("cmd_build"), tile("set_build", stage.deviceId(), row = 1))

        val after = stage.bobSees("first")
        assertEquals("command", shownText(after, stage.room, stage.annId, "cmd_build"))
        assertTrue(stage.ann.core.pushed.reach("build").onCard)
    }

    @Test
    fun aTileShowsTheValueOfTheDesktopItWasMadeOn() = scenario {
        val stage = stage()
        val laptop = harness.device("laptop").also { it.joinAccountOf(stage.ann) }
        val laptopId = checkNotNull(laptop.awaitModel { it.me != null }.me).device.bytes
        stage.ann.core.pushed.set("build", text("from the desktop"))
        laptop.core.pushed.set("build", text("from the laptop"))

        stage.place(tile("set_build", laptopId))

        val model = stage.bobSees("from the laptop")
        val copies = model.cards[stage.room]?.get(stage.annId)?.elements.orEmpty().values.mapNotNull { it[ElementId("set_build")] }
        assertEquals(listOf(text("from the laptop")), copies.map { it.value_ })
    }

    @Test
    fun aValueLeavesTheCardWhenItExpiresOrIsCleared() = scenario {
        val stage = stage()
        stage.place(tile("set_build", stage.deviceId()), tile("set_pulse", stage.deviceId(), row = 1))
        stage.ann.core.pushed.set("pulse", text("72"))
        stage.ann.core.pushed.set("build", text("short"), 4.seconds)
        stage.bobSees("short")

        stage.bobSees(null)
        stage.bob.awaitModel { shownText(it, stage.room, stage.annId, "set_pulse") == "72" }
        assertEquals(setOf("pulse"), stage.ann.core.pushed.values.value.keys)

        stage.ann.core.pushed.clear("pulse")

        stage.bob.awaitModel { element(it, stage.room, stage.annId, "set_pulse") == null }
    }

    @Test
    fun aScriptInALoopSendsTheFirstAndTheLastValue() = scenario {
        val stage = stage()
        stage.place(tile("set_build", stage.deviceId()))
        val seen = ConcurrentLinkedQueue<String>()
        val watching = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            stage.bob.model.collect { model -> shownText(model, stage.room, stage.annId)?.let { if (seen.lastOrNull() != it) seen += it } }
        }

        repeat(100) { stage.ann.core.pushed.set("build", text("v$it")) }
        stage.bobSees("v99")
        watching.cancelAndJoin()

        assertTrue(seen.size <= 2, "sent $seen")
        assertTrue(seen.all { it == "v0" || it == "v99" }, "sent $seen")
    }

    @Test
    fun aNewTrackGoesAtOnceAndTheWaitingValueDoesNot() = scenario {
        val title = AtomicReference("first")
        val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val collector = object : Collector {
            override val changes = changes

            override suspend fun collect(request: CollectRequest): Readings =
                Readings.of(Element(id = "media", media = Media(title = title.get(), playing = true)))

            override fun incognitoStarted(at: Instant) = Unit
        }
        val stage = stage(collector)
        val media = Widget(place = Place(row = 1, cols = 2, rows = 1), media = MediaTile(ref = ElementRef(element = "media")))
        stage.place(tile("set_build", stage.deviceId()), media)
        stage.ann.core.pushed.set("build", text("a"))
        stage.bobSees("a")
        stage.ann.core.pushed.set("build", text("b"))

        title.set("second")
        changes.emit(Unit)
        val model = stage.bob.awaitModel { element(it, stage.room, stage.annId, "media")?.media?.title == "second" }

        assertEquals("a", shownText(model, stage.room, stage.annId))
        stage.bobSees("b")
    }

    @Test
    fun onlyTheLastValueOfIncognitoIsSentAfterIt() = scenario {
        val stage = stage()
        stage.place(tile("set_build", stage.deviceId()))
        stage.ann.core.pushed.set("build", text("before"))
        stage.bobSees("before")
        stage.ann.editAccount(null) { it.copy(incognito = Incognito()) }
        stage.bobSees(null)
        val seen = ConcurrentLinkedQueue<String>()
        val watching = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            stage.bob.model.collect { model -> shownText(model, stage.room, stage.annId)?.let { seen += it } }
        }

        assertEquals(PushReply(onCard = true, hidden = true), stage.ann.core.pushed.set("build", text("one")))
        stage.ann.core.pushed.set("build", text("two"))
        stage.ann.editAccount(null) { it.copy(incognito = null) }

        stage.bobSees("two")
        watching.cancelAndJoin()
        assertTrue(seen.all { it == "two" }, "sent $seen")
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
