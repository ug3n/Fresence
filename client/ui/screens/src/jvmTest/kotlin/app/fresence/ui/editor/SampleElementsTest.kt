package app.fresence.ui.editor

import app.fresence.card.tile.AIR_ELEMENT
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetState
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.dress
import app.fresence.model.scene.dressed
import app.fresence.model.scene.lookRows
import app.fresence.model.scene.sceneElement
import app.fresence.model.scene.sceneFor
import app.fresence.model.toWire
import app.fresence.ui.factory.MadeTile
import fresence.content.v1.Device
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneTile
import fresence.content.v1.TextValue
import fresence.content.v1.Value
import fresence.content.v1.Widget
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class SampleElementsTest {
    @Test
    fun anOwnTileUnderWriteIsDrawnByItsGallerySceneThoughItIsBoundToADevice() {
        val now = Instant.parse("2026-09-30T09:00:00Z")
        val ref = ElementRef(element = "${TILE_PREFIX}water", device = "this".encodeUtf8())
        val scene = Scene(width = 100f, height = 100f)
        val made = MadeTile("Water", TileLook("water", 1, TileSize(2, 2), state = null, setup = TileSetup()), mapOf(TileSize(2, 2) to scene), ref)
        val tile = assertNotNull(newTile(WidgetKind.SCENE, ref.element, device = ref.device))
        val samples = DrawnSamples(sampleElements(now).withTiles(listOf(made), now), listOf(made), { OwnReadings() })
        val state = samples.onCard(tile, now).view.state
        val drawn = (state as? WidgetState.Shown)?.elements?.get(ref.element)?.element?.scene
        assertEquals(scene, drawn?.sceneFor(TileSize(2, 2)), "the tile under write is drawn as $state")
    }

    @Test
    fun aMusicTileWithALookIsNotDrawnAsTheBuiltInOneInTheEditor() {
        val now = Instant.parse("2026-09-30T09:00:00Z")
        val device = "this".encodeUtf8()
        val track = Element(id = "media", media = Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Right?"), observed_at = now.toWire())
        val program = ElementRef(element = "${TILE_PREFIX}winter", device = device)
        val tile = assertNotNull(newTile(WidgetKind.MEDIA, null)).copy(place = Place(cols = 4, rows = 1), drawn = SceneTile(ref = program))
        val rows = assertNotNull(lookRows(listOf(ElementRef(element = "media", device = device)), now) { track }).dressed(tile.dress)
        val scene = Scene(width = 100f, height = 100f)
        val drawing = SceneDrawing(tile = "winter", scene = scene, cols = 4, rows = 1, observed_at = now.toWire(), look = rows)
        val look = assertNotNull(sceneElement("winter", listOf(drawing)))
        val own = OwnReadings(
            listed = listOf(Device(device_id = device)),
            active = setOf(DeviceId(device)),
            elements = mapOf(DeviceId(device) to mapOf(ElementId("media") to track, ElementId(program.element) to look)),
        )
        val view = DrawnSamples(sampleElements(now), emptyList(), { own }).onCard(tile, now).view
        assertEquals(scene, view.look, "the editor draws the built-in tile with ${view.state}")
    }

    @Test
    fun anAirTileInTheEditorPreviewsASampleReadingInsteadOfTheEmptyState() {
        val now = Instant.parse("2026-09-30T09:00:00Z")
        val tile = assertNotNull(newTile(WidgetKind.AIR, null))
        val state = previewTile(tile, sampleElements(now), now).state
        val air = (state as? WidgetState.Shown)?.elements?.get(AIR_ELEMENT)?.element?.air
        assertNotNull(air, "the editor previews the air tile as $state")
    }

    @Test
    fun aCommandTileInTheEditorReadsItsLastValueNotTheSamplePercent() {
        assertEquals("On", editorCommandValue(ran = "On"))
    }

    @Test
    fun aCommandTileThatNeverRanStillShowsTheSample() {
        assertEquals("42%", editorCommandValue(ran = null))
    }

    @Test
    fun aCpuTileInTheEditorReadsTheOwnLoadNotTheSamplePercent() {
        val tile = assertNotNull(newTile(WidgetKind.MEASURE, "cpu", ValueShape.FILL, "CPU"))
        assertEquals(0.23f, editorReading(tile, Element(id = "cpu", load = Load(fraction = 0.23f)))?.load?.fraction)
    }

    private fun editorCommandValue(ran: String?): String? {
        val tile = assertNotNull(newTile(WidgetKind.MEASURE, "cmd_vpn", ValueShape.TEXT, "VPN"))
        val value = editorReading(tile, ran?.let { Element(id = "cmd_vpn", value_ = Value(text = TextValue(text = it))) })?.value_
        return value?.text?.text ?: value?.fraction?.label?.text
    }

    private fun editorReading(tile: Widget, last: Element?): Element? {
        val now = Instant.parse("2026-09-30T09:00:00Z")
        val device = "this".encodeUtf8()
        val own = OwnReadings(
            listed = listOf(Device(device_id = device)),
            active = setOf(DeviceId(device)),
            elements = mapOf(DeviceId(device) to listOfNotNull(last).associate { ElementId(it.id) to it.copy(observed_at = now.toWire()) }),
        )
        val view = DrawnSamples(sampleElements(now), emptyList(), { own }).view(tile, own.resolve(Layout(detail = listOf(tile)), now), now)
        return (view.state as? WidgetState.Shown)?.elements?.get(tile.measure?.ref?.element)?.element
    }

    @Test
    fun aPushedTileInTheGalleryIsNotBlankThoughItIsBoundToThisDevice() {
        val now = Instant.parse("2026-09-30T09:00:00Z")
        val value = Value(text = TextValue(text = "passed"))
        val device = "this".encodeUtf8()
        val samples = sampleElements(now).withPushed(mapOf("build" to value), device, now)
        val tile = assertNotNull(newTile(WidgetKind.MEASURE, "set_build", value.shape, "build", device))
        val state = previewTile(tile, samples, now).state
        assertNotNull((state as? WidgetState.Shown)?.elements?.get("set_build"), "the gallery previews the pushed tile as $state")
    }

    @Test
    fun aPushedTileOfAnotherDesktopDoesNotPreviewThisDesktopsValue() {
        val state = pushedPreview(boundTo = "other".encodeUtf8())
        assertTrue(state !is WidgetState.Shown, "the other desktop's tile previews $state")
    }

    private fun pushedPreview(boundTo: ByteString): WidgetState {
        val now = Instant.parse("2026-09-30T09:00:00Z")
        val value = Value(text = TextValue(text = "passed"))
        val samples = sampleElements(now).withPushed(mapOf("build" to value), "this".encodeUtf8(), now)
        val tile = assertNotNull(newTile(WidgetKind.MEASURE, "set_build", value.shape, "build", boundTo))
        // As on the card in the editor: the tile's device is one of the account's.
        val device = DeviceId(boundTo)
        val own = OwnReadings(listed = listOf(Device(device_id = boundTo)), active = setOf(device))
        return previewCard(Layout(detail = listOf(tile)), own, samples, now).card.detail.single().state
    }
}
