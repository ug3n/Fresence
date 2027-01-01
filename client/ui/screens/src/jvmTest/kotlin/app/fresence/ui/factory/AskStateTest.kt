package app.fresence.ui.factory

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.PictureRead
import app.fresence.model.scene.PictureRefusal
import app.fresence.model.scene.REQUEST_PICTURES_MAX
import app.fresence.model.scene.RequestPicture
import app.fresence.model.scene.RequestPictures
import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileVersion
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.UnnamedRequest
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.flyout_drop_not_photo
import app.fresence.ui.resources.picture_unreadable
import fresence.content.v1.CardPlan
import fresence.content.v1.Layout
import fresence.content.v1.SceneDrawing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

private fun at(second: Long) = Instant.fromEpochSeconds(second)

private val waiting = TileWishView.Waiting("a clock", at(50))

private fun card(id: String, made: Long, wish: TileWishView? = null, laidOut: Boolean = true) =
    CustomCard(id, id, if (laidOut) Layout() else null, CardMakeup.MIX, at(made), wish)

private fun tile(id: String, made: Long?, wish: TileWishView? = null) =
    CustomTile(id, id, null, listOfNotNull(made?.let { TileVersion(1, "", at(it)) }), wish, null)

private class Case(
    val name: String,
    val middle: String,
    val tiles: List<CustomTile> = emptyList(),
    val cards: List<CustomCard> = emptyList(),
    val run: TileRun? = null,
    val answered: Set<String> = emptySet(),
    val unnamed: List<UnnamedRequest> = emptyList(),
)

private fun AskMiddle.told() = when (this) {
    AskMiddle.Own -> "own"
    is AskMiddle.InWork -> "work ${request.id}" + if (request.drawing != null) " drawing" else ""
    is AskMiddle.Planned -> "plan ${request.id}"
    is AskMiddle.Asked -> "asked ${request.id}"
    is AskMiddle.Finished -> "done ${result.id}"
    is AskMiddle.Opened -> "opened ${result.id}"
}

internal class Refusing(private val of: CustomTiles) : CustomTiles by of {
    var refusal: ClientError? = null
    val asked = mutableListOf<String>()
    val askedAt = mutableListOf<Instant?>()

    override suspend fun ask(request: String, text: String, over: Layout?, keepAs: String, makeup: CardMakeup, madeAt: Instant?, remakes: String?) {
        refusal?.let { throw it }
        asked += text
        askedAt += madeAt
    }
}

internal class Drawn(of: CustomTiles, first: CustomTile) : CustomTiles by of {
    var stops = true
    var refusal: ClientError? = null
    override val view = MutableStateFlow(CustomTilesView(listOf(first)))

    override suspend fun askForTile(tile: String, text: String, madeAt: Instant?) {
        refusal?.let { throw it }
    }

    override suspend fun stopAsking(tile: String) {
        if (!stops) throw ClientError.Offline
    }

    fun becomes(tile: CustomTile) {
        view.value = CustomTilesView(listOf(tile))
    }
}

/** A file whose text names a [PictureRefusal] is refused with it. */
internal class KeptPictures : RequestPictures {
    val kept = mutableMapOf<String, List<String>>()
    val forgotten = mutableListOf<String>()
    val keptAt = mutableListOf<Instant>()
    var keeps = true
    var reading: CompletableDeferred<Unit>? = null

    override suspend fun read(bytes: ByteArray, held: Int): PictureRead {
        reading?.await()
        val refusal = PictureRefusal.entries.firstOrNull { it.name == bytes.decodeToString() }
            ?: PictureRefusal.TOO_MANY.takeIf { held >= REQUEST_PICTURES_MAX }
        return refusal?.let { PictureRead.Refused(it) } ?: PictureRead.Taken(RequestPicture(bytes))
    }

    override suspend fun keep(request: String, at: Instant, pictures: List<RequestPicture>): Boolean {
        keptAt += at
        if (keeps) kept[request] = pictures.map { it.bytes.decodeToString() }
        return keeps
    }

    override suspend fun forget(request: String) {
        forgotten += request
    }

    override suspend fun of(request: String) = kept[request].orEmpty().map { RequestPicture(it.encodeToByteArray()) }

    override suspend fun attached(request: String) = of(request)
}

internal class Pictured(of: CustomTiles, store: RequestPictures) : CustomTiles by of {
    override val tileAgentHost: TileAgentHost = object : TileAgentHost by checkNotNull(of.tileAgentHost) {
        override val pictures = store
    }
}

private class Chosen(private val media: TakenMedia?) : MediaPicker {
    override val takesDrops = false
    override val taken = emptyFlow<TakenMedia>()
    override val recovered = emptyFlow<TakenMedia>()

    override suspend fun pick() = media

    override suspend fun readPicture(path: String, atMost: Int) = path.encodeToByteArray().takeIf { path != "huge" }
}

private class SlowClipboard : MediaPicker by Chosen(null) {
    lateinit var bring: (TakenMedia) -> Unit

    override fun paste(into: (TakenMedia) -> Unit): Boolean {
        bring = into
        return true
    }
}

private fun files(vararg names: String): List<suspend () -> ByteArray?> = names.map { name -> suspend { name.encodeToByteArray() } }

private fun AskState.held(card: String = "") = pictures(card).map { it.bytes.decodeToString() }

class AskStateTest : MainClockTest() {
    @Test
    fun picturesLiveBesideTheWordsOfTheirCard() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val state = closing(AskState(agent, Pictured(agent.customTiles, KeptPictures()), agent.customCards, DemoClock()))
        state.type("", "a clock")
        state.addPictures("", files("cat", "sea"))
        runCurrent()

        state.type("", "")

        assertEquals(listOf("cat", "sea"), state.held())
        assertEquals(emptyList(), state.held("0a"))
        state.removePicture("", state.pictures("").first())
        assertEquals(listOf("sea"), state.held())
    }

    @Test
    fun picturesAreKeptBeforeTheRequestAndLeaveTheFieldWithIt() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val store = KeptPictures()
        val tiles = Refusing(Pictured(agent.customTiles, store))
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "a clock")
        state.addPictures("", files("cat"))
        runCurrent()

        state.send("", null, "Mine", CardMakeup.MIX)
        assertEquals(emptyList(), state.held())
        runCurrent()

        assertEquals(listOf("a clock"), tiles.asked)
        assertEquals(listOf(listOf("cat")), store.kept.values.toList())
        assertEquals(emptyList(), store.forgotten)
        assertEquals(emptyList(), state.held())
    }

    @Test
    fun aRequestIsKeptAndPostedUnderATimeNoOtherRequestHas() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val store = KeptPictures()
        val tiles = Refusing(Pictured(agent.customTiles, store))
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))

        repeat(2) {
            state.type("", "a clock")
            state.addPictures("", files("cat"))
            runCurrent()
            state.send("", null, "Mine", CardMakeup.MIX)
            runCurrent()
        }

        assertEquals<List<Instant?>>(store.keptAt, tiles.askedAt)
        assertEquals(2, store.keptAt.distinct().size)
    }

    @Test
    fun picturesThatAreNotStoredKeepTheRequestInTheField() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val store = KeptPictures().also { it.keeps = false }
        val tiles = Refusing(Pictured(agent.customTiles, store))
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "a clock")
        state.addPictures("", files("cat"))
        runCurrent()

        state.send("", null, "Mine", CardMakeup.MIX)
        runCurrent()

        assertEquals(emptyList(), tiles.asked)
        assertEquals("a clock", state.draft(""))
        assertEquals(listOf("cat"), state.held())
        assertEquals(PictureFault.NOT_KEPT, state.complaint?.fault)
    }

    @Test
    fun aRefusedRequestForgetsOnlyThePicturesOfAnIdItMade() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val store = KeptPictures()
        val asked = tile("t", 70).copy(setup = TileSetup())
        val drawn = Drawn(Pictured(agent.customTiles, store), asked).also { it.refusal = ClientError.Offline }
        val changing = closing(AskState(agent, drawn, agent.customCards, DemoClock()))
        changing.type("", "greener")
        changing.addPictures("", files("cat"))
        runCurrent()
        changing.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(asked))
        runCurrent()

        assertEquals(emptyList(), store.forgotten, "the tile had pictures of its own")
        assertEquals(listOf("cat"), changing.held())

        val tiles = Refusing(Pictured(agent.customTiles, store)).also { it.refusal = ClientError.Offline }
        val making = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        making.type("0a", "a clock")
        making.addPictures("0a", files("sea"))
        runCurrent()
        making.send("0a", null, "Mine", CardMakeup.MIX)
        runCurrent()

        assertEquals(store.kept.filterValues { it == listOf("sea") }.keys.toList(), store.forgotten)
        assertEquals("a clock", making.draft("0a"))
        assertEquals(listOf("sea"), making.held("0a"))
    }

    @Test
    fun aBatchWithRefusedFilesSaysWhyOnce() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val state = closing(AskState(agent, Pictured(agent.customTiles, KeptPictures()), agent.customCards, DemoClock()))
        state.addPictures("", files("TOO_LARGE", "cat", "NOT_A_PICTURE"))
        runCurrent()
        assertEquals(listOf("cat"), state.held())
        assertEquals(PictureFault.TOO_LARGE, state.complaint?.fault)

        state.heard(checkNotNull(state.complaint))
        state.addPictures("", listOf(suspend { null }))
        runCurrent()
        assertEquals(PictureFault.NOT_A_PICTURE, state.complaint?.fault)

        state.addPictures("", files("sea", "sun", "sky"))
        runCurrent()
        assertEquals(listOf("cat", "sea", "sun"), state.held())
        assertEquals(PictureFault.TOO_MANY, state.complaint?.fault)
    }

    @Test
    fun aChosenPhotoJoinsTheDraftAndAnythingElseSaysWhy() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val state = closing(AskState(agent, Pictured(agent.customTiles, KeptPictures()), agent.customCards, DemoClock()))
        fun choose(media: TakenMedia?): PictureFault? {
            state.choosePicture("0a", Chosen(media))
            runCurrent()
            return state.complaint?.also(state::heard)?.fault
        }

        assertEquals(null, choose(TakenMedia.Photo("cat")))
        assertEquals(null, choose(null))
        assertEquals(PictureFault.NOT_A_PICTURE, choose(TakenMedia.Video("film")))
        assertEquals(PictureFault.NOT_A_PICTURE, choose(TakenMedia.Rejected(Res.string.flyout_drop_not_photo)))
        assertEquals(PictureFault.UNREADABLE, choose(TakenMedia.Rejected(Res.string.picture_unreadable)))
        assertEquals(PictureFault.TOO_LARGE, choose(TakenMedia.Photo("huge")))
        assertEquals(listOf("cat"), state.held("0a"))
    }

    @Test
    fun aFourthPictureBroughtToTheWindowIsRefusedInTheField() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val state = closing(AskState(agent, Pictured(agent.customTiles, KeptPictures()), agent.customCards, DemoClock()))

        listOf("a", "b", "c", "d").forEach { state.takeMedia("0a", TakenMedia.Photo(it), Chosen(null)) }
        runCurrent()

        assertEquals(PictureFault.TOO_MANY, state.complaint?.fault)
        assertEquals(listOf("a", "b", "c"), state.held("0a"))
    }

    @Test
    fun aRequestSentWhileAPictureIsReadTakesItAlong() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val store = KeptPictures().also { it.reading = CompletableDeferred() }
        val tiles = Refusing(Pictured(agent.customTiles, store))
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "a clock")
        state.addPictures("", files("cat"))
        runCurrent()

        state.send("", null, "Mine", CardMakeup.MIX)
        state.send("", null, "Mine", CardMakeup.MIX)
        runCurrent()
        assertEquals(emptyList(), tiles.asked)

        store.reading?.complete(Unit)
        runCurrent()

        assertEquals(listOf("a clock"), tiles.asked)
        assertEquals(listOf(listOf("cat")), store.kept.values.toList())
        assertEquals("", state.draft(""))
    }

    @Test
    fun aRequestSentRightAfterAPasteWaitsForTheClipboardAndTakesThePictureAlong() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val store = KeptPictures()
        val tiles = Refusing(Pictured(agent.customTiles, store))
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        val clipboard = SlowClipboard()
        state.type("", "a clock")

        state.pasteMedia("", clipboard)
        state.send("", null, "Mine", CardMakeup.MIX)
        runCurrent()
        assertEquals(emptyList(), tiles.asked)

        clipboard.bring(TakenMedia.Photo("cat"))
        runCurrent()

        assertEquals(listOf("a clock"), tiles.asked)
        assertEquals(listOf(listOf("cat")), store.kept.values.toList())
        assertEquals("", state.draft(""))
    }

    @Test
    fun aRefusedPasteHoldsBackTheRequestThatWaitedForIt() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val tiles = Refusing(Pictured(agent.customTiles, KeptPictures()))
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        val clipboard = SlowClipboard()
        state.type("", "a clock")

        state.pasteMedia("", clipboard)
        state.send("", null, "Mine", CardMakeup.MIX)
        clipboard.bring(TakenMedia.Video("film"))
        runCurrent()

        assertEquals(emptyList(), tiles.asked)
        assertEquals("a clock", state.draft(""))
        assertEquals(PictureFault.NOT_A_PICTURE, state.complaint?.fault)

        state.send("", null, "Mine", CardMakeup.MIX)
        runCurrent()
        assertEquals(listOf("a clock"), tiles.asked)
    }

    @Test
    fun aPictureRefusedWhileReadHoldsBackTheRequestThatWaitedForIt() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val store = KeptPictures().also { it.reading = CompletableDeferred() }
        val tiles = Refusing(Pictured(agent.customTiles, store))
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "a clock")
        state.addPictures("", files("cat", PictureRefusal.TOO_MANY.name))
        runCurrent()

        state.send("", null, "Mine", CardMakeup.MIX)
        store.reading?.complete(Unit)
        runCurrent()

        assertEquals(emptyList(), tiles.asked)
        assertEquals("a clock", state.draft(""))
        assertEquals(listOf("cat"), state.held())
        assertEquals(PictureFault.TOO_MANY, state.complaint?.fault)
    }

    @Test
    fun aStoredCardIsNotShownBeforeItsTilesAreDrawn() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val stored = MutableStateFlow(listOf(card("c", 1, laidOut = false)))
        val drawings = MutableSharedFlow<Map<String, SceneDrawing>>()
        val cards = object : CustomCards by CustomCards.None {
            override val cards = stored
            override fun cardDrawings(card: String) = drawings
        }
        val state = closing(AskState(agent, agent.customTiles, cards, DemoClock()))
        val shown = mutableListOf<Map<String, SceneDrawing>?>()
        backgroundScope.launch { state.drawnCard("c").collect(shown::add) }
        runCurrent()

        stored.value = listOf(card("c", 1))
        runCurrent()
        assertEquals(listOf<Map<String, SceneDrawing>?>(null), shown, "the card is stored and not drawn yet")

        drawings.emit(mapOf("t" to SceneDrawing()))
        runCurrent()
        assertEquals(listOf(null, mapOf("t" to SceneDrawing())), shown)
    }

    @Test
    fun aChangedTileOfTheCardGetsOnTheCardOnceItsWorkIsOver() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val asked = tile("t", 70).copy(setup = TileSetup(), onCard = 1)
        val changed = asked.copy(versions = asked.versions + TileVersion(2, "", at(90)))
        val tiles = Drawn(agent.customTiles, asked)
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "greener")
        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(asked))
        runCurrent()
        assertEquals(emptyList(), state.remade.first(), "nothing new is drawn")

        tiles.becomes(changed.copy(wish = TileWishView.Working("greener")))
        assertEquals(emptyList(), state.remade.first(), "the agent still draws")

        tiles.becomes(changed)
        assertEquals(listOf<Remade>(Remade.Version("", "t", before = 1)), state.remade.first())

        state.placed(Remade.Version("", "t", before = 1))
        assertEquals(emptyList(), state.remade.first(), "it is placed once")
    }

    @Test
    fun aChangeOfARemadeTileNotYetPlacedLeavesNoUndoToTheOldFormat() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val asked = tile("t", 70).copy(setup = TileSetup(), remadeNotPlaced = true)
        val tiles = Drawn(agent.customTiles, asked)
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "greener")
        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(asked))
        runCurrent()

        tiles.becomes(asked.copy(versions = asked.versions + TileVersion(2, "", at(90))))

        assertEquals(emptyList(), state.remade.first())
    }

    @Test
    fun aStoppedChangeStaysOffTheCard() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val asked = tile("t", 70).copy(setup = TileSetup(), versions = emptyList())
        val tiles = Drawn(agent.customTiles, asked)
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "greener")
        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(asked))
        runCurrent()
        tiles.becomes(asked.copy(versions = listOf(TileVersion(1, "", at(70)), TileVersion(2, "", at(90))), onCard = 1))
        assertEquals(listOf<Remade>(Remade.Version("", "t", before = 0)), state.remade.first(), "a tile that came with a card has no version of its own")
        tiles.stops = false
        state.stop("", AskRequest("t", AskKind.TILE, TileWishView.Working("greener")))
        runCurrent()
        assertEquals("", state.draft(""), "the request still stands")
        assertEquals(1, state.remade.first().size)

        tiles.stops = true
        state.stop("", AskRequest("t", AskKind.TILE, TileWishView.Working("greener")))
        runCurrent()

        assertEquals(emptyList(), state.remade.first())
        assertEquals("greener", state.draft(""), "the words return to the field")
    }

    @Test
    fun wordsGivenBackByStopAreStored() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val asked = tile("t", 70).copy(setup = TileSetup())
        val state = closing(AskState(agent, Drawn(agent.customTiles, asked), agent.customCards, DemoClock()))
        state.type("", "greener")
        runCurrent()
        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(asked))
        runCurrent()

        state.stop("", AskRequest("t", AskKind.TILE, TileWishView.Waiting("greener", at(80))))
        runCurrent()

        assertEquals("greener", state.draft(""))
        assertEquals("greener", agent.model.value.config.ask_drafts[""])
    }

    @Test
    fun aRequestTakenBackReturnsItsPicturesWithTheWords() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val store = KeptPictures()
        val asked = tile("t", 70).copy(setup = TileSetup())
        val drawn = Drawn(Pictured(agent.customTiles, store), asked)
        val tiles = object : CustomTiles by drawn {
            override suspend fun stopAsking(tile: String) {
                store.kept -= tile
            }
        }
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "greener")
        state.addPictures("", files("cat", "sea"))
        runCurrent()
        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(asked))
        runCurrent()
        assertEquals(emptyList(), state.held())

        state.stop("", AskRequest("t", AskKind.TILE, TileWishView.Waiting("greener", at(80))))
        runCurrent()

        assertEquals("greener", state.draft(""))
        assertEquals(listOf("cat", "sea"), state.held())
    }

    @Test
    fun oldWordsAndPicturesComeBackOnlyWhereTheFieldHasNoneOfItsOwn() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val store = KeptPictures()
        val refusing = Refusing(Pictured(agent.customTiles, store)).also { it.refusal = ClientError.Offline }
        var answer = CompletableDeferred<Unit>()
        val tiles = object : CustomTiles by refusing {
            override suspend fun ask(request: String, text: String, over: Layout?, keepAs: String, makeup: CardMakeup, madeAt: Instant?, remakes: String?) {
                answer.await()
                refusing.ask(request, text, over, keepAs, makeup)
            }
        }
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        fun sendAndMeanwhile(card: String, meanwhile: () -> Unit) {
            answer = CompletableDeferred()
            state.type(card, "a clock")
            state.addPictures(card, files("cat"))
            runCurrent()
            state.send(card, null, "Mine", CardMakeup.MIX)
            meanwhile()
            runCurrent()
            answer.complete(Unit)
            runCurrent()
        }

        sendAndMeanwhile("0a") { state.type("0a", "a sea") }
        assertEquals("a sea", state.draft("0a"))
        assertEquals(emptyList(), state.held("0a"))

        sendAndMeanwhile("0b") { state.addPictures("0b", files("sea")) }
        assertEquals("a clock", state.draft("0b"))
        assertEquals(listOf("sea"), state.held("0b"))

        state.type("0c", "a sea")
        store.kept["t"] = listOf("cat")
        state.stop("0c", AskRequest("t", AskKind.TILE, TileWishView.Waiting("a clock", at(80))))
        runCurrent()
        assertEquals("a sea", state.draft("0c"))
        assertEquals(emptyList(), state.held("0c"))

        state.addPictures("0d", files("sea"))
        runCurrent()
        store.kept["t"] = listOf("cat")
        state.stop("0d", AskRequest("t", AskKind.TILE, TileWishView.Waiting("a clock", at(80))))
        runCurrent()
        assertEquals("a clock", state.draft("0d"))
        assertEquals(listOf("sea"), state.held("0d"))
    }

    @Test
    fun wordsGivenBackByARefusalAndErasedDoNotComeBack() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val tiles = Refusing(agent.customTiles).also { it.refusal = ClientError.Offline }
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "a clock")
        runCurrent()
        state.send("", null, "Mine", CardMakeup.MIX)
        state.type("0a", "for the room")
        runCurrent()
        assertEquals("a clock", state.draft(""))

        state.type("", "")
        runCurrent()

        assertEquals(mapOf("0a" to "for the room"), agent.model.value.config.ask_drafts)
    }

    @Test
    fun aRefusedChangeKeepsTheOfferThatStood() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val asked = tile("t", 70).copy(setup = TileSetup(), onCard = 1)
        val changed = asked.copy(versions = asked.versions + TileVersion(2, "", at(90)))
        val tiles = Drawn(agent.customTiles, asked)
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "greener")
        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(asked))
        runCurrent()
        tiles.becomes(changed)

        tiles.refusal = ClientError.Offline
        state.type("", "bluer")
        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(changed))
        runCurrent()

        assertEquals("bluer", state.draft(""))
        assertEquals(listOf<Remade>(Remade.Version("", "t", before = 1)), state.remade.first())
    }

    @Test
    fun aLinkOfOneCardIsNotOfferedToAnother() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val asked = tile("t", 70).copy(setup = TileSetup(), onCard = 1)
        val tiles = Drawn(agent.customTiles, asked)
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "greener")
        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(asked))
        runCurrent()
        tiles.becomes(asked.copy(versions = asked.versions + TileVersion(2, "", at(90))))

        val ready = state.remade.first()

        assertEquals(emptyList(), ready.askedOn("0a"))
        assertEquals(listOf<Remade>(Remade.Version("", "t", before = 1)), ready.askedOn(""))
    }

    @Test
    fun placingAnOldLinkKeepsTheNewerOne() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val asked = tile("t", 70).copy(setup = TileSetup(), onCard = 1)
        val changed = asked.copy(versions = asked.versions + TileVersion(2, "", at(90)))
        val tiles = Drawn(agent.customTiles, asked)
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "greener")
        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(asked))
        runCurrent()
        tiles.becomes(changed)
        val old = state.remade.first().single()
        state.type("", "bluer")
        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(changed))
        runCurrent()

        state.placed(old)
        tiles.becomes(changed.copy(versions = changed.versions + TileVersion(3, "", at(95))))

        assertEquals(listOf<Remade>(Remade.Version("", "t", before = 2)), state.remade.first())
    }

    @Test
    fun aRequestBegunFromAWidgetStaysWithItsCard() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val asked = tile("t", 70).copy(setup = TileSetup(), onCard = 1)
        val tiles = Drawn(agent.customTiles, asked)
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("0a", "greener")
        state.send("0a", null, "Mine", CardMakeup.MIX, subject = AskResult.Tile(asked))
        runCurrent()

        tiles.becomes(asked.copy(versions = asked.versions + TileVersion(2, "", at(90))))

        assertEquals(listOf<Remade>(Remade.Version("0a", "t", before = 1)), state.remade.first())
    }

    @Test
    fun aRequestAboutABuiltInTileNamesItAndItsNewTileTakesThatPlace() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val drawn = Drawn(agent.customTiles, tile("t", 70))
        val asked = mutableListOf<Pair<String, String?>>()
        val tiles = object : CustomTiles by drawn {
            override fun newCustomTile() = "made"
            override suspend fun ask(request: String, text: String, over: Layout?, keepAs: String, makeup: CardMakeup, madeAt: Instant?, remakes: String?) {
                asked += text to remakes
            }
        }
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "greener ")

        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Builtin("sky", "Weather, my way:"))
        runCurrent()
        drawn.becomes(tile("made", 90))

        assertEquals(listOf<Pair<String, String?>>("Weather, my way: greener" to "sky"), asked)
        assertEquals(listOf<Remade>(Remade.Widget("", "made", "sky", "Weather, my way:")), state.remade.first())
    }

    @Test
    fun stoppingARequestAboutABuiltInTileGivesBackOnlyTheTypedWords() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val state = closing(AskState(agent, agent.customTiles, agent.customCards, DemoClock()))
        state.type("", "greener")
        state.send("", null, "Mine", CardMakeup.MIX, subject = AskResult.Builtin("sky", "Weather, my way:"))
        runCurrent()

        state.stop("", checkNotNull(state.middle.value.atWork))
        runCurrent()

        assertEquals("greener", state.draft(""))
    }

    @Test
    fun aTileTakenOffTheFieldComesBackWhenItIsChosenAgain() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val state = closing(AskState(agent, agent.customTiles, agent.customCards, DemoClock()))
        state.chose("sky")

        state.detach("sky")
        state.chose("sky")
        assertTrue(state.isDetached("sky"))

        state.chose(null)
        state.chose("sky")
        assertFalse(state.isDetached("sky"))
    }

    @Test
    fun aRequestOnItsWayToAnAgentOffersNoRetry() = runTestOnMain {
        val sample = SampleAgent(DemoClock())
        val taken = CompletableDeferred<Unit>()
        val tiles = object : CustomTiles by sample.customTiles {
            override val tileAgentHost = object : TileAgentHost by checkNotNull(sample.customTiles.tileAgentHost) {
                override suspend fun start(tile: String, agent: String): Boolean {
                    taken.await()
                    return true
                }
            }
        }
        val state = closing(AskState(sample, tiles, sample.customCards, DemoClock()))
        state.type("", "a clock")

        state.send("", null, "Mine", CardMakeup.MIX, agent = "claude")
        runCurrent()
        assertEquals(true, state.middle.value.atWork?.starting)

        taken.complete(Unit)
        runCurrent()
        assertEquals(false, state.middle.value.atWork?.starting)
    }

    @Test
    fun aTileStillBeingDrawnForTheFirstTimeIsNotMadeYet() {
        val run = TileRun.Drawing("t", "agent", at(60))
        assertEquals(true, tile("t", null).firstDrawnBy(run))
        assertEquals(true, tile("t", 70).firstDrawnBy(run))
        assertEquals(false, tile("t", 50).firstDrawnBy(run))
        assertEquals(false, tile("other", 70).firstDrawnBy(run))
        assertEquals(false, tile("t", 70).firstDrawnBy(null))
    }

    @Test
    fun aTileOfAUsedCardIsNotNewWhileItsFirstChangeIsDrawn() {
        val run = TileRun.Drawing("t", "agent", at(60))
        listOf(null, 70L).forEach { made ->
            assertEquals(false, tile("t", made).copy(setup = TileSetup()).firstDrawnBy(run), "changed at $made")
        }
    }

    @Test
    fun middleOfTheEditor() {
        val drawing = TileRun.Drawing("t", "agent", at(60))
        listOf(
            Case("nothing asked", "own"),
            Case("waits", "work t", tiles = listOf(tile("t", null, waiting))),
            Case("a request of no kind waits", "work t", unnamed = listOf(UnnamedRequest("t", waiting))),
            Case("cut run waits", "work c", cards = listOf(card("c", 50, waiting, laidOut = false))),
            Case("in work", "work t drawing", tiles = listOf(tile("t", null, TileWishView.Working("x"))), run = drawing),
            Case("run beats a result", "work t drawing", listOf(tile("t", null, waiting)), listOf(card("c", 90)), drawing),
            Case("finished tile needs no answer", "own", tiles = listOf(tile("t", 70))),
            Case("correction of a finished tile waits", "work t", tiles = listOf(tile("t", 70, waiting))),
            Case("correction of a finished tile is drawn", "work t drawing", listOf(tile("t", 70, TileWishView.Working("x"))), run = drawing),
            Case("correction of a finished tile has failed", "work t", tiles = listOf(tile("t", 70, TileWishView.Failed("x")))),
            Case("finished while closed", "done c", cards = listOf(card("c", 70))),
            Case("result beats a stale request", "done c", listOf(tile("t", null, waiting)), listOf(card("c", 70))),
            Case("finished tile hides no request that failed", "work t", listOf(tile("a", 90), tile("t", null, TileWishView.Failed("x")))),
            Case("two cards", "done b", cards = listOf(card("a", 70), card("b", 80))),
            Case("answered", "done a", cards = listOf(card("a", 70), card("b", 80)), answered = setOf("b@80000")),
            Case("changed again after an answer", "done b", cards = listOf(card("b", 90)), answered = setOf("b@80000")),
            Case("result removed", "own", answered = setOf("b@80000")),
            Case("older than this device looks", "own", cards = listOf(card("c", 5))),
        ).forEach { case ->
            val middle = askMiddle(CustomTilesView(case.tiles, unnamed = case.unnamed), case.cards, case.run, case.answered, at(10))
            assertEquals(case.middle, middle.told(), case.name)
        }
    }

    @Test
    fun aRequestChangesTheTileChosenOnTheCardUnlessAMadeCardIsOnShow() {
        val chosen = tile("mine", 70)
        val madeCard = AskMiddle.Finished(AskResult.Card(card("c", 80), at(80)))
        assertEquals(null, askSubject(AskMiddle.Own, null)?.id)
        assertEquals("mine", askSubject(AskMiddle.Own, chosen)?.id)
        assertEquals("c", askSubject(madeCard, chosen)?.id)
        assertEquals(null, askSubject(AskMiddle.Own, tile("undrawn", null))?.id)
        val ofAUsedCard = tile("used", null).copy(setup = TileSetup())
        assertEquals("used", askSubject(AskMiddle.Own, ofAUsedCard)?.id)
        val builtin = AskResult.Builtin("sky", "Weather, my way:")
        assertEquals("sky", askSubject(AskMiddle.Own, null, builtin)?.id)
        assertEquals("c", askSubject(madeCard, null, builtin)?.id)
    }

    @Test
    fun aPlanStandsInTheMiddleUntilANewerCardIsMade() {
        val planned = card("p", 50, TileWishView.Planned("a weekend", at(60), CardPlan()), laidOut = false)
        val nothing = CustomTilesView(emptyList())
        fun middle(made: Long, run: TileRun? = null) = askMiddle(nothing, listOf(planned, card("c", made)), run, emptySet(), at(10))

        assertEquals("plan p", middle(made = 55).told())
        assertEquals("done c", middle(made = 70).told())
        assertEquals("plan p", middle(made = 70, TileRun.Drawing("p", "agent", at(60))).told())
        assertEquals(null, askSubject(middle(made = 55), tile("mine", 70)))
    }

    @Test
    fun wordsTypedUnderAPlanDrawItWithoutTheStruckCells() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val drawn = mutableListOf<Pair<Set<String>, String>>()
        val started = mutableListOf<String>()
        var refuses = true
        val cards = object : CustomCards by agent.customCards {
            override val cards = MutableStateFlow(listOf(card("p", 50, TileWishView.Planned("a weekend", at(60), CardPlan()), laidOut = false)))

            override suspend fun drawPlan(card: String, struck: Set<String>, words: String) {
                if (refuses) throw ClientError.Offline
                drawn += struck to words
            }
        }
        val tiles = object : CustomTiles by agent.customTiles {
            override val tileAgentHost = object : TileAgentHost by checkNotNull(agent.customTiles.tileAgentHost) {
                override suspend fun start(tile: String, agent: String): Boolean {
                    started += tile
                    return true
                }
            }
        }
        val state = closing(AskState(agent, tiles, cards, DemoClock()))
        state.strike("p", "p-tide")
        state.strike("p", "steps")
        state.strike("p", "steps")
        state.type("", " and the tide ")

        state.send("", null, "Mine", CardMakeup.MIX, agent = "claude")
        runCurrent()
        assertEquals("and the tide", state.draft(""))
        assertEquals(emptyList(), started)

        refuses = false
        state.send("", null, "Mine", CardMakeup.MIX, agent = "claude")
        runCurrent()
        assertEquals(listOf(setOf("p-tide") to "and the tide"), drawn)
        assertEquals("", state.draft(""))
        assertEquals(listOf("p"), started)
    }

    @Test
    fun typedTextAndAnswersOutliveARestart() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        fun open() = closing(AskState(agent, agent.customTiles, agent.customCards, DemoClock()))
        val first = open()
        first.type("", "a clock")
        first.type("0a", "for the room")
        first.answer(AskResult.Card(card("gone", 1), at(1)))
        first.answer(AskResult.Card(card("also", 2), at(2)))
        runCurrent()

        val second = open()
        runCurrent()
        assertEquals("a clock", second.draft(""))
        assertEquals("for the room", second.draft("0a"))
        assertEquals(listOf("also@2000"), agent.model.value.config.answered_asks)
    }

    @Test
    fun sendingClearsAndARefusedSendGivesTheTextBack() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val tiles = Refusing(agent.customTiles)
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "a clock")
        runCurrent()

        tiles.refusal = ClientError.Offline
        state.send("", null, "Mine", CardMakeup.MIX)
        runCurrent()
        assertEquals("a clock", state.draft(""))
        assertEquals("a clock", agent.model.value.config.ask_drafts[""])

        tiles.refusal = null
        state.send("", null, "Mine", CardMakeup.MIX)
        state.send("", null, "Mine", CardMakeup.MIX)
        runCurrent()
        assertEquals("", state.draft(""))
        assertEquals(null, agent.model.value.config.ask_drafts[""])
        assertEquals(listOf("a clock"), tiles.asked)
    }
}
