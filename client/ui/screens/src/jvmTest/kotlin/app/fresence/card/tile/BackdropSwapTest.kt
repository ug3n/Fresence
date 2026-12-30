package app.fresence.card.tile

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.motion.LocalTileMotion
import app.fresence.model.WidgetView
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.traceFrames
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.intercept.Interceptor
import coil3.size.Precision
import fresence.content.v1.Background
import fresence.content.v1.ElementRef
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.RecentTrack
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val FRAMES = 150
private const val SHOWN = -1
private const val COVER_PX = 64
private const val EDGE_X = 0.97f
private const val NO_PLATE = 0.03f
private const val PLATE = 0.3f
private const val APART = 0.06f
private const val STILL = 0.01f
private const val SOLID_HASH_BYTES = 25
private const val DONE = 0.97f
private const val IN_THE_HOLD = 4
private const val MID_SLIDE = 22
private const val LATE = 25
private const val PAST_THE_LIMIT = 70
private const val MID_FADE = 12
private const val LONG_FRAME_MS = 900L
private const val HALF_SECOND_MS = 500L

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class BackdropSwapTest {
    private val now = Instant.parse("2026-10-03T12:00:00Z")
    private val row = Place(col = 0, row = 0, cols = 4, rows = 1)
    private val coverBackground = Background(element = ElementRef(element = MEDIA_ELEMENT))
    private val gameBackground = Background(element = ElementRef(element = GAME_ELEMENT))
    private val player = tile(WidgetKind.MEDIA, row).copy(background = coverBackground)
    private val clock = tile(WidgetKind.CLOCK, row).copy(background = coverBackground)
    private val gameClock = clock.copy(background = gameBackground)
    private val photoClock = clock.copy(background = Background(live = Kind.KIND_PHOTO))
    private val clipClock = clock.copy(background = Background(live = Kind.KIND_CLIP))

    private val red get() = solid("red", 0xFFFF0000.toInt())
    private val blue get() = solid("blue", 0xFF0000FF.toInt())

    private fun solid(name: String, color: Int): String {
        val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, "tools/build/gradle").isFile }
        val file = File(File(root, "unsynced/backdrop-swap-test").apply { mkdirs() }, "$name.png")
        Surface.makeRasterN32Premul(COVER_PX, COVER_PX).use { surface ->
            surface.canvas.clear(color)
            file.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        return file.path
    }

    private fun song(title: String, art: String) = Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = title, artist = "Artist", art_url = art)

    private fun clockElements(block: ElementsBuilder.() -> Unit) = elements {
        timeZone(0)
        block()
    }

    private fun plays(title: String, art: String) = listOf(player).views(elements { media(song(title, art)) })

    private fun clockOver(title: String, art: String) = listOf(clock).views(clockElements { media(song(title, art)) })

    private fun clockOver(game: String, art: GameArt?) = listOf(gameClock).views(clockElements { game(Game(id = game, name = game, art = art)) })

    private fun swap(
        vararg shows: Pair<Int, List<WidgetView>>,
        heldBackdrop: String? = null,
        heldUntil: Int = 0,
        photos: Map<Int, String?> = emptyMap(),
        longFrames: Map<Int, Long> = emptyMap(),
        check: ComposeUiTest.(FrameTrace) -> Unit,
    ) = runComposeUiTest {
        val gate = CompletableDeferred<Unit>()
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context)
                .fetcherCoroutineContext(Dispatchers.Unconfined)
                .decoderCoroutineContext(Dispatchers.Unconfined)
                .components {
                    add(
                        Interceptor { chain ->
                            if (chain.request.data == heldBackdrop && chain.request.precision != Precision.INEXACT) gate.await()
                            chain.proceed()
                        },
                    )
                }
                .build()
        }
        try {
            val shown = mutableStateOf(shows.first().second)
            val photo = mutableStateOf(photos[SHOWN])
            val busyMs = mutableLongStateOf(0L)
            val tracing = mutableStateOf(false)
            val frameTimes = mutableListOf<Long>()
            setContent {
                val busy = busyMs.longValue
                SideEffect {
                    if (busy > 0L) mainClock.scheduler.advanceTimeBy(busy)
                    busyMs.longValue = 0L
                }
                if (tracing.value) LaunchedEffect(Unit) { while (true) withFrameMillis { frameTimes += it } }
                TileTime(now) {
                    CompositionLocalProvider(LocalTileMotion provides true) {
                        MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, photo.value, null, Modifier.width(336.dp)) }
                    }
                }
            }
            waitForIdle()
            mainClock.autoAdvance = false
            tracing.value = longFrames.isNotEmpty()
            val trace = traceFrames(FRAMES, pixels = true) { frame ->
                shows.drop(1).firstOrNull { it.first == frame }?.let { shown.value = it.second }
                if (frame in photos) photo.value = photos[frame]
                if (frame == heldUntil) gate.complete(Unit)
                longFrames[frame]?.let { busyMs.longValue = it }
            }
            val longest = frameTimes.zipWithNext { a, b -> b - a }.maxOrNull() ?: 0L
            assertTrue(longest >= (longFrames.values.maxOrNull() ?: 0L), "the longest frame took $longest ms, the test meant a long one")
            check(trace)
        } finally {
            SingletonImageLoader.reset()
        }
    }

    private fun ComposeUiTest.art(): Rect = onNode(SemanticsMatcher.expectValue(TileSlot, "art"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun FrameTrace.edge(): List<Color> = images.map { it[(size.first * EDGE_X).toInt(), size.second / 2] }

    private fun FrameTrace.firstShare() = edge().let { shots -> shots.map { it.red / shots.first().red } }

    private fun FrameTrace.assertNoPlate() {
        val plate = edge().map { it.green }
        assertTrue(plate.max() < NO_PLATE, "the plate shows through the backdrop: $plate")
    }

    private fun FrameTrace.assertSmooth() = assertNoPop("backdrop", Rect(size.first * EDGE_X, 0f, size.first.toFloat(), size.second.toFloat()))

    private fun FrameTrace.assertKept() {
        val shares = firstShare()
        assertTrue(shares.all { abs(it - 1f) < STILL }, "the backdrop changed: $shares")
        assertNoPlate()
    }

    private fun FrameTrace.assertBecameBlue() {
        val last = edge().last()
        assertTrue(last.red < NO_PLATE && last.green < NO_PLATE && last.blue > PLATE, "the new backdrop never came: $last")
    }

    private fun FrameTrace.assertBackdropGoesWithTheCover(art: Rect) {
        val y = art.center.y.toInt()
        val xs = art.left.toInt() + 1 until art.right.toInt() - 1
        val cover = images.map { image -> xs.map { image[it, y].blue }.average().toFloat() }
        val shots = edge()
        val backdrop = shots.map { it.blue / shots.last().blue }
        assertTrue(cover.last() > DONE, "the cover never came: $cover")
        val apart = cover.zip(backdrop) { a, b -> abs(a - b) }
        assertTrue(apart.max() < APART, "the backdrop is ${apart.max()} away from the cover: $cover, $backdrop")
    }

    @Test
    fun theBackdropOfTheMusicTileIsAsFarAsItsCoverInEveryFrame() = swap(0 to plays("One", red), 0 to plays("Two", blue)) { trace ->
        trace.assertBackdropGoesWithTheCover(art())
        trace.assertNoPlate()
        trace.assertSmooth()
    }

    @Test
    fun goingBackMidSlideTakesTheBackdropBackWithTheCover() = swap(
        0 to plays("One", red),
        0 to plays("Two", blue),
        MID_SLIDE to plays("One", red),
    ) { trace ->
        assertTrue(trace.firstShare().min() < DONE, "the change never started")
        assertTrue(trace.firstShare().last() > DONE, "the first backdrop did not come back")
        trace.assertNoPlate()
        trace.assertSmooth()
    }

    @Test
    fun twoSongsOfOneAlbumAndThenAnotherCoverNeverShowThePlate() = swap(
        0 to plays("One", red),
        0 to plays("Two", red),
        MID_SLIDE to plays("Three", blue),
    ) { trace ->
        trace.assertNoPlate()
        trace.assertSmooth()
        trace.assertBecameBlue()
    }

    @Test
    fun aCoverAddressThatComesInTheHoldMovesTheBackdropWithTheCover() = swap(
        0 to plays("One", red),
        0 to plays("Two", ""),
        IN_THE_HOLD to plays("Two", blue),
    ) { trace ->
        trace.assertBackdropGoesWithTheCover(art())
        trace.assertNoPlate()
        trace.assertSmooth()
    }

    @Test
    fun aBackdropThatDecodesSlowerThanTheCoverHoldsTheCoverToo() = swap(
        0 to plays("One", red),
        0 to plays("Two", blue),
        heldBackdrop = blue,
        heldUntil = LATE,
    ) { trace ->
        trace.assertBackdropGoesWithTheCover(art())
        trace.assertNoPlate()
        trace.assertSmooth()
    }

    @Test
    fun aClockOverTheCoverKeepsItWhenTheSameSongLosesItsAddress() = swap(0 to clockOver("One", red), 0 to clockOver("One", "")) { trace -> trace.assertKept() }

    @Test
    fun aClockOverTheCoverKeepsItWhenAnotherAddressOfTheSameSongFails() =
        swap(0 to clockOver("One", red), 0 to clockOver("One", "/nowhere/cover.png")) { trace -> trace.assertKept() }

    @Test
    fun aClockOverTheCoverWaitsForTheAddressOfTheNextSong() = swap(
        0 to clockOver("One", red),
        0 to clockOver("Two", ""),
        LATE to clockOver("Two", blue),
    ) { trace ->
        trace.assertNoPlate()
        trace.assertSmooth()
        trace.assertBecameBlue()
    }

    @Test
    fun aClockOverTheCoverLeavesToThePlateWhenTheNextSongHasNoneWithinTheLimit() = swap(
        0 to clockOver("One", red),
        0 to clockOver("Two", ""),
    ) { trace ->
        val shares = trace.firstShare().zip(trace.edge()) { share, shot -> share to shot.green }
        assertTrue(shares.take(LATE).all { it.second < NO_PLATE }, "the backdrop left before the limit: $shares")
        assertTrue(trace.edge().last().green > PLATE, "the first song's cover stayed: $shares")
        trace.assertSmooth()
    }

    @Test
    fun aCoverThatComesPastTheLimitFadesInOverThePlate() = swap(
        0 to clockOver("One", red),
        0 to clockOver("Two", ""),
        PAST_THE_LIMIT to clockOver("Two", blue),
    ) { trace ->
        trace.assertSmooth()
        trace.assertBecameBlue()
    }

    @Test
    fun aClockOverTheCoverFadesToThePlateWhenPlaybackEnds() = swap(
        0 to clockOver("One", red),
        0 to listOf(clock).views(
            clockElements { media(Media(kind = MediaKind.MEDIA_KIND_MUSIC, recent = listOf(RecentTrack(title = "One", ended_at = now.toWire())))) },
        ),
    ) { trace ->
        assertTrue(trace.edge().last().green > PLATE, "the backdrop of an ended song stayed")
        trace.assertSmooth()
    }

    @Test
    fun aGameThatLosesItsArtForAReadingKeepsTheBackdrop() =
        swap(0 to clockOver("chess", GameArt(hero = red)), 0 to clockOver("chess", null)) { trace -> trace.assertKept() }

    @Test
    fun aGameThatLosesItsHeroDoesNotStepDownToTheHeader() = swap(
        0 to clockOver("chess", GameArt(hero = red, header_ = blue)),
        0 to clockOver("chess", GameArt(header_ = blue)),
    ) { trace -> trace.assertKept() }

    private val screen = tile(WidgetKind.MEDIA, Place(col = 0, row = 0, cols = 2, rows = 2))

    private fun watches(title: String, art: String) = listOf(screen).views(
        elements { media(Media(kind = MediaKind.MEDIA_KIND_VIDEO, playing = true, title = title, artist = "Channel", art_url = art, player = "youtube")) },
    )

    private fun ComposeUiTest.frame(): Rect = onNode(SemanticsMatcher.expectValue(TileSlot, "frame"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun FrameTrace.middle(frame: Rect): List<Color> = images.map { it[frame.center.x.toInt(), frame.center.y.toInt()] }

    private fun FrameTrace.assertFrameKeptRed(frame: Rect) {
        val shots = middle(frame)
        assertTrue(shots.all { it.red > DONE && it.blue < NO_PLATE }, "the picture of the video changed: $shots")
    }

    private fun FrameTrace.assertFrameFadedToBlue(frame: Rect) {
        val shots = middle(frame)
        assertTrue(shots.all { it.red + it.blue > DONE }, "the picture of the video went blank: $shots")
        assertTrue(shots.last().blue > DONE, "the new picture never came: $shots")
        assertNoPop("video", frame)
    }

    @Test
    fun anotherAddressOfTheSameVideoFadesOverTheShownPicture() =
        swap(0 to watches("One", red), 0 to watches("One", blue), heldBackdrop = blue, heldUntil = LATE) { trace -> trace.assertFrameFadedToBlue(frame()) }

    @Test
    fun aVideoThatLosesItsAddressKeepsThePicture() = swap(0 to watches("One", red), 0 to watches("One", "")) { trace -> trace.assertFrameKeptRed(frame()) }

    @Test
    fun aVideoWhoseNewAddressFailsKeepsThePicture() =
        swap(0 to watches("One", red), 0 to watches("One", "/nowhere/cover.png")) { trace -> trace.assertFrameKeptRed(frame()) }

    @Test
    fun anotherVideoStillChangesThePicture() = swap(0 to watches("One", red), 0 to watches("Two", blue)) { trace ->
        assertTrue(trace.middle(frame()).last().blue > DONE, "the picture of the next video never came")
    }

    private fun clockOverPhoto(id: String, hash: ByteString = ByteString.EMPTY) =
        listOf(photoClock).views(clockElements { photo(photoOf(id, now + 1.hours).copy(thumbhash = hash)) })

    private fun clockOverClip(id: String, hash: ByteString) = listOf(clipClock).views(clockElements { clip(clipOf(id, now + 1.hours).copy(thumbhash = hash)) })

    private fun solidHash(vararg head: Int) = ByteArray(SOLID_HASH_BYTES) { head.getOrElse(it) { 0 }.toByte() }.toByteString()

    private val redHash get() = solidHash(0xD5, 0xFB, 0x03, 0x07, 0x00)
    private val blueHash get() = solidHash(0x15, 0x00, 0x02, 0x07, 0x00)

    @Test
    fun theNextPhotoWhoseFileComesLateReplacesTheFirstWithoutThePlate() = swap(
        0 to clockOverPhoto("a"),
        0 to clockOverPhoto("b"),
        photos = mapOf(SHOWN to red, 0 to null, LATE to blue),
    ) { trace ->
        trace.assertNoPlate()
        trace.assertSmooth()
        trace.assertBecameBlue()
    }

    @Test
    fun aPhotoThatIsGoneFadesToThePlate() = swap(
        0 to clockOverPhoto("a"),
        0 to listOf(photoClock).views(clockElements { }),
        photos = mapOf(SHOWN to red, 0 to null),
    ) { trace ->
        assertTrue(trace.edge().last().green > PLATE, "the backdrop of a photo that is gone stayed")
        trace.assertSmooth()
    }

    @Test
    fun theNextClipFadesInOverTheFirstWithoutThePlate() = swap(
        0 to clockOverClip("a", redHash),
        0 to clockOverClip("b", blueHash),
    ) { trace ->
        trace.assertNoPlate()
        trace.assertSmooth()
        trace.assertBecameBlue()
    }

    @Test
    fun anotherGameWhoseArtComesLateReplacesTheFirstWithoutThePlate() = swap(
        0 to clockOver("chess", GameArt(hero = red)),
        0 to clockOver("go", null),
        LATE to clockOver("go", GameArt(hero = blue)),
    ) { trace ->
        trace.assertNoPlate()
        trace.assertSmooth()
        trace.assertBecameBlue()
    }

    @Test
    fun theFirstArtOfAGameThatComesLateFadesInOverThePlate() = swap(
        0 to clockOver("go", null),
        LATE to clockOver("go", GameArt(hero = blue)),
    ) { trace ->
        trace.assertSmooth()
        trace.assertBecameBlue()
    }

    @Test
    fun aPhotoStillLoadingOnAColdStartFadesInOverThePlate() = swap(
        0 to clockOverPhoto("a"),
        photos = mapOf(SHOWN to null, LATE to blue),
    ) { trace ->
        trace.assertSmooth()
        trace.assertBecameBlue()
    }

    @Test
    fun aPhotoNotDownloadedYetHasItsBlurBehindTheTileUntilTheFileFadesInOverIt() = swap(
        0 to clockOverPhoto("a", redHash),
        photos = mapOf(SHOWN to null, LATE to blue),
    ) { trace ->
        val waiting = trace.edge()[LATE - 1]
        assertTrue(waiting.red > PLATE && waiting.green < NO_PLATE && waiting.blue < NO_PLATE, "no blur before the file: $waiting")
        trace.assertNoPlate()
        trace.assertSmooth()
        trace.assertBecameBlue()
    }

    @Test
    fun aSongThatIsBackRightAfterALongFrameNeverLeft() = swap(
        0 to plays("One", red),
        0 to plays("Two", blue),
        IN_THE_HOLD to plays("One", red),
        longFrames = mapOf(2 to HALF_SECOND_MS),
    ) { trace -> trace.assertKept() }

    @Test
    fun aLongFrameInAFadeDoesNotCutIt() = swap(
        0 to clockOver("chess", GameArt(hero = red)),
        0 to clockOver("go", GameArt(hero = blue)),
        longFrames = mapOf(MID_FADE to HALF_SECOND_MS),
    ) { trace ->
        trace.assertSmooth()
        trace.assertBecameBlue()
    }

    @Test
    fun aLongFrameInASlideDoesNotCutIt() = swap(
        0 to plays("One", red),
        0 to plays("Two", blue),
        longFrames = mapOf(MID_FADE to LONG_FRAME_MS),
    ) { trace ->
        trace.assertBackdropGoesWithTheCover(art())
        trace.assertNoPlate()
        trace.assertSmooth()
    }
}
