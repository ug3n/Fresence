package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.editor.height
import app.fresence.uikit.InspectedDevice
import app.fresence.uikit.LocalInspectedDevice
import app.fresence.uikit.LocalTileInspector
import app.fresence.uikit.TileInspector
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Background
import fresence.media.v1.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class TileInspectorTest {
    private val now = Instant.parse("2026-10-10T12:00:00Z")
    private val photo = photoOf("p1", now + 8.hours)
    private val battery = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 2, rows = 1), source = "battery")

    @Suppress("ktlint:standard:max-line-length")
    private val clockOverPhoto = tile(WidgetKind.CLOCK, Place(col = 2, row = 0, cols = 2, rows = 2), background = Background(live = Kind.KIND_PHOTO))

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun aShakeSnapshotNamesEachShownTileWithItsBoundsAndWhetherItOpens() = runComposeUiTest {
        val inspector = TileInspector()
        setContent {
            TileTime(now, LocalTileInspector provides inspector, LocalInspectedDevice provides InspectedDevice("d1", thisDevice = false, own = false)) {
                MaterialTheme {
                    Box(inspector.root()) {
                        CardGrid(
                            listOf(battery, clockOverPhoto).views(
                                elements {
                                    photo(photo)
                                    timeZone(0)
                                    text("battery", "40%")
                                },
                            ),
                            GridKind.DETAIL,
                            "p1.jpg",
                            null,
                            Modifier.width(336.dp),
                        )
                    }
                }
            }
        }
        waitForIdle()
        val tiles = inspector.snapshot()
        assertEquals(listOf("measure", "clock"), tiles.map { it.type })
        assertTrue(tiles.all { it.device == "d1" && it.rect.width > 0 && it.rect.height > 0 })
        assertTrue(tiles[0].rect.right <= tiles[1].rect.left)
        val clock = tiles[1]
        assertEquals("photo", clock.background)
        assertEquals("p1", clock.photo?.id)
        assertEquals(true, clock.photo?.file)
        assertEquals(false, clock.opens)
    }

    @Test
    fun aShakeSnapshotMarksEachMemberStatusLineAsOwnOrNot() = runComposeUiTest {
        val inspector = TileInspector()
        val room = app.fresence.ui.rooms.roomUi(app.fresence.ui.onboarding.sample.sampleModel(now), app.fresence.ui.onboarding.sample.Sample.friends, now)!!
        val members = room.cards.filterIsInstance<app.fresence.ui.model.PersonUi>().take(3)
        setContent {
            TileTime(now, LocalTileInspector provides inspector) {
                MaterialTheme {
                    WithRunner { Column(inspector.root().width(360.dp)) { members.forEach { app.fresence.ui.rooms.PersonCard(it) } } }
                }
            }
        }
        waitForIdle()
        val statusLines = inspector.snapshot().filter { it.grid == "header" }

        assertEquals(members.map { it.me }, statusLines.map { it.own })
        assertTrue(members.any { it.me } && members.any { !it.me })
    }
}
