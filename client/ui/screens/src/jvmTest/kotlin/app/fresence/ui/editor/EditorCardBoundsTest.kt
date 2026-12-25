package app.fresence.ui.editor

import app.fresence.card.geometry.Place
import app.fresence.card.tile.GAME_ELEMENT
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.WidgetKind
import app.fresence.model.DeviceId
import app.fresence.model.boundCard
import app.fresence.protocol.CARD_DETAIL_GRID_ROWS
import app.fresence.protocol.CARD_GRID_COLS
import app.fresence.protocol.CARD_ROW_GRID_ROWS
import app.fresence.protocol.CARD_TEXT_MAX_CHARS
import app.fresence.protocol.CARD_URL_MAX_CHARS
import app.fresence.protocol.NAME_MAX_LENGTH
import app.fresence.ui.Packs
import app.fresence.ui.builtinSources
import app.fresence.ui.onboarding.starterSets
import fresence.content.v1.Background
import fresence.content.v1.Card
import fresence.content.v1.DeviceKind
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import fresence.media.v1.Kind
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import fresence.content.v1.Place as WirePlace

class EditorCardBoundsTest {
    private val device = DeviceId("phone".encodeUtf8())
    private val sources = listOf("cpu", "memory", "disk", "uptime", "steps", "sleep", "app", "dnd")

    @Test
    fun everyBuiltInSetPassesTheViewerBoundsUnchanged() = runBlocking {
        val kinds = DeviceKind.entries.flatMap { it.builtinSources() }.distinct()
        val sets = starterSets(Packs, kinds)
        assertTrue(sets.isNotEmpty())
        for (set in sets) {
            val card = Card(name = "Ann", layout = set.layout(device))
            assertEquals(card, boundCard(card), set.id)
        }
    }

    @Test
    fun theFirstPhoneStarterShowsTilesThatNeedNoPermissionAndHasNoEmptyRow() = runBlocking {
        val layout = starterSets(Packs, DeviceKind.DEVICE_KIND_PHONE.builtinSources()).first().layout(device)
        assertTrue(layout.row.isNotEmpty(), "the collapsed card has nothing on it")
        val tiles = layout.row + layout.detail
        assertTrue(tiles.all { it.weather != null || it.battery != null || it.clock != null || it.photos != null }, "$tiles")
    }

    @Test
    fun everyCardTheEditorCanBuildPassesTheViewerBoundsUnchanged() {
        repeat(500) { seed ->
            val random = Random(seed)
            val layout = Layout(row = random.tiles(CARD_ROW_GRID_ROWS), detail = random.tiles(CARD_DETAIL_GRID_ROWS))
            val card = Card(name = random.text(NAME_MAX_LENGTH), layout = layout)
            assertEquals(card, boundCard(card), "seed $seed")
        }
    }

    private fun Random.tiles(rows: Int): List<Widget> {
        val taken = Array(rows) { BooleanArray(CARD_GRID_COLS) }
        val tiles = mutableListOf<Widget>()
        for (row in 0 until rows) {
            for (col in 0 until CARD_GRID_COLS) {
                if (taken[row][col] || nextInt(4) == 0) continue
                val cols = (1..nextInt(1, CARD_GRID_COLS - col + 1)).takeWhile { !taken[row][col + it - 1] }.size
                val height = nextInt(1, rows - row + 1)
                for (r in row until row + height) for (c in col until col + cols) taken[r][c] = true
                tiles += tile(Place(col = col, row = row, cols = cols, rows = height))
            }
        }
        return tiles
    }

    private fun Random.tile(place: Place): Widget {
        val kind = Kinds.random(this)
        val bare = checkNotNull(Widget().withKind(kind, sources.random(this)))
        return bare.copy(
            place = WirePlace(col = place.col, row = place.row, cols = place.cols, rows = place.rows),
            forms = listOfNotNull(Forms.random(this).takeIf { nextBoolean() }),
            label = text(CARD_TEXT_MAX_CHARS).takeIf { nextBoolean() }.orEmpty(),
            icon = "bolt".takeIf { nextBoolean() }.orEmpty(),
            image = bare.image?.copy(url = link()),
            background = listOf(
                Background(element = ElementRef(element = MEDIA_ELEMENT)),
                Background(element = ElementRef(element = GAME_ELEMENT)),
                Background(live = Kind.KIND_PHOTO),
                Background(live = Kind.KIND_CLIP),
                Background(url = link()),
            ).random(this).takeIf { nextBoolean() },
        )
    }

    private val Kinds = WidgetKind.entries - listOf(WidgetKind.CLIPS, WidgetKind.SCENE, WidgetKind.UNKNOWN)
    private val Forms = Form.entries - Form.FORM_UNSPECIFIED

    private fun Random.text(max: Int): String = "ж".repeat(nextInt(0, max + 1))

    private fun Random.link(): String = "https://example.com/".padEnd(nextInt(20, CARD_URL_MAX_CHARS + 1), 'x')
}
