package app.fresence.ui.editor

import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.overlaps
import app.fresence.card.geometry.size
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.formsFor
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.requiredAccess
import app.fresence.card.tile.shownForm
import app.fresence.card.tile.source
import app.fresence.card.tile.takesBackground
import app.fresence.ui.BuiltinPack
import app.fresence.ui.Packs
import app.fresence.ui.layout
import app.fresence.ui.layoutFor
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val AndroidSources = listOf("battery", "app")
private val DesktopSources = listOf("cpu", "memory", "disk", "battery", "app", "uptime")
private val Devices = mapOf("android" to AndroidSources, "desktop" to DesktopSources)
private val OwnDevice = "own-device".encodeUtf8()

private class Case(val pack: BuiltinPack, val device: String, val sources: List<String>) {
    val layout = pack.layoutFor(sources)
    val built: Layout = layout.layout(OwnDevice) { it.key }
    val grids = mapOf(GridKind.ROW to built.row, GridKind.DETAIL to built.detail)
    override fun toString() = "${pack.id} on $device"
}

private val Cases = Packs.flatMap { pack -> Devices.map { (device, sources) -> Case(pack, device, sources) } }

private fun forEveryTile(check: Case.(GridKind, Widget) -> Unit) = Cases.forEach { case ->
    case.grids.forEach { (kind, widgets) -> widgets.forEach { case.check(kind, it) } }
}

private val Widget.sourceId: String? get() = source ?: battery?.let { "battery" }

private val Widget.asReading: Widget get() = text?.let { copy(text = null, measure = MeasureTile(ref = ElementRef(element = "text"))) } ?: this

class PacksTest {
    @Test
    fun packsPickTheLayoutOfTheirDevice() {
        Packs.forEach { pack ->
            assertEquals(pack.phone, pack.layoutFor(AndroidSources))
            assertEquals(pack.desktop, pack.layoutFor(DesktopSources))
        }
    }

    @Test
    fun everyBuiltinPackHasAProtocol3Form() = Cases.forEach { case ->
        (case.built.row + case.built.detail).forEach { w ->
            assertTrue(w.kind != WidgetKind.UNKNOWN, "$case: a tile of no known kind")
            assertNull(w.fallback, "$case: ${w.kind} carries a fallback")
        }
        assertEquals(emptyList(), case.built.problems(emptyList(), ""), "$case")
    }

    @Test
    fun aBatteryTileFollowsTheDeviceTheLayoutIsBuiltFor() {
        val batteries = Cases.flatMap { case -> (case.built.row + case.built.detail).filter { it.sourceId == "battery" }.map { case to it } }
        assertTrue(batteries.isNotEmpty(), "no pack has a battery tile")
        batteries.forEach { (case, tile) ->
            assertEquals(WidgetKind.BATTERY, tile.kind, "$case")
            assertEquals(listOf(OwnDevice), tile.battery?.devices, "$case")
        }
    }

    @Test
    fun aTextExampleBecomesATextTileWithTheExampleText() = Cases.filter { it.pack.id == "developer" }.forEach { case ->
        val tile = case.built.row.first()
        assertEquals(WidgetKind.TEXT, tile.kind, "$case")
        assertEquals("status", case.layout.row.first().widget.measure?.ref?.element)
        assertTrue(tile.text?.text.orEmpty().isNotEmpty(), "$case: empty text")
        assertEquals("pack_example_developer_status", tile.text?.text, "$case")
    }

    @Test
    fun everySizeIsOneThatTheTileOffers() = forEveryTile { kind, tile ->
        val w = tile.asReading
        val offered = preferredSizes(w.kind, w.shownForm, w.sourceId).filter { offers(w.kind, w.shownForm, w.sourceId, it) }
        assertTrue(w.gridPlace.size in offered, "$this $kind ${w.kind} ${w.shownForm} ${w.sourceId}: ${w.gridPlace.size} is not in $offered")
    }

    @Test
    fun everyFormIsOneThatTheTileShows() = forEveryTile { kind, tile ->
        val w = tile.asReading
        w.forms.forEach { assertTrue(it in formsFor(w.kind), "$this $kind ${w.kind}: $it") }
    }

    @Test
    fun backgroundsAreOnlyOnTilesThatDrawThem() = forEveryTile { kind, tile ->
        val w = tile.asReading
        if (w.background != null) assertTrue(w.takesBackground, "$this $kind ${w.kind} ${w.sourceId} cannot take a background")
    }

    @Test
    fun remoteArtIsHttps() = forEveryTile { kind, w ->
        listOfNotNull(w.image?.url, w.background?.url).forEach { assertTrue(it.startsWith("https://"), "$this $kind ${w.kind}: $it") }
        if (w.kind == WidgetKind.IMAGE) assertTrue(w.image?.url.orEmpty().isNotEmpty(), "$this $kind image without a url")
        if (w.background?.url != null) assertTrue(w.background?.url.orEmpty().isNotEmpty(), "$this $kind background without a url")
    }

    @Test
    fun everyShapeIsOneThatTheTileOffers() = forEveryTile { kind, tile ->
        val w = tile.asReading
        if (w.shape != fresence.content.v1.TileShape.TILE_SHAPE_UNSPECIFIED && w.shape != fresence.content.v1.TileShape.TILE_SHAPE_ROUNDED) {
            assertTrue(w.offers(w.shape), "$this $kind ${w.kind} ${w.shownForm} ${w.sourceId}: ${w.shape} on ${w.gridPlace.size}")
        }
    }

    @Test
    fun tilesStayInsideTheGridWithoutOverlap() = Cases.forEach { case ->
        case.grids.forEach { (kind, widgets) ->
            widgets.forEach { assertTrue(it.gridPlace.fitsIn(kind), "$case $kind ${it.kind} ${it.gridPlace}") }
            widgets.forEachIndexed { i, a ->
                widgets.drop(i + 1).forEach { b -> assertTrue(!a.gridPlace.overlaps(b.gridPlace), "$case $kind: ${a.gridPlace} overlaps ${b.gridPlace}") }
            }
        }
        assertTrue(case.built.row.all { it.gridPlace.rows == GridKind.ROW.rows && it.gridPlace.col + it.gridPlace.cols <= GRID_COLUMNS })
        assertEquals(case.built, case.built.fitted(), "$case is changed by the editor on open")
    }

    @Test
    fun rowAndDetailDoNotRepeatAWidget() = Cases.forEach { case ->
        fun Widget.identity() = kind to (sourceId ?: image?.url)
        val inRow = case.built.row.map { it.identity() }
        val repeated = case.built.detail.map { it.identity() }.filter { it in inRow }
        assertEquals(emptyList(), repeated, "$case repeats widgets between the row and the card")
    }

    @Test
    fun everyPackButFriendsShowsOneWidePhotosTileOnItsCard() = Cases.filter { it.pack.id != "friends" }.forEach { case ->
        val tile = case.built.detail.singleOrNull { it.kind == WidgetKind.PHOTOS }
        assertNotNull(tile, "$case has no single photo tile")
        assertEquals(GridSize(2, 1), tile.gridPlace.size, "$case")
    }

    @Test
    fun friendsRowIsOneFullWidthTileThatShowsDataFromTheFirstSecond() = Cases.filter { it.pack.id == "friends" }.forEach { case ->
        val tile = case.built.row.single()
        assertEquals(if ("cpu" in case.sources) WidgetKind.MEDIA else WidgetKind.WEATHER, tile.kind, "$case")
        assertEquals(GridSize(4, 1), tile.gridPlace.size, "$case")
    }

    @Test
    fun friendsIsPlainAndHasNoPostTilesBeforeARoom() = Cases.filter { it.pack.id == "friends" }.forEach { case ->
        (case.built.row + case.built.detail).forEach { w ->
            assertTrue(w.kind !in setOf(WidgetKind.PHOTOS, WidgetKind.IMAGE), "$case has a ${w.kind} tile")
            assertTrue(w.background?.url == null, "$case ${w.kind} has an art background")
        }
    }

    @Test
    fun developerRowShowsWithoutAnyAccess() = Cases.filter { it.pack.id == "developer" }.forEach { case ->
        case.built.row.forEach { assertNull(it.requiredAccess, "$case ${it.kind} ${it.sourceId} needs ${it.requiredAccess}") }
    }

    @Test
    fun measureTilesUseOnlySourcesTheDeviceProvides() = Cases.forEach { case ->
        (case.built.row + case.built.detail).mapNotNull { it.measure?.ref?.element }.forEach {
            assertTrue(it in case.sources, "$case: $it is not provided")
        }
    }

    @Test
    fun everyTextExampleIsUsedByATile() = Cases.forEach { case ->
        val used = (case.layout.row + case.layout.detail).mapNotNull { it.widget.measure?.ref?.element }
        case.layout.texts.keys.forEach { assertTrue(it in used, "$case: text $it is not used by any tile") }
    }

    @Test
    fun packIdsAreUnique() {
        assertEquals(Packs.size, Packs.map { it.id }.toSet().size)
    }
}
