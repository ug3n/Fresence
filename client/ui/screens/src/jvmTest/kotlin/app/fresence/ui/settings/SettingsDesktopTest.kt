package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.CatalogState
import app.fresence.model.RoomId
import app.fresence.protocol.FeedbackReport
import app.fresence.protocol.FeedbackReportStatus
import app.fresence.ui.app.AppGraph
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.app.showsText
import app.fresence.ui.app.storeOwnerClearedAtEnd
import app.fresence.ui.feedback.FeedbackState
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.Platform
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.MemorySentReports
import app.fresence.ui.report.SentReport
import app.fresence.ui.report.SentReports
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.uikit.captureToImage
import app.fresence.uikit.confirm.InPlace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private const val PLATFORM_ROW = "Start on login"

private object StartOnLoginPlatform : BarePlatform() {
    @Composable
    override fun DeviceSettings(title: String) {
        Text(PLATFORM_ROW)
    }
}

@OptIn(ExperimentalTestApi::class)
class SettingsDesktopTest : MainClockTest() {
    private class Shown(val pane: SettingsPane, val opened: MutableList<RoomId>, var closed: Boolean = false, var serverAsked: Int = 0)

    private fun ComposeUiTest.show(
        pane: SettingsPane,
        agent: SampleAgent = SampleAgent(DemoClock()),
        sent: SentReports? = null,
        platform: Platform = BarePlatform(),
    ): Shown {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val settings = closing(SettingsState(agent, "0.9.0"))
        val feedback = closing(FeedbackState(agent, sent, settings.version))
        val shown = Shown(pane, mutableListOf())
        val owner = storeOwnerClearedAtEnd()
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                MaterialTheme {
                    WithRunner {
                        SettingsDesktop(
                            pane,
                            AppGraph(agent, DemoClock(), TimeZone.UTC, "0.9.0", InPlace, AwaitedJoin()),
                            platform,
                            scope,
                            settings,
                            feedback,
                            onClose = { shown.closed = true },
                            onOpenRoom = { shown.opened += it },
                            onEditCard = {},
                            onServer = { shown.serverAsked++ },
                        )
                    }
                }
            }
        }
        waitForIdle()
        return shown
    }

    @Test
    fun aSectionClickReplacesTheRightSideAndKeepsTheList() = runSkikoOnMainClock {
        val shown = show(SettingsPane(SettingsSection.Profile))
        assertFalse(showsText("Holiday look"))
        onAllNodesWithText("Advanced").onFirst().performClick()
        waitForIdle()
        assertEquals(SettingsSection.Advanced, shown.pane.section)
        assertTrue(showsText("Holiday look"), "View and gestures sit in Advanced")
        SettingsSection.entries.forEach { assertTrue(onAllNodesWithText(stringOf(it)).fetchSemanticsNodes().isNotEmpty(), "${it.name} stays in the list") }
        assertFalse(shown.closed)
    }

    @Test
    fun theServerRowUnderAboutAsksForTheSheetAndKeepsTheSection() = runSkikoOnMainClock {
        val shown = show(SettingsPane(SettingsSection.About))
        onNodeWithText("Server").performScrollTo().performClick()
        waitForIdle()
        assertEquals(1, shown.serverAsked)
        assertEquals(SettingsSection.About, shown.pane.section)
    }

    @Test
    fun aNestedPageOpensInThePaneAndBackReturnsToItsSection() = runSkikoOnMainClock {
        val shown = show(SettingsPane(SettingsSection.Advanced))
        onAllNodesWithText("Hidden").onFirst().performClick()
        waitForIdle()
        assertEquals(SettingsSubpage.Hidden, shown.pane.shown?.page)
        assertTrue(showsText("Advanced"), "the section list stays")
        onAllNodesWithContentDescription("Back").assertCountEquals(2)
        onAllNodesWithContentDescription("Back")[1].performClick()
        waitForIdle()
        assertNull(shown.pane.shown)
        assertEquals(SettingsSection.Advanced, shown.pane.section)
        assertFalse(shown.closed, "Back from a nested page must not close settings")
        assertTrue(showsText("Holiday look"))
    }

    @Test
    fun theStartOnLoginRowIsNotMissingFromWideSettings() = runSkikoOnMainClock {
        show(SettingsPane(SettingsSection.Advanced), platform = StartOnLoginPlatform)

        assertTrue(showsText(PLATFORM_ROW), "the platform's device rows are not in wide Advanced")
    }

    @Test
    fun thePhoneAdvancedPageLeavesTheDeviceRowsToItsRoot() = runSkikoOnMainClock {
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        setContent {
            MaterialTheme {
                WithRunner {
                    AdvancedPage(state, StartOnLoginPlatform, onBack = {}, onHide = {}, onView = {})
                }
            }
        }
        waitForIdle()

        assertTrue(showsText("Hidden"), "the page is not up")
        assertFalse(showsText(PLATFORM_ROW))
    }

    @Test
    fun theWideSectionListShowsTheUpdateDotAndTheReportNewsBadge() = runSkikoOnMainClock {
        val clock = DemoClock()
        val updatable = sampleModel(clock.now()).copy(catalog = CatalogState(updateOffer = "99.0.0"))
        show(SettingsPane(SettingsSection.Profile), SampleAgent(clock, updatable), MemorySentReports(listOf(answeredReport(clock.now()))))

        assertTrue(hasDot("Advanced"), "no update dot on Advanced")
        assertTrue(hasDot("About Fresence"), "no report news badge on About")
        onAllNodesWithTag(NEWS_DOT_TAG, useUnmergedTree = true).assertCountEquals(2)
    }

    @Test
    fun theWideSectionListHasNoDotWithNothingNew() = runSkikoOnMainClock {
        show(SettingsPane(SettingsSection.Profile))

        onAllNodesWithTag(NEWS_DOT_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    private fun ComposeUiTest.hasDot(row: String) =
        onAllNodes(hasTestTag(NEWS_DOT_TAG) and hasAnySibling(hasText(row)), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun answeredReport(now: Instant) = SentReport(
        "K7QX",
        FeedbackKind.BUG,
        "Card stuck",
        now - 2.days,
        claimed = true,
        seenAt = now - 1.days,
        server = FeedbackReport(
            code = "K7QX",
            kind = "bug",
            title = "Card stuck",
            status = FeedbackReportStatus.DONE,
            createdAt = now - 2.days,
            updatedAt = now,
        ),
    )

    @Test
    fun theBackArrowOfTheListClosesSettings() = runSkikoOnMainClock {
        val shown = show(SettingsPane(SettingsSection.Profile))
        onAllNodesWithContentDescription("Back").onFirst().performClick()
        waitForIdle()
        assertTrue(shown.closed)
    }

    @Test
    fun aRoomClickedInRoomsIsOpenedOnTheHome() = runSkikoOnMainClock {
        val shown = show(SettingsPane(SettingsSection.Rooms))
        onAllNodesWithText("Friends").onFirst().performClick()
        waitForIdle()
        assertEquals(1, shown.opened.size)
        assertNotNull(shown.opened.single())
    }

    @Test
    fun wideSettingsSitInTheMiddleOfTheWindowNotTheTopLeftCorner() = runSkikoOnMainClock(size = Size(WIDE_WIDTH, WIDE_HEIGHT)) {
        show(SettingsPane(SettingsSection.Profile))
        val list = onAllNodesWithText("Rooms").onFirst().fetchSemanticsNode().boundsInRoot
        val content = onRoot(useUnmergedTree = true).fetchSemanticsNode().let { root ->
            generateSequence(listOf(root)) { level -> level.flatMap { it.children }.takeIf { it.isNotEmpty() } }
                .flatten()
                .map { it.boundsInRoot }
                .filter { it.left >= list.right && it.width < WIDE_WIDTH / 2 }
        }.toList()
        val leftGap = list.left - LIST_INSET_PX
        val rightGap = WIDE_WIDTH - content.maxOf { it.right }
        assertTrue(abs(leftGap - rightGap) <= GAP_SLACK_PX, "list starts $leftGap from the left, content ends $rightGap from the right")
        assertTrue(leftGap > WIDE_WIDTH / 4, "the group is not in the left corner: gap $leftGap")

        val pixels = onRoot().captureToImage().toPixelMap()
        val y = WIDE_HEIGHT.toInt() - BOTTOM_PROBE_PX
        val window = pixels[WIDE_WIDTH.toInt() - 1, y]
        assertEquals(window, pixels[list.left.toInt(), y], "the list sits on the window colour")
        assertEquals(window, pixels[0, y], "no band at the window edge")
    }

    private fun stringOf(section: SettingsSection) = when (section) {
        SettingsSection.Profile -> "Profile"
        SettingsSection.Rooms -> "Rooms"
        SettingsSection.Devices -> "Devices"
        SettingsSection.Media -> "Photos and clips"
        SettingsSection.Advanced -> "Advanced"
        SettingsSection.About -> "About Fresence"
    }

    private companion object {
        const val WIDE_WIDTH = 1920f
        const val WIDE_HEIGHT = 1080f
        const val GAP_SLACK_PX = 4f
        const val LIST_INSET_PX = 12f
        const val BOTTOM_PROBE_PX = 40
    }
}
