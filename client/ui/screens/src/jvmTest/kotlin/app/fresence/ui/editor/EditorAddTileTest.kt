package app.fresence.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.toInstant
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.builtinSources
import fresence.content.v1.DeviceKind
import fresence.content.v1.TimeMode
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import fresence.content.v1.Form as WireForm

private const val WIDE_WIDTH = 1100
private const val WIDE_HEIGHT = 700
private const val TWO_PANE_WIDTH = 1280

private val WireWidget.isUptime: Boolean get() = measure?.ref?.element == "uptime"

private object InTheSeasonPlatform : BarePlatform(DeviceKind.DEVICE_KIND_DESKTOP.builtinSources()) {
    override val seasonDate: LocalDate? = LocalDate(2026, 12, 25)
}

@OptIn(ExperimentalTestApi::class)
class EditorAddTileTest : MainClockTest() {
    @Test
    fun aDateAddedOnAPhoneIsUnnamedNeedsNoCommandAndOpensItsPanel() {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        val zone = TimeZone.UTC
        val expected = kotlin.time.Instant.parse("2026-09-30T09:00:00Z").toLocalDateTime(zone).date.plus(30, DateTimeUnit.DAY).atStartOfDayIn(zone)
        runBlocking { agent.setLayout(row = emptyList(), commands = emptyList()) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, TALL_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, platform = BarePlatform())
            onRoot().performTouchInput { click(grids().row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            mainClock.autoAdvance = true
            onNodeWithText("Date").performScrollTo()
            mainClock.autoAdvance = false
            onNodeWithText("Date").performClick()
            mainClock.advanceTimeBy(SAVE_MS)
            val tile = agent.rowNow().single()
            assertEquals(expected, tile.measure?.at?.toInstant())
            assertEquals(TimeMode.TIME_MODE_UNTIL, tile.measure?.time_mode)
            assertNull(tile.measure?.ref)
            assertEquals(listOf(WireForm.FORM_TIMER), tile.forms)
            assertEquals(Place(col = 0, row = 0, cols = 2, rows = 1), tile.gridPlace)
            assertEquals("", tile.label)
            assertEquals("event", tile.icon)
            assertEquals(emptyList(), agent.commands())
            onNodeWithText("Your own").assertDoesNotExist()
            onNodeWithText("30 Oct 2026").assertExists()
        }
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun uptimeTileNeedingTwoCellsTakesThemOnTheChosenCellAndPushesTheNeighbour() =
        addToCell("Uptime", listOf(Clock1, Clock1.at(col = 2, row = 0, cols = 1, rows = 1))) { agent ->
            val row = agent.rowNow()
            assertEquals(
                listOf(Place(col = 0, row = 0, cols = 1, rows = 1), Place(col = 3, row = 0, cols = 1, rows = 1)),
                row.filter {
                    it.clock != null
                }.map { it.gridPlace },
            )
            assertEquals(listOf(Place(col = 1, row = 0, cols = 2, rows = 1)), row.filter { it.isUptime }.map { it.gridPlace })
            onNodeWithText("Tap the widget to replace").assertDoesNotExist()
        }

    @Test
    fun mediaTileWithNoRoomEvenAfterPushingTakesTheCellInItsOneCellForm() =
        addToCell("Music and video", listOf(Clock1, Squeezed, WallTile), GalleryGroup.ACTIVITY) { agent ->
            val row = agent.rowNow()
            assertEquals(listOf(Clock1, Squeezed, WallTile), row.filter { it.clock != null })
            val media = row.filter { it.media != null }
            assertEquals(listOf(listOf(WireForm.FORM_VINYL) to Place(col = 1, row = 0, cols = 1, rows = 1)), media.map { it.forms to it.gridPlace })
            onNodeWithText("Tap the widget to replace").assertDoesNotExist()
        }

    @Test
    fun aTileAddedFromTheGalleryInAWideWindowShowsItsOwnPanelInsteadOfTheGallery() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = emptyList()) }
        runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, platform = DesktopSourcesPlatform)
            onRoot().performTouchInput { click(grids().row.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText("Uptime").performClick()
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(1, agent.rowNow().filter { it.isUptime }.size)
            onNodeWithText("System").assertDoesNotExist()
        }
    }

    @Test
    fun aNewYearGlobeClickedInTheGalleryLandsOnTheCardInsteadOfShakingItsSnow() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList()) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, TALL_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, platform = InTheSeasonPlatform)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText("New Year").performScrollTo().performTouchInput { click(Offset(centerX, width / 2f)) }
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(1, agent.layout().detail.count { it.season != null })
        }
    }

    @Test
    fun aNewYearTilePanelOffersNoChoiceForMissingData() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList()) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, TALL_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, platform = InTheSeasonPlatform)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText("New Year").performScrollTo().performTouchInput { click(Offset(centerX, width / 2f)) }
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(1, agent.layout().detail.count { it.season != null }, "the New Year tile was not added")
            onNodeWithText("When there is no data").assertDoesNotExist()
        }
    }

    @Test
    fun aPickOnAFullCardAsksWhichTileToReplace() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val (row, detail) = listOf(GridKind.ROW, GridKind.DETAIL).map { kind ->
            (0 until kind.rows).flatMap { r -> (0 until GRID_COLUMNS).map { c -> Clock1.at(c, r) } }
        }
        runBlocking { agent.setLayout(row = row, detail = detail) }
        runDesktopOnMainClock(TWO_PANE_WIDTH, WIDE_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, platform = DesktopSourcesPlatform)
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText("the widget to replace", substring = true).assertDoesNotExist()
            onNodeWithText("Uptime").performClick()
            mainClock.advanceTimeBy(SAVE_MS)
            onNodeWithText("the widget to replace", substring = true).assertExists()
            assertEquals(row, agent.rowNow())
        }
    }

    private fun addToCell(label: String, row: List<WireWidget>, group: GalleryGroup? = null, check: ComposeUiTest.(SampleAgent) -> Unit) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = row) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, platform = DesktopSourcesPlatform)
            onRoot().performTouchInput { click(grids().row.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            group?.let {
                onNode(hasScrollToKeyAction()).performScrollToKey(it.name)
                mainClock.advanceTimeBy(HOVER_MS)
            }
            onNodeWithText(label).performClick()
            mainClock.advanceTimeBy(SAVE_MS)
            check(agent)
        }
    }
}
