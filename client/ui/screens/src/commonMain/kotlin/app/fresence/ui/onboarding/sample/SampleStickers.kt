package app.fresence.ui.onboarding.sample

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.sticker.ExchangeFace
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.FeedEntry
import app.fresence.model.GridPoint
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.Stroke
import app.fresence.model.packStrokes
import app.fresence.model.toWire
import app.fresence.ui.resources.Res
import fresence.content.v1.Content
import fresence.content.v1.Ink
import fresence.content.v1.Note
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.ByteString
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val HEART_POINTS = 24
private const val EXCHANGE_SEED = 231

fun sampleStickerId(seed: Int) = sampleBytes(seed).substring(0, STICKER_ID_BYTES)

// Only the demo builds of the apps call these two: the web demo shows what has shipped.
fun AppModel.withSampleExchange(now: Instant): AppModel {
    val question = listOf(note("your view now?", Ink.INK_BLACK))
    val asked = sampleNote(EXCHANGE_SEED, Sample.maya, Sample.theo, now, 5.minutes, Paper.PAPER_YELLOW, question)
    return copy(feed = feed + (Sample.friends to feed[Sample.friends].orEmpty() + asked))
}

fun CoroutineScope.sampleExchanges(): StateFlow<Map<ByteString, ExchangeFace>> {
    val id = sampleStickerId(EXCHANGE_SEED)
    val faces = MutableStateFlow(mapOf(id to ExchangeFace()))
    launch {
        faces.value = mapOf(id to ExchangeFace(sender = SampleImages.mountains.decoded(), friend = SampleImages.ferrisWheel.decoded()))
    }
    return faces
}

private suspend fun SampleImage.decoded(): ImageBitmap = withContext(DecodeDispatchers.decode) {
    Res.readBytes("files/$file").decodeToImageBitmap()
}

fun sampleNote(seed: Int, by: AccountId, on: AccountId, now: Instant, ago: Duration, paper: Paper, items: List<StickerItem>) = noteEntry(
    by,
    on,
    Sticker(id = sampleStickerId(seed), made_at = (now - ago - 1.minutes).toWire(), paper = paper, items = items),
    seq = seed.toLong(),
    at = now - ago,
)

fun noteEntry(by: AccountId, on: AccountId, sticker: Sticker, seq: Long, at: Instant) = FeedEntry(
    author = by,
    slot = sticker.id,
    seq = seq,
    firstSeq = seq,
    receivedAt = at,
    firstReceivedAt = at,
    content = Content(note = Note(target = on.bytes, sticker = sticker)),
    pending = false,
)

private fun note(text: String, ink: Ink, y: Int = 420, tilt: Int = -4) =
    StickerItem(ink = ink, text = StickerText(text, x = 120, y = y, size = 180, tilt = tilt))

private fun drawing(ink: Ink, vararg strokes: Stroke) = StickerItem(ink = ink, strokes = packStrokes(strokes.toList()))

private val heart = Stroke(
    14,
    (0..HEART_POINTS).map { i ->
        val t = i * 2 * kotlin.math.PI / HEART_POINTS
        val x = 16 * kotlin.math.sin(t).let { it * it * it }
        val y = 13 * kotlin.math.cos(t) - 5 * kotlin.math.cos(2 * t) - 2 * kotlin.math.cos(3 * t) - kotlin.math.cos(4 * t)
        GridPoint((720 + x * 9).toInt(), (720 - y * 9).toInt())
    },
)

private val underline = Stroke(10, listOf(GridPoint(120, 640), GridPoint(380, 660), GridPoint(620, 630)))

private val smile = Stroke(12, listOf(GridPoint(300, 600), GridPoint(400, 700), GridPoint(600, 700), GridPoint(700, 600)))

// The Friends room's notes on Theo and on the own account, in the order the server took them.
fun sampleStickerFeed(now: Instant): List<FeedEntry> = listOf(
    sampleNote(201, Sample.maya, Sample.theo, now, 5.hours, Paper.PAPER_BLUE, listOf(note("gg", Ink.INK_BLACK), drawing(Ink.INK_RED, heart))),
    sampleNote(202, Sample.jonas, Sample.theo, now, 2.hours, Paper.PAPER_GREEN, listOf(note("rematch?", Ink.INK_BLUE, tilt = 6))),
    sampleNote(
        203,
        Sample.me,
        Sample.theo,
        now,
        20.minutes,
        Paper.PAPER_YELLOW,
        listOf(note("sleep!", Ink.INK_BLACK), drawing(Ink.INK_BLACK, underline)),
    ),
    sampleNote(211, Sample.theo, Sample.me, now, 3.hours, Paper.PAPER_PINK, listOf(note("ship it", Ink.INK_BLACK, y = 300), drawing(Ink.INK_RED, smile))),
    sampleNote(212, Sample.maya, Sample.me, now, 40.minutes, Paper.PAPER_YELLOW, listOf(note("lunch?", Ink.INK_GREEN))),
)

// The first home's one note, Maya's on Theo.
fun firstHomeStickerFeed(now: Instant): List<FeedEntry> = listOf(
    sampleNote(302, Sample.maya, Sample.theo, now, 2.hours, Paper.PAPER_BLUE, listOf(note("gg", Ink.INK_BLACK), drawing(Ink.INK_RED, heart))),
)
