package app.fresence.client.tiles

import app.fresence.model.ClientError
import app.fresence.model.KeptCard
import app.fresence.model.bringing
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileWishView
import app.fresence.protocol.SAVED_CARDS_MAX
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.ProgramTile
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.ZERO
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val CUPS = "tile({ name: \"Cups\", sample: {}, render: () => ({ plate: \"#000000\", nodes: [] }) });"
private const val MORE_CUPS = "tile({ name: \"More\", sample: {}, render: () => ({ plate: \"#111111\", nodes: [] }) });"
private val small = TileSize(1, 1)
private const val RUN = "run"

private fun layoutOf(vararg tiles: String) = Layout(
    detail = tiles.map { tile ->
        Widget(id = "w$tile", place = Place(cols = 1, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_$tile")))
    },
)

private const val SHELL_ONLY = "source({ shell: 'gpu-load' });"
private val laptop = Device(device_id = "device".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_LAPTOP)
private val desktop = Device(device_id = "desktop".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_DESKTOP)
private val phone = Device(device_id = "phone".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_PHONE)

private val SavedCard.drawer get() = layout!!.detail.single().scene!!.ref!!.device

private class CardWork(val scope: TestScope, shell: TileShell? = null) {
    val held = Workbench(scope, shell = shell)
    val cards = held.bench.cards
    val screen = OwnCards(held.env, held.account, cards, { edit -> held.account.update { edit(it!!) } })

    val account get() = held.account.value!!

    suspend fun ask(card: String, text: String = "tea", makeup: CardMakeup = CardMakeup.OWN) {
        scope.advanceTimeBy(1.seconds)
        screen.askForCard(card, text, makeup)
    }

    suspend fun put(card: String, name: String, code: String = CUPS) = assertIs<TilePut.Added>(cards.putTile(card, name, small, code, session = RUN))

    suspend fun store(card: String, vararg tiles: String, name: String = "Tea") = cards.store(card, name, "a plan", layoutOf(*tiles), session = RUN)

    suspend fun made(card: String, vararg names: String): CardStored.Stored {
        ask(card)
        held.bench.wishes(ZERO, RUN)
        for (name in names) put(card, name)
        return assertIs<CardStored.Stored>(store(card, *names.map { "$card-$it" }.toTypedArray()))
    }

    suspend fun madeOf(source: String, vararg devices: Device): SavedCard {
        held.account.update { it!!.copy(devices = devices.toList()) }
        ask("c1")
        held.bench.wishes(ZERO, RUN)
        assertIs<TilePut.Added>(cards.putTile("c1", "day", small, CUPS, source, session = RUN))
        return assertIs<CardStored.Stored>(store("c1", "c1-day")).saved
    }

    fun use(card: String) = held.account.update {
        val brought = it!!.bringing(card, null, it.main_card?.layout, KeptCard("kept", "Kept"), held.env.clock.now())
        brought.content.copy(main_card = Card(layout = brought.layout))
    }

    fun handMade() = held.account.update {
        val cups = TileProgram(code = CUPS)
        val set = SavedCard(name = "Mine", layout = layoutOf("c1-cups"), tiles = mapOf("c1-cups" to cups))
        it!!.copy(saved_cards = mapOf("c1" to set), tiles = mapOf("c1-cups" to cups.copy(tone = "green")))
    }

    fun fill() = held.account.update {
        val more = (2..SAVED_CARDS_MAX).associate { n -> "c$n" to SavedCard(name = "$n") }
        it!!.copy(saved_cards = it.saved_cards + more)
    }

    suspend fun correct(card: String) {
        ask(card, "bigger cups")
        held.bench.wishes(ZERO, RUN)
        put(card, "cups", MORE_CUPS)
        assertIs<CardStored.Stored>(store(card, "$card-cups"))
    }

    fun view(card: String) = screen.cards.value.single { it.id == card }
}

class CardBenchTest {
    @Test
    fun aTileOfTheNewApiIsStoredAsAProgramWidgetAndStaysOneWhenItIsNotPutAgain() = runTest {
        TileApi.builtAs("0-dev")
        val work = CardWork(this)
        work.ask("c1")
        work.held.bench.wishes(ZERO, RUN)
        work.put("c1", "cups", "tile({ api: 2, name: 'Cups', render: () => ({ nodes: [] }) });")
        work.put("c1", "old")
        val program = Widget(id = "wc1-cups", place = Place(cols = 1, rows = 1), label = "Cups", program = ProgramTile(tile = "c1-cups"))

        val stored = assertIs<CardStored.Stored>(work.store("c1", "c1-cups", "c1-old")).saved.layout!!.detail
        assertEquals(program, stored.first())
        assertEquals("tile_c1-old", stored.last().scene?.ref?.element)

        assertEquals(program, assertIs<CardStored.Stored>(work.store("c1", "c1-cups")).saved.layout!!.detail.single())
    }

    @Test
    fun aCardAskedForIsStoredWholeAndLeavesTheTilesOfTheAccountAlone() = runTest {
        val work = CardWork(this)
        work.ask("c1", "a tea corner")
        runCurrent()
        assertNull(work.view("c1").layout)
        val given = work.held.bench.wishes(ZERO, RUN).single()
        assertEquals(CardMakeup.OWN, given.card)

        assertEquals("c1-cups", work.put("c1", "cups").tile)
        assertTrue("c1-cups" !in work.account.tile_drafts.keys.map { it.substringBeforeLast('/') })
        val stored = assertIs<CardStored.Stored>(work.store("c1", "c1-cups"))
        runCurrent()

        assertNull(stored.before)
        assertEquals("a tea corner", stored.saved.theme)
        assertFalse(stored.saved.corrected)
        assertEquals(setOf("c1-cups"), stored.saved.tiles.keys)
        assertTrue(work.account.tiles.isEmpty())
        assertEquals(1, work.account.tile_wishes.getValue("c1").version)
        assertEquals("Tea", work.view("c1").name)
        assertFalse(work.view("c1").usedOrCorrected)
    }

    @Test
    fun aTileOfACardTakesStepsFromThePhoneAndIsDrawnByTheComputer() = runTest {
        val work = CardWork(this)
        val saved = work.madeOf("source({ needs: { load: { app: 'cpu' }, walk: { app: 'steps' } } });", laptop, phone)

        val from = saved.tiles.getValue("c1-day").choices.mapValues { (_, choice) -> choice.from.map { it.device } }
        assertEquals(mapOf("load" to listOf(laptop.device_id), "walk" to listOf(phone.device_id)), from)
        assertEquals(laptop.device_id, saved.drawer)

        val restored = assertIs<CardStored.Stored>(work.store("c1", "c1-day")).saved
        assertEquals(laptop.device_id, restored.drawer)
    }

    @Test
    fun aTileOfACardWithStepsInTheOldFormIsDrawnByThePhone() = runTest {
        val saved = CardWork(this).madeOf("source({ app: 'steps' });", laptop, phone)

        assertEquals(phone.device_id, saved.drawer)
        assertEquals(emptyMap(), saved.tiles.getValue("c1-day").choices)
    }

    @Test
    fun aTileOfACardWithAShellLineIsDrawnByTheComputerItWasMadeOn() = runTest {
        val saved = CardWork(this, shell = { _, _ -> "5" }).madeOf(SHELL_ONLY, laptop, desktop)

        assertEquals(laptop.device_id, saved.drawer)
        assertEquals(emptyMap(), saved.tiles.getValue("c1-day").choices)
    }

    @Test
    fun aTileOfACardThatReadsNothingOfADeviceIsLeftToAnyOfThem() = runTest {
        assertEquals(ByteString.EMPTY, CardWork(this).madeOf("source({ app: 'weather' });", laptop, phone).drawer)
    }

    @Test
    fun theTilesPutForACardAreSeenInTheirOrderUntilItIsStored() = runTest {
        val work = CardWork(this)
        work.ask("c1")
        assertEquals(emptyList(), work.screen.cardInWork("c1").first())
        work.held.bench.wishes(ZERO, RUN)
        work.put("c1", "cups")
        work.put("c1", "mugs")
        work.put("c1", "cups", MORE_CUPS)

        val seen = work.screen.cardInWork("c1").first()
        assertEquals(listOf("c1-cups", "c1-mugs"), seen.map { it.id })
        assertEquals(listOf("#111111", "#000000"), seen.map { it.drawing.scene?.plate })
        assertEquals(emptyList(), work.screen.cardInWork("c2").first())

        work.store("c1", "c1-cups", "c1-mugs")
        assertEquals(emptyList(), work.screen.cardInWork("c1").first())
    }

    @Test
    fun aCorrectionKeepsTheThemeTheSettingsAndTheCardAsItWasWhenAsked() = runTest {
        val work = CardWork(this)
        work.made("c1", "cups", "mugs")
        work.held.account.update {
            val saved = it!!.saved_cards.getValue("c1")
            val tuned = saved.tiles.getValue("c1-mugs").copy(tone = "green")
            it.copy(saved_cards = it.saved_cards + ("c1" to saved.copy(name = "Mine", tiles = saved.tiles + ("c1-mugs" to tuned))))
        }
        work.use("c1")
        val asWas = work.account.saved_cards.getValue("c1")

        work.ask("c1", "bigger cups", CardMakeup.MIX)
        assertEquals(CardMakeup.OWN, work.held.bench.wishes(ZERO, RUN).single().card)
        work.put("c1", "cups", MORE_CUPS)
        val first = assertIs<CardStored.Stored>(work.store("c1", "c1-cups", "c1-mugs", name = "Renamed"))
        val again = assertIs<CardStored.Stored>(work.store("c1", "c1-cups", "c1-mugs"))
        runCurrent()

        assertEquals(asWas, first.before)
        assertEquals(asWas, again.before)
        assertEquals("Mine", again.saved.name)
        assertEquals("tea", again.saved.theme)
        assertTrue(again.saved.corrected)
        assertEquals(asWas.used, again.saved.used)
        assertEquals(MORE_CUPS, again.saved.tiles.getValue("c1-cups").code)
        assertEquals("green", again.saved.tiles.getValue("c1-mugs").tone)
        assertEquals(CUPS, work.account.tiles.getValue("c1-cups").code)
        assertTrue(work.view("c1").usedOrCorrected)
    }

    @Test
    fun theFirstCorrectionOfAHandMadeCardLosesNotItsOldLook() = runTest {
        val work = CardWork(this)
        work.handMade()

        work.correct("c1")
        val sets = work.account.saved_cards
        val old = sets.values.single { it.layout == layoutOf("c1-cups") && it.tiles["c1-cups"]?.code == CUPS }
        assertEquals("Mine 2", old.name)
        assertEquals("green", old.tiles.getValue("c1-cups").tone)
        assertEquals(MORE_CUPS, sets.getValue("c1").tiles.getValue("c1-cups").code)

        work.correct("c1")

        assertEquals(sets.keys, work.account.saved_cards.keys)
    }

    @Test
    fun aCorrectionOfAHandMadeCardAtTheLimitOverwritesNothing() = runTest {
        val work = CardWork(this)
        work.handMade()
        work.fill()
        val before = work.account

        val refused = assertFailsWith<ClientError.Limit> { work.ask("c1", "bigger cups") }

        assertEquals("cards_full", refused.reason)
        assertEquals(before, work.account)
    }

    @Test
    fun setsThatFillUpWhileTheAgentWorksOverwriteNothing() = runTest {
        val work = CardWork(this)
        work.handMade()
        work.ask("c1", "bigger cups")
        work.held.bench.wishes(ZERO, RUN)
        work.put("c1", "cups", MORE_CUPS)
        work.fill()
        val sets = work.account.saved_cards

        val refused = assertIs<CardStored.Refused>(work.store("c1", "c1-cups"))

        assertTrue("cards_full" in refused.reason)
        assertEquals(sets, work.account.saved_cards)
    }

    @Test
    fun aRunPutsNoTileUnderTheIdOfItsCardWithoutTheCard() = runTest {
        val work = CardWork(this)
        work.ask("c1")
        val taken = checkNotNull(work.held.bench.take("c1", RUN))

        val refused = assertIs<TilePut.Refused>(work.held.bench.put(taken, CUPS))

        assertFalse(refused.takenBack)
        assertTrue(work.account.tiles.isEmpty() && work.account.tile_drafts.isEmpty())
    }

    @Test
    fun aRunThatStoresItsCardAgainLateStillAnswersTheSameRequest() = runTest {
        val work = CardWork(this)
        work.ask("c1")
        val taken = checkNotNull(work.held.bench.take("c1", RUN))
        work.put("c1", "cups")
        assertIs<CardStored.Stored>(work.store("c1", "c1-cups"))
        advanceTimeBy(6.minutes)

        work.put("c1", "cups", MORE_CUPS)
        assertIs<CardStored.Stored>(work.store("c1", "c1-cups"))

        assertFalse(work.account.saved_cards.getValue("c1").corrected)
        advanceTimeBy(6.minutes)
        work.ask("c2")
        assertEquals("tea", work.held.bench.asked(taken)?.text)
    }

    @Test
    fun theGuideOfACardFollowsItsMakeup() {
        assertTrue("{kinds}" in TileGuide.card(CardMakeup.MIX))
        assertFalse("{kinds}" in TileGuide.card(CardMakeup.OWN))
    }

    @Test
    fun aStoppedRequestStoresNothing() = runTest {
        val work = CardWork(this)
        work.ask("c1")
        work.held.bench.wishes(ZERO, RUN)
        work.put("c1", "cups")
        work.held.bench.stop("c1")

        val refused = assertIs<CardStored.Refused>(work.store("c1", "c1-cups"))

        assertTrue(refused.reason.isNotEmpty())
        assertTrue(work.account.saved_cards.isEmpty())
    }

    @Test
    fun aTileOfTheLayoutThatWasNeverPutIsNamed() = runTest {
        val work = CardWork(this)
        work.ask("c1")
        work.held.bench.wishes(ZERO, RUN)

        val refused = assertIs<CardStored.Refused>(work.store("c1", "c1-cups"))

        assertTrue("c1-cups" in refused.reason)
    }

    @Test
    fun everyPutHoldsTheRequestForAsLongAgain() = runTest {
        val work = CardWork(this)
        work.ask("c1")
        work.held.bench.wishes(ZERO, RUN)
        advanceTimeBy(9.minutes)
        work.put("c1", "cups")
        advanceTimeBy(9.minutes)
        runCurrent()

        assertEquals(TileWishView.Working("tea"), work.view("c1").wish)
    }

    @Test
    fun aPlainPutOrAPasteOnACardIsRefusedAndStoresNoDraft() = runTest {
        val work = CardWork(this)
        work.ask("c1")

        assertIs<TilePut.Refused>(work.held.bench.put("c1", CUPS))
        assertIs<TilePut.Refused>(work.held.bench.paste("c1", CUPS, null))

        assertTrue(work.account.tile_drafts.isEmpty())
    }

    @Test
    fun aNewCardIsRefusedAtTheLimitAndASavedOneCanStillBeCorrected() = runTest {
        val work = CardWork(this)
        work.held.account.update { it!!.copy(saved_cards = (1..SAVED_CARDS_MAX).associate { n -> "c$n" to SavedCard(name = "$n") }) }

        assertFailsWith<ClientError.Limit> { work.ask("cnew") }
        work.ask("c1")

        assertEquals(setOf("c1"), work.account.tile_wishes.keys)
    }

    @Test
    fun theDrawingsOfASavedCardComeInTheSizesOfItsPlaces() = runTest {
        val work = CardWork(this)
        work.made("c1", "cups")

        val drawings = work.screen.cardDrawings("c1").first()

        assertEquals(1, drawings.getValue("c1-cups").cols)
    }
}
