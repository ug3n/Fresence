package app.fresence.desktop.api

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.LiveValues
import app.fresence.desktop.tempDir
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.MediaId
import app.fresence.model.MediaState
import app.fresence.model.MemberCard
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.protocol.ApiReply
import app.fresence.protocol.ApiTile
import app.fresence.protocol.ProtocolJson
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Incognito
import fresence.content.v1.Photo
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.TextTile
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource

private const val PICTURES = """{"get":{"pictures":true}}"""
private val note = noteSaying("Back at six")
private val SETTLE = 200.milliseconds

private val AFTER_A_CHANGE = 700.milliseconds

private fun noteSaying(text: String, id: String = "note", col: Int = 0) =
    Widget(id = id, place = Place(col = col, cols = 2, rows = 1), text = TextTile(text = text))

private class Pictures(private val answer: suspend (nth: Int) -> TileDrawing = ::drawing) {
    val time = TestTimeSource()
    val dir = tempDir("pictures")
    val looks = CopyOnWriteArrayList<TileLook>()

    @Volatile var dark = false
    val store = PictureStore(
        { dir },
        CoroutineScope(Dispatchers.Default),
        SilentLog,
        { dark },
        draw = { look, _ ->
            looks += look
            answer(looks.size)
        },
        time = time,
    )

    val draws: Int get() = looks.size

    val texts: List<String?> get() = looks.map { it.view.widget.text?.text }

    fun files(): List<String> = Files.list(dir).use { files -> files.map(Path::toString).toList() }
}

private fun drawing(nth: Int, missing: Boolean = false) = TileDrawing(byteArrayOf(nth.toByte()), 1, 1, readsTime = false, missing = missing)

private class MovingClock(@Volatile var at: Instant) : Clock {
    override fun now(): Instant = at
}

private suspend fun Client.tiles(): List<ApiTile> =
    ProtocolJson.decodeFromString(ApiReply.serializer(), checkNotNull(ask(PICTURES))).ok?.rooms.orEmpty()[0].people[1].tiles

private suspend fun Client.askUntil(done: (List<ApiTile>) -> Boolean): List<ApiTile> {
    lateinit var tiles: List<ApiTile>
    await {
        tiles = tiles()
        done(tiles)
    }
    return tiles
}

private suspend fun Client.pictured(): List<ApiTile> = askUntil { tiles -> tiles.isNotEmpty() && tiles.all { it.picture != null } }

private suspend fun Client.askAndSettle(): List<ApiTile> {
    val tiles = tiles()
    stayQuiet(SETTLE)
    return tiles
}

private suspend fun stayQuiet(time: kotlin.time.Duration) {
    withTimeoutOrNull(time) { awaitCancellation() }
}

class ApiPicturesTest {
    @Test
    fun aTileIsDrawnOnlyWhenPicturesAreAskedFor() {
        val pictures = Pictures()

        served(start = model(theirCard(note)), pictures = pictures.store) {
            Client(path).use { plain ->
                plain.ask("""{"get":{}}""")
                plain.ask("""{"get":{"scenes":true}}""")
                assertFalse(checkNotNull(plain.ask("""{"watch":{}}""")).contains("\"picture\""))
                stayQuiet(SETTLE)
                assertEquals(0, pictures.draws)
            }

            Client(path).use { watching ->
                var line = checkNotNull(watching.ask("""{"watch":{"pictures":true}}"""))
                while ("\"picture\"" !in line) line = checkNotNull(watching.read())
                assertEquals(1, pictures.draws)
            }

            // A watcher that hung up is found out by the next line it cannot take, so that change may still be drawn.
            pictures.time += 1.minutes
            model.value = model(theirCard(noteSaying("Gone home")))
            stayQuiet(AFTER_A_CHANGE)
            val drawnByThen = pictures.draws
            assertTrue(drawnByThen <= 2)

            pictures.time += 1.minutes
            model.value = model(theirCard(noteSaying("Still gone")))
            stayQuiet(AFTER_A_CHANGE)
            assertEquals(drawnByThen, pictures.draws)
        }
    }

    @Test
    fun aTileIsDrawnOnceForEachChange() {
        val pictures = Pictures()

        served(start = model(theirCard(note)), pictures = pictures.store) {
            Client(path).use { client ->
                val first = checkNotNull(client.pictured().single().picture).path

                repeat(3) {
                    pictures.time += 1.minutes
                    assertEquals(first, client.askAndSettle().single().picture?.path)
                }
                assertEquals(1, pictures.draws)

                model.value = model(theirCard(noteSaying("Gone home")))
                val second = checkNotNull(client.askUntil { it.single().picture?.path != first }.single().picture).path

                assertEquals(2, pictures.draws)
                assertEquals(listOf(second), pictures.files())
            }
        }
    }

    @Test
    fun aTileThatKeepsChangingIsDrawnAtMostOnceInFiveSeconds() {
        val pictures = Pictures()
        val other = noteSaying("Door is open", id = "door", col = 2)

        served(start = model(theirCard(note)), pictures = pictures.store) {
            Client(path).use { client ->
                client.pictured()

                model.value = model(theirCard(noteSaying("one"), other))
                client.pictured()
                pictures.time += 4999.milliseconds
                model.value = model(theirCard(noteSaying("two"), other))
                client.askAndSettle()
                assertEquals(listOf<String?>("Back at six", "Door is open"), pictures.texts)

                pictures.time += 1.milliseconds
                client.askUntil { pictures.draws == 3 }
                assertEquals("two", pictures.texts.last())
            }
        }
    }

    @Test
    fun aCardThatGetsSealedTakesItsPictureAway() = aHiddenCardTakesItsPictureAway(theirCard(note).copy(sealed = true))

    @Test
    fun aFriendWhoGoesIncognitoTakesThePictureAway() = aHiddenCardTakesItsPictureAway(theirCard(note, incognito = Incognito(note = "asleep")))

    private fun aHiddenCardTakesItsPictureAway(hidden: MemberCard) {
        val pictures = Pictures()

        served(start = model(theirCard(note)), pictures = pictures.store) {
            Client(path).use { client ->
                client.pictured()

                model.value = model(hidden)

                await { pictures.files().isEmpty() }
                pictures.time += 1.minutes
                assertEquals(emptyList(), client.askAndSettle())
                assertEquals(1, pictures.draws)
            }
        }
    }

    @Test
    fun anExpiredPhotoTakesItsPictureAwayWithoutBeingAsked() {
        val pictures = Pictures()
        val clock = MovingClock(NOW_KOTLIN + 1.minutes)

        served(start = photoModel(file = "/cache/p.jpg"), clock = clock, pictures = pictures.store) {
            Client(path).use { client ->
                val shown = checkNotNull(client.pictured().single().picture).path

                clock.at += 2.hours

                await { !Files.exists(Path.of(shown)) }
                pictures.time += 1.minutes
                client.askAndSettle()
                val after = client.askAndSettle()
                assertTrue(after.none { it.picture?.path == shown })
                assertTrue(pictures.looks.drop(1).all { it.photoFile == null })
            }
        }
    }

    @Test
    fun aPhotoTileIsDrawnAgainOnceItsFileIsOnThisDevice() {
        val pictures = Pictures()

        served(start = photoModel(file = null), clock = MovingClock(NOW_KOTLIN + 1.minutes), pictures = pictures.store) {
            Client(path).use { client ->
                val empty = checkNotNull(client.pictured().single().picture).path

                model.value = photoModel(file = "/cache/p.jpg")
                pictures.time += 5.seconds
                client.askUntil { it.single().picture?.path != empty }

                assertEquals(listOf(null, "/cache/p.jpg"), pictures.looks.map { it.photoFile })
            }
        }
    }

    @Test
    fun switchingTheApiOffLeavesNoPictureOnDiskNotEvenOneStillBeingDrawn() {
        val slow = CompletableDeferred<Unit>()
        val pictures = Pictures { nth ->
            if (nth == 2) slow.await()
            drawing(nth)
        }

        served(start = model(theirCard(note)), pictures = pictures.store) {
            Client(path).use { client ->
                client.pictured()
                model.value = model(theirCard(noteSaying("Gone home")))
                pictures.time += 5.seconds
                client.askUntil { pictures.draws == 2 }
            }

            switch.value = false
            await { pictures.files().isEmpty() }
            slow.complete(Unit)
            stayQuiet(SETTLE)

            assertEquals(emptyList(), pictures.files())
        }
    }

    @Test
    fun aTileWhoseImageNeverLoadsHasAPictureAndIsDrawnAgainOnlyOnceAMinute() {
        val pictures = Pictures { drawing(it, missing = true) }

        served(start = model(theirCard(note)), pictures = pictures.store) {
            Client(path).use { client ->
                val first = checkNotNull(client.pictured().single().picture).path

                pictures.time += 59.seconds
                assertEquals(first, client.askAndSettle().single().picture?.path)
                assertEquals(1, pictures.draws)

                pictures.time += 1.seconds
                val second = client.askUntil { it.single().picture?.path != first }.single().picture?.path
                assertNotEquals(null, second)
                client.askAndSettle()
                assertEquals(2, pictures.draws)
            }
        }
    }

    @Test
    fun aPictureWithAMissingImageIsDrawnAgainAfterAMinute() {
        val pictures = Pictures { drawing(it, missing = it == 1) }

        served(start = model(theirCard(note)), pictures = pictures.store) {
            Client(path).use { client ->
                val first = checkNotNull(client.pictured().single().picture).path

                pictures.time += 1.minutes
                client.askUntil { it.single().picture?.path != first }

                pictures.time += 1.minutes
                client.askAndSettle()
                assertEquals(2, pictures.draws)
            }
        }
    }

    @Test
    fun anExpiredPhotoLeavesTheOtherTilesTheirPictures() {
        val pictures = Pictures()
        val clock = MovingClock(NOW_KOTLIN + 1.minutes)
        val beside = noteSaying("Back at six", col = 2)

        served(start = photoModel(file = "/cache/p.jpg", beside), clock = clock, pictures = pictures.store) {
            Client(path).use { client ->
                val before = client.pictured().associate { it.id to checkNotNull(it.picture).path }
                val photo = checkNotNull(before["shots"])
                val other = checkNotNull(before["note"])

                clock.at += 2.hours

                await { !Files.exists(Path.of(photo)) }
                assertTrue(Files.exists(Path.of(other)))
                assertEquals(other, client.askAndSettle().single { it.id == "note" }.picture?.path)
                assertTrue(pictures.looks.filter { it.view.widget.id == "note" }.all { it.photoFile == null })
            }
        }
    }

    @Test
    fun aPictureFollowsTheAppIntoTheDark() {
        val pictures = Pictures()

        served(start = model(theirCard(note)), pictures = pictures.store) {
            Client(path).use { client ->
                val light = checkNotNull(client.pictured().single().picture).path

                pictures.dark = true
                pictures.time += 5.seconds
                client.askUntil { it.single().picture?.path != light }

                assertEquals(listOf(false, true), pictures.looks.map { it.dark })
            }
        }
    }

    @Test
    fun aDarkLookIsDrawnDark() {
        val pictures = Pictures()
        served(start = model(theirCard(note)), pictures = pictures.store) {
            Client(path).use { it.pictured() }
        }
        val look = pictures.looks.first()

        val (light, dark) = runBlocking { listOf(false, true).map { brightness(drawTile(look.copy(dark = it), NOW_KOTLIN).png) } }

        assertTrue(dark < light - 0.2, "light $light, dark $dark")
    }

    @Test
    fun cloudEdgesInAPictureHaveNoStairSteps() {
        val drawn = runBlocking { drawTile(weatherLook(), NOW_KOTLIN) }

        val image = ImageIO.read(drawn.png.inputStream())
        val cloudsBesideTheText = (60 until 330).flatMap { y -> (0 until 159).map { x -> abs(green(image, x + 1, y) - green(image, x, y)) } }
        assertTrue(cloudsBesideTheText.max() <= 4, "steepest step between neighbouring pixels: ${cloudsBesideTheText.max()}")
    }

    @Test
    fun picturesDrawnOneAfterAnotherDoNotPileUpNativeMemory() {
        val stats = Class.forName("org.jetbrains.skia.impl.Stats")
        val instance = stats.getField("INSTANCE").get(null)
        fun count(enabled: Boolean) = stats.getMethod("setEnabled", Boolean::class.javaPrimitiveType).invoke(instance, enabled)
        fun alive() = (stats.getMethod("getAllocated").invoke(instance) as Map<*, *>).toMap()
        count(true)
        try {
            runBlocking { drawTile(weatherLook(), NOW_KOTLIN) }
            val before = alive()

            runBlocking { repeat(5) { drawTile(weatherLook(), NOW_KOTLIN) } }

            val after = alive()
            val piled = listOf("Surface", "FontCollection", "Bitmap").associateWith { (after[it] as Int? ?: 0) - (before[it] as Int? ?: 0) }
            assertTrue(piled.values.all { it <= 0 }, "native objects left by five more pictures: $piled")
        } finally {
            count(false)
        }
    }

    @Test
    fun aPictureShowsNothingOfTheTileDrawnBefore() {
        fun note(text: String) = TileLook(
            WidgetView(noteSaying(text), WidgetState.Shown(emptyMap(), null, offline = false), null),
            false,
            DpSize(160.dp, 80.dp),
            null,
            null,
            LiveValues(),
            false,
        )

        val (first, other, again) = runBlocking { listOf("One", "Another", "One").map { drawTile(note(it), NOW_KOTLIN).png } }

        assertContentEquals(first, again)
        assertFalse(first.contentEquals(other))
    }

    private fun weatherLook(): TileLook {
        val hour = WeatherHour(at = NOW, temp_c = 12f, condition = WeatherCondition.WEATHER_CONDITION_PARTLY, cloud_pct = 60)
        val element = Element(id = "weather", observed_at = NOW, weather = Weather(place = "London", hours = listOf(hour)))
        val view = WidgetView(
            Widget(id = "sky", weather = WeatherTile(ref = ElementRef(element = "weather"))),
            WidgetState.Shown(
                mapOf("weather" to ResolvedElement(DeviceId("phone".encodeUtf8()), element, NOW_KOTLIN, false)),
                null,
                offline = false,
            ),
            null,
        )
        return TileLook(view, false, DpSize(160.dp, 160.dp), null, null, LiveValues(), false)
    }

    private fun green(image: BufferedImage, x: Int, y: Int) = image.getRGB(x, y) shr 8 and 0xFF

    private fun brightness(png: ByteArray): Double {
        val image = ImageIO.read(png.inputStream())
        val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        return pixels.sumOf { (it shr 8 and 0xFF) / 255.0 } / pixels.size
    }

    private fun photoModel(file: String?, vararg beside: Widget): AppModel {
        val post = Element(
            id = "photo:00ff",
            observed_at = NOW,
            valid_for = Duration.ofHours(1),
            photo = Photo(expires_at = NOW.plus(Duration.ofHours(1)), posted_at = NOW),
        )
        val tile = Widget(id = "shots", place = Place(cols = 2, rows = 1), photos = PhotosTile())
        val files = file?.let { mapOf(MediaId("00ff".decodeHex()) to it) }.orEmpty()
        return model(theirCard(tile, *beside, elements = listOf(post))).copy(media = MediaState(files = files))
    }
}
