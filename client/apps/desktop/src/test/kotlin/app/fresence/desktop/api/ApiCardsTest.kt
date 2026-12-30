package app.fresence.desktop.api

import app.fresence.model.AppModel
import app.fresence.model.ElementId
import app.fresence.model.MediaId
import app.fresence.model.MediaState
import app.fresence.model.MemberCard
import app.fresence.model.scene.LookValues
import app.fresence.model.scene.lookRefs
import app.fresence.model.scene.lookRows
import app.fresence.model.scene.sceneElement
import app.fresence.protocol.ApiScene
import app.fresence.protocol.ApiSceneNode
import app.fresence.protocol.ProtocolJson
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Game
import fresence.content.v1.GameTile
import fresence.content.v1.Incognito
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.OnMissing
import fresence.content.v1.Photo
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneText
import fresence.content.v1.SceneTile
import fresence.content.v1.Tap
import fresence.content.v1.Weather
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.decodeHex
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val game = Widget(game = GameTile(ref = ElementRef(element = "game")))
private val battery = Widget(measure = MeasureTile(ref = ElementRef(element = "cpu")), label = "CPU")

private fun playing(validFor: Duration = Duration.ofMinutes(10)) =
    Element(id = "game", observed_at = NOW, valid_for = validFor, game = Game(name = "Hades", started_at = NOW))

private val music = Widget(id = "music", media = MediaTile(ref = ElementRef(element = "media")))
private val charge = Widget(id = "charge", battery = BatteryTile(devices = listOf(THEIRS.bytes)))
private val weather = Widget(id = "sky", weather = WeatherTile(ref = ElementRef(element = "weather")))

private fun cardOf(widget: Widget): MemberCard {
    val valid = Duration.ofMinutes(10)
    val track = Media(title = "Track", art_url = "https://example.org/a.jpg", kind = MediaKind.MEDIA_KIND_MUSIC, playing = true)
    val elements = listOf(
        Element(id = "media", observed_at = NOW, valid_for = valid, media = track),
        Element(id = "battery", observed_at = NOW, valid_for = valid, battery = Battery(level = 0.5f)),
        Element(id = "weather", observed_at = NOW, valid_for = valid, weather = Weather(place = "Oslo")),
    )
    return theirCard(widget, elements = elements)
}

private fun tiles(scenes: ApiScenes?) = listOf(music, charge, weather).flatMap { apiRooms(model(cardOf(it)), NOW_KOTLIN, scenes).single().people[1].tiles }

private fun batteryCard(charging: Boolean): MemberCard {
    val reading = Battery(level = 0.5f, charging = charging)
    val element = Element(id = "battery", observed_at = NOW, valid_for = Duration.ofMinutes(10), battery = reading)
    return theirCard(charge.copy(place = Place(cols = 2, rows = 1)), elements = listOf(element))
}

private fun glow(model: AppModel, scenes: ApiScenes, at: Instant): Double? {
    val tile = apiRooms(model, at, scenes).first().people[1].tiles.single()
    val scene = ProtocolJson.decodeFromString(ApiScene.serializer(), tile.scene.toString())
    return scene.nodes.firstNotNullOfOrNull { it.find("glow") }?.x?.jsonPrimitive?.double
}

private fun ApiSceneNode.find(id: String): ApiSceneNode? = if (this.id == id) this else group?.children?.firstNotNullOfOrNull { it.find(id) }

class ApiCardsTest {
    @Test
    fun theChargingSweepStartsParkedAndPlaysInTheNextState() = runBlocking {
        val scenes = ApiScenes().also { it.loadBuiltins() }

        val glows = listOf(false, true, true).mapIndexed { second, charging ->
            glow(model(batteryCard(charging)), scenes, NOW_KOTLIN + second.seconds)
        }

        assertNull(glows[0])
        assertTrue(checkNotNull(glows[1]) < 0, "parked before the fill: $glows")
        assertTrue(checkNotNull(glows[2]) > 0, "past the fill: $glows")
    }

    @Test
    fun aLookIsTheSceneOfItsTileUntilItFallsBehind() = runBlocking {
        val scenes = ApiScenes().also { it.loadBuiltins() }
        val look = ElementRef(element = "tile_look", device = THEIRS.bytes)
        val reading = Element(id = "battery", observed_at = NOW, valid_for = Duration.ofMinutes(10), battery = Battery(level = 0.5f))
        val widget = charge.copy(place = Place(cols = 2, rows = 1), drawn = SceneTile(ref = look))
        val rows = checkNotNull(lookRows(checkNotNull(widget.lookRefs), NOW_KOTLIN) { reading })
        val scene = Scene(width = 152f, height = 72f, nodes = listOf(SceneNode(id = "mine", text = SceneText(text = "50"), tap = Tap(act = "go"))))
        val drawing = SceneDrawing(tile = "look", scene = scene, cols = 2, rows = 1, observed_at = NOW, look = rows)
        val card = theirCard(widget, elements = listOf(reading, checkNotNull(sceneElement("look", listOf(drawing)))))
        val late = card.copy(behind = setOf(LookValues(THEIRS, ElementId(look.element), rows.values)))

        val (shown, plain) = listOf(card, late).map { apiRooms(model(it), NOW_KOTLIN, scenes).first().people[1].tiles.single() }

        assertEquals("battery" to "battery", shown.type to plain.type)
        assertEquals(1, shown.items?.size)
        val mine = ProtocolJson.decodeFromString(ApiScene.serializer(), shown.scene.toString()).nodes.single()
        assertEquals("mine", mine.id)
        assertNull(mine.tap)
        assertTrue(ProtocolJson.decodeFromString(ApiScene.serializer(), plain.scene.toString()).nodes.none { it.id == "mine" })
    }

    @Test
    fun aDeviceFoundAlreadyChargingDoesNotSweep() = runBlocking {
        val scenes = ApiScenes().also { it.loadBuiltins() }

        val first = glow(model(batteryCard(charging = true)), scenes, NOW_KOTLIN)
        glow(model(batteryCard(charging = false)), scenes, NOW_KOTLIN + 1.seconds)
        val afterNobodyWatched = glow(model(batteryCard(charging = true)), scenes, NOW_KOTLIN + 1.minutes)

        assertTrue(checkNotNull(first) > 0)
        assertTrue(checkNotNull(afterNobodyWatched) > 0)
    }

    @Test
    fun aRoomThatHasNotHeardOfTheChargerDoesNotRestartTheSweep() = runBlocking {
        val scenes = ApiScenes().also { it.loadBuiltins() }
        val unplugged = model(batteryCard(charging = false), workTheo = batteryCard(charging = false))
        val pluggedInOneRoom = model(batteryCard(charging = true), workTheo = batteryCard(charging = false))

        val glows = listOf(unplugged, pluggedInOneRoom, pluggedInOneRoom).mapIndexed { second, model ->
            glow(model, scenes, NOW_KOTLIN + second.seconds)
        }

        assertTrue(checkNotNull(glows[2]) > 0, "$glows")
    }

    @Test
    fun theBatteryAndMusicTilesCarryAScene_weatherDoesNot() = runBlocking {
        val scenes = ApiScenes().also { it.loadBuiltins() }

        val drawn = tiles(scenes).map { it.scene != null }

        assertEquals(listOf(true, true, false), drawn)
    }

    @Test
    fun aProgramThatAsksForNoScenesGetsTheSameTiles() = runBlocking {
        val scenes = ApiScenes().also { it.loadBuiltins() }

        assertEquals(tiles(scenes = null), tiles(scenes).map { it.copy(scene = null) })
    }

    @Test
    fun aCoverThatLoadsLaterIsInTheSceneOfTheNextState() = runBlocking {
        var file: String? = null
        val scenes = ApiScenes { file }.also { it.loadBuiltins() }
        fun scene() = tiles(scenes).single { it.kind == "music" }.scene.toString()

        assertFalse("/covers/a.png" in scene())
        file = "/covers/a.png"

        assertTrue("/covers/a.png" in scene())
    }

    @Test
    fun aFriendInIncognitoIsSealedWithTheNoteAndNoTiles() {
        val theo = theirCard(game, incognito = Incognito(note = "asleep"), elements = listOf(playing()))

        val person = apiRooms(model(theo), NOW_KOTLIN).single().people[1]

        assertEquals(true, person.sealed)
        assertEquals("asleep", person.note)
        assertEquals(emptyList(), person.tiles)
    }

    @Test
    fun eachRoomCarriesTheCardOfThatRoomAndTheOwnOneIsMarked() {
        val main = theirCard(game, elements = listOf(playing()))
        val work = theirCard(battery)

        val rooms = apiRooms(model(main, workTheo = work), NOW_KOTLIN)

        assertEquals(listOf("game"), rooms[0].people[1].tiles.map { it.type })
        assertEquals(emptyList(), rooms[1].people[1].tiles)
        assertEquals(listOf(true, null), rooms[1].people.map { it.me })
    }

    @Test
    fun aGameTileThatHidesWithoutAGameIsAbsentAndADimmedOneIsStale() {
        val dimmed = game.copy(on_missing = OnMissing.ON_MISSING_DIM)

        assertEquals(emptyList(), apiRooms(model(theirCard(game)), NOW_KOTLIN).single().people[1].tiles)
        assertEquals(true, apiRooms(model(theirCard(dimmed)), NOW_KOTLIN).single().people[1].tiles.single().stale)
    }

    @Test
    fun aRunningGameIsTheSameStateAnHourLaterAndTurnsStalePastItsLifetime() {
        val kept = model(theirCard(game, elements = listOf(playing(Duration.ofHours(2)))))

        assertEquals(apiRooms(kept, NOW_KOTLIN), apiRooms(kept, NOW_KOTLIN + 1.hours))
        assertNull(apiRooms(kept, NOW_KOTLIN).single().people[1].tiles.single().stale)
        assertEquals(true, apiRooms(kept, NOW_KOTLIN + 3.hours).single().people[1].tiles.single().stale)
    }

    @Test
    fun aPostIsAPathToTheFileOnThisDevice() {
        val id = "00ff"
        val expires = NOW.plus(Duration.ofHours(1))
        val post = Element(id = "photo:$id", observed_at = NOW, valid_for = Duration.ofHours(1), photo = Photo(expires_at = expires, posted_at = NOW))
        val base = model(theirCard(Widget(photos = PhotosTile()), elements = listOf(post)))
        val onDisk = base.copy(media = MediaState(files = mapOf(MediaId(id.decodeHex()) to "/cache/p.jpg")))

        val tile = apiRooms(onDisk, NOW_KOTLIN + 1.minutes).single().people[1].tiles.single()

        assertEquals("photos", tile.type)
        assertEquals("/cache/p.jpg", tile.items?.single()?.path)
        assertNull(apiRooms(base, NOW_KOTLIN).single().people[1].tiles.single().items?.single()?.path)
        assertTrue(tile.items.orEmpty().single().expiresAt != null)
    }
}
