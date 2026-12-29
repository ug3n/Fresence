package app.fresence.ui.room.sticker

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.sticker.ExchangeFace
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.FeedEntry
import app.fresence.model.MediaId
import app.fresence.model.toWire
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.StickerUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.noteEntry
import app.fresence.ui.onboarding.sample.regularModel
import app.fresence.ui.onboarding.sample.sampleStickerId
import app.fresence.ui.rooms.roomUi
import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Exchange
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Photo
import fresence.content.v1.PhotoAnswer
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Instant

private val Noon = Instant.parse("2026-12-30T12:00:00Z")
private val STICKER = sampleStickerId(400)
private val ASKED = bytes(16, 1)
private val ANSWERED = bytes(16, 2)

private fun bytes(size: Int, fill: Int): ByteString = ByteArray(size) { fill.toByte() }.toByteString()

private fun photo(id: ByteString) = Photo(media_id = id, key = bytes(32, 7))

private fun asked(by: AccountId, on: AccountId, photo: ByteString): FeedEntry {
    val words = StickerItem(ink = Ink.INK_BLACK, text = StickerText("your view?", 100, 400, 150))
    val entry = noteEntry(by, on, Sticker(id = STICKER, made_at = Noon.toWire(), paper = Paper.PAPER_YELLOW, items = listOf(words)), seq = 900, at = Noon)
    return entry.copy(content = Content(note = checkNotNull(entry.content.note).copy(exchange = Exchange(photo(photo)))))
}

private fun answered(asker: AccountId, by: AccountId): FeedEntry = asked(by, asker, ANSWERED).copy(
    slot = bytes(16, 9),
    seq = 901,
    content = Content(answer = Answer(author = asker.bytes, sticker = STICKER, photo = PhotoAnswer(photo(ANSWERED)))),
)

private fun model(onDevice: List<ByteString>, vararg entries: FeedEntry): AppModel {
    val base = regularModel(Noon)
    return base.copy(
        feed = base.feed + (Sample.friends to base.feed[Sample.friends].orEmpty() + entries),
        media = base.media.copy(files = onDevice.associate { MediaId(it) to it.hex() }),
    )
}

private fun sticker(model: AppModel, owner: AccountId): StickerUi = checkNotNull(roomUi(model, Sample.friends, Noon)).cards
    .filterIsInstance<PersonUi>().single { it.account == owner }.stickers.single { it.sticker.id == STICKER }

private class Faces(scope: TestScope, first: AppModel) {
    val model = MutableStateFlow(first)
    val images = mutableMapOf<ByteString, ImageBitmap>()
    private val seen = Channel<Map<ByteString, ExchangeFace>>(Channel.UNLIMITED)

    init {
        scope.backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            exchangeFaces(model) { ref -> images.getOrPut(ref.id.bytes) { ImageBitmap(1, 1) } }.collect { seen.send(it) }
        }
    }

    suspend fun next(): ExchangeFace = seen.receive().getValue(STICKER)

    suspend fun next(change: AppModel): ExchangeFace {
        model.value = change
        return next()
    }
}

private val phoneless = FrontActions(viewfinder = false)

class ExchangeFacesTest {
    @Test
    fun aFriendsQuestionStaysClosedAndAsksForAPhone() = runTest {
        val closed = model(emptyList(), asked(Sample.maya, Sample.me, ASKED))
        val note = sticker(closed, Sample.me)

        assertEquals(ExchangeFace(asked = true), note.exchange)
        assertEquals(ExchangeFace(asked = true), Faces(this, closed).next())
        assertEquals(true, phoneless.answersFromPhone(note))
    }

    @Test
    fun anAnsweredExchangeOpensBothPhotosAtOnceAndAsksForNothingWhileTheyLoad() = runTest {
        val entries = arrayOf(asked(Sample.maya, Sample.me, ASKED), answered(Sample.maya, Sample.me))
        val loading = model(listOf(ANSWERED), *entries)
        val faces = Faces(this, loading)
        val note = sticker(loading, Sample.me)

        assertEquals(ExchangeFace(asked = true, answered = true), note.exchange)
        assertEquals(false, phoneless.answersFromPhone(note))
        val mineFirst = faces.next()
        assertNull(mineFirst.sender)
        assertSame(faces.images.getValue(ANSWERED), assertNotNull(mineFirst.friend))

        val opened = faces.next(model(listOf(ANSWERED, ASKED), *entries))

        assertSame(faces.images.getValue(ASKED), assertNotNull(opened.sender))
        assertSame(faces.images.getValue(ANSWERED), assertNotNull(opened.friend))
    }

    @Test
    fun myQueuedAnswerShowsToMeAloneAndTheFriendsPhotoStaysClosed() = runTest {
        val onDevice = listOf(ASKED, ANSWERED)
        val mine = Faces(this, model(onDevice, asked(Sample.maya, Sample.me, ASKED), answered(Sample.maya, Sample.me).copy(pending = true))).next()
        assertNull(mine.sender)
        assertNotNull(mine.friend)

        val loading = Faces(this, model(listOf(ANSWERED), asked(Sample.maya, Sample.theo, ASKED), answered(Sample.maya, Sample.theo))).next()
        assertEquals(ExchangeFace(), loading)
    }

    @Test
    fun myOwnPhotoStaysOnTheStickerWhileItIsSentUnderANewId() = runTest {
        val queued = bytes(8, 3)
        val faces = Faces(this, model(listOf(queued), asked(Sample.me, Sample.theo, queued)))
        val waiting = faces.next()
        val drawn = assertNotNull(waiting.sender)
        assertEquals(true, waiting.mine)
        assertNull(waiting.friend)

        val sent = faces.next(model(emptyList(), asked(Sample.me, Sample.theo, ASKED)))
        assertSame(drawn, sent.sender)

        val downloaded = faces.next(model(listOf(ASKED), asked(Sample.me, Sample.theo, ASKED)))
        assertSame(faces.images.getValue(ASKED), downloaded.sender)
    }
}
