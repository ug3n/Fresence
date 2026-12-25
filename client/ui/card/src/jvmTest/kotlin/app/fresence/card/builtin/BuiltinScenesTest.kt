package app.fresence.card.builtin

import androidx.compose.material3.lightColorScheme
import app.fresence.card.scene.SceneNode
import app.fresence.card.scene.sceneColor
import app.fresence.card.scene.sceneMeasure
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.tileColors
import app.fresence.model.BatteryRow
import app.fresence.model.DeviceId
import app.fresence.model.DeviceLabel
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Instant
import fresence.content.v1.Color as ColorRole

private val Id = DeviceId("builtin".encodeUtf8())
private val Now = Instant.fromEpochSeconds(0)

class BuiltinScenesTest {
    @Test
    fun `a sample card gets its battery and music scenes outside composition`() = runBlocking {
        val strings = loadSceneStrings()
        val measure = sceneMeasure()
        val phone = DeviceLabel(Id, DeviceKind.DEVICE_KIND_PHONE, null)
        val battery = ResolvedElement(Id, Element(id = "battery", battery = Battery(level = 0.6f)), Now, false)
        val batteries = WidgetView(
            Widget(place = Place(cols = 2, rows = 1), battery = BatteryTile()),
            WidgetState.Shown(emptyMap(), null, offline = false),
            null,
            listOf(BatteryRow(phone, battery)),
        )
        val track = Media(title = "Track", artist = "Artist", kind = MediaKind.MEDIA_KIND_MUSIC, playing = true)
        val element = ResolvedElement(Id, Element(id = MEDIA_ELEMENT, media = track), Now, false)
        val music = WidgetView(
            Widget(place = Place(cols = 2, rows = 2), media = MediaTile(ref = ElementRef(element = MEDIA_ELEMENT))),
            WidgetState.Shown(mapOf(MEDIA_ELEMENT to element), null, offline = false),
            null,
        )

        assertNotNull(builtinBatteryScene(batteries, strings, measure, Now))
        assertNotNull(builtinMusicScene(music, coverPath = { null }, strings, measure, Now))
        Unit
    }

    @Test
    fun `a coloured tile draws its scenes on its own plate in its own ink`() = runBlocking {
        val strings = loadSceneStrings()
        val measure = sceneMeasure()
        val colors = lightColorScheme()
        val phone = DeviceLabel(Id, DeviceKind.DEVICE_KIND_PHONE, null)
        val battery = ResolvedElement(Id, Element(id = "battery", battery = Battery(level = 0.6f)), Now, false)
        val track = Media(title = "Track", artist = "Artist", kind = MediaKind.MEDIA_KIND_MUSIC, playing = true)
        val element = ResolvedElement(Id, Element(id = MEDIA_ELEMENT, media = track), Now, false)

        for (color in ColorRole.entries) {
            val batteries = WidgetView(
                Widget(place = Place(cols = 2, rows = 1), color = color, battery = BatteryTile()),
                WidgetState.Shown(emptyMap(), null, offline = false),
                null,
                listOf(BatteryRow(phone, battery)),
            )
            val music = WidgetView(
                Widget(place = Place(cols = 4, rows = 1), color = color, media = MediaTile(ref = ElementRef(element = MEDIA_ELEMENT))),
                WidgetState.Shown(mapOf(MEDIA_ELEMENT to element), null, offline = false),
                null,
            )
            val scenes = listOf(
                builtinBatteryScene(batteries, strings, measure, Now)!! to "value",
                builtinMusicScene(music, coverPath = { null }, strings, measure, Now)!! to "title",
            )
            for ((scene, inked) in scenes) {
                val drawn = sceneColor(scene.plate, colors) to sceneColor(scene.nodes.find(inked)!!.words.getValue("fill"), colors)
                assertEquals(colors.tileColors(color), drawn, "$color $inked")
            }
        }
    }
}

private fun List<SceneNode>.find(id: String): SceneNode? = firstNotNullOfOrNull { node -> node.takeIf { it.id == id } ?: node.children.find(id) }
