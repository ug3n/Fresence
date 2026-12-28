package app.fresence.ui.app

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.rooms.RoomPageScreen
import app.fresence.ui.rooms.RoomPageState
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class DesktopPointerRulesTest : MainClockTest() {
    private companion object {
        const val MEMBER_PAGE_WIDTH = 390f
        const val MEMBER_PAGE_HEIGHT = 1400f
    }

    private class Source(val path: String, val lines: List<String>)

    private fun sources(): List<Source> {
        val roots = inUiModules("src/commonMain/kotlin")
        check(roots.size == uiModules.size) { "run from the ui module, not ${File(".").absolutePath}" }
        return roots.flatMap { root ->
            root.walk().filter { it.extension == "kt" }.map { Source(it.relativeTo(root).path.removePrefix("app/fresence/ui/"), it.readLines()) }
        }
    }

    private fun Source.code() = lines.withIndex().filter { (_, line) -> !line.trimStart().startsWith("import ") && !line.trimStart().startsWith("//") }

    private val wheelHosts = listOf("horizontalScroll(", "LazyRow(", "HorizontalPager(")
    private val wheelWindow = 4

    private val wheelAllowlist = mapOf(
        "app/fresence/card/media/MediaViewerState.kt" to "the series pager takes the wheel through stepPerWheelGesture on the stage, its user scroll is off",
        "room/RoomPager.kt" to "the room pager only holds the neighbour rooms, RoomSwipe takes the wheel and the pager has no user scroll",
        "editor/shell/ZonesPanel.kt" to "the wheel over the section chips chooses the next section through stepPerWheelNotch",
    )

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun everyHorizontalScrollerTakesTheHorizontalWheel() {
        val offenders = sources().filter { it.path !in wheelAllowlist }.flatMap { source ->
            source.code().filter { (_, line) -> wheelHosts.any { it in line } }
                .filter { (index, _) -> source.lines.subList(index, minOf(index + wheelWindow + 1, source.lines.size)).none { "horizontalWheel(" in it } }
                .map { (index, line) -> "${source.path}:${index + 1}: ${line.trim()}" }
        }
        assertEquals(
            emptyList(),
            offenders,
            "shift + vertical wheel is the horizontal wheel on desktop and scrollable ignores it: add Modifier.horizontalWheel",
        )
    }

    @Test
    fun oneNotchOfTheWheelCountsAsOneInABrowserToo() {
        val offenders = sources().filter { it.path != "app/fresence/uikit/scroll/WheelScroll.kt" }.flatMap { source ->
            source.code().filter { (_, line) -> ".scrollDelta" in line }.map { (index, line) -> "${source.path}:${index + 1}: ${line.trim()}" }
        }
        assertEquals(emptyList(), offenders, "scrollDelta is about 100 per notch in a browser and 1 on the desktop: read wheelNotches")
    }

    private val longPressTokens = listOf("onLongClick", "onLongPress", "awaitLongPressOrCancellation", "longPressTimeoutMillis", "awaitHold(")
    private val secondaryTokens = listOf("isSecondaryPressed", "SecondaryClick", "onSecondaryPress")

    private val longPressAllowlist = mapOf(
        "room/CardGestures.kt" to "only swallows the click that follows a long hold, the hold itself opens the menu in HoldGesture.kt",
        "editor/EditableTile.kt" to "long press only delays the tile drag for touch, a mouse drags at once",
        "app/fresence/card/tile/StageActions.kt" to
            "a hold pauses a clip only while the finger is down, a mouse click pauses and resumes it through the stage tap",
        "app/fresence/uikit/Gesture.kt" to
            "the gesture owner measures whether a press was short enough to count as a tap, a hold only reports Held to a site that asks for it",
        "editor/PackNavigation.kt" to "the quick pack switch lasts only while the button is held, a click opens the pack screen with the same packs",
    )

    @Test
    fun everyLongPressActionHasASecondaryClickPath() {
        val offenders = sources().filter { it.path !in longPressAllowlist }.flatMap { source ->
            if (source.lines.any { line -> secondaryTokens.any { it in line } }) {
                emptyList()
            } else {
                source.code().filter { (_, line) -> longPressTokens.any { it in line } }.map { (index, line) -> "${source.path}:${index + 1}: ${line.trim()}" }
            }
        }
        assertEquals(emptyList(), offenders, "a mouse has no long press: open the same action on a secondary click")
    }

    private val doubleTapTokens = listOf("onDoubleTap", "onDoubleClick")

    @Test
    fun everyDoubleTapHasAMousePath() {
        val offenders = sources().flatMap { source ->
            if (source.lines.any { line -> secondaryTokens.any { it in line } }) {
                emptyList()
            } else {
                source.code().filter { (_, line) -> doubleTapTokens.any { it in line } }.map { (index, line) -> "${source.path}:${index + 1}: ${line.trim()}" }
            }
        }
        assertEquals(emptyList(), offenders, "a double tap is hard to hit with a mouse: open the same action on a secondary click or a visible control")
    }

    private class Entry(val key: String, val text: String)

    private fun strings(dir: String): List<Entry> = inUiModules("src/commonMain/composeResources/$dir/strings.xml").flatMap { file ->
        stringEntry.findAll(file.readText()).map { Entry(it.groupValues[1], it.groupValues[2]) }.toList()
    }

    private val stringEntry = Regex("""<string name="(\w+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
    private val touchWords = Regex("""\b(tap|hold|swip|long.?press|touch)\w*|тап|косн|касан|зажм|зажи|зажат|удерж|свайп|смахн|двойн""", RegexOption.IGNORE_CASE)
    private val desktopSuffix = "_desktop"

    private val touchWordsAllowlist = mapOf(
        "joining_body" to "hold means possess the key",
        "about_shake_cursor_hint" to "the held key is Shift",
        "clip_fab_hold" to "no clip button on a desktop",
        "clip_hold_hint" to "no clip button on a desktop",
        "widgets_manual_hold" to "Android home screen widgets",
        "widgets_manual_open" to "Android home screen widgets",
        "shared_follow_hint" to "frozen shared page",
        "place_tap_to_name" to "frozen shared page, Places",
        "link_show_step_scan" to "says what to press on the phone that scans the code",
        "link_show_account_step_scan" to "says what to press on the phone that scans the code",
    )

    private fun frozenLab(key: String) = key.startsWith("lab_")

    @Test
    fun noStringADesktopShowsNamesATapAHoldOrASwipe() {
        val offenders = listOf("values", "values-ru").flatMap { dir ->
            val all = strings(dir)
            val variants = all.map { it.key }.toSet()
            all.filter { touchWords.containsMatchIn(it.text) }.filter { entry ->
                if (entry.key.endsWith(desktopSuffix)) {
                    true
                } else {
                    entry.key !in touchWordsAllowlist && !frozenLab(entry.key) && entry.key + desktopSuffix !in variants
                }
            }.map { "$dir/${it.key}: ${it.text}" }
        }
        assertEquals(emptyList(), offenders, "a desktop says click: add <key>_desktop where hasHover, or allowlist a text it never shows")
    }

    @Test
    fun aRightClickOnAMemberRowOpensItsActions() = runSkikoOnMainClock(size = Size(MEMBER_PAGE_WIDTH, MEMBER_PAGE_HEIGHT)) {
        val clock = DemoClock()
        val state = closing(RoomPageState(SampleAgent(clock, sampleModel(clock.now())), Sample.friends, clock))
        setContent { WithRunner { TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) } } }
        waitForIdle()
        assertNull(state.ui.sheet)

        onAllNodesWithText("Theo").onFirst().performMouseInput { rightClick() }
        waitForIdle()

        assertEquals(Sample.theo, state.ui.sheet)
    }

    private val iconButton = Regex("""\b\w*IconButton\(""")
    private val tooltipWindow = 2

    private val tooltipAllowlist = mapOf(
        "app/fresence/uikit/Buttons.kt" to "the IconButton wrappers themselves; callers carry the tooltip",
    )

    @Test
    fun everyIconButtonHasATooltip() {
        val offenders = sources().filter { it.path !in tooltipAllowlist }.flatMap { source ->
            source.code().filter { (_, line) -> iconButton.containsMatchIn(line) }
                .filter { (index, _) -> source.lines.subList(maxOf(index - tooltipWindow, 0), index + 1).none { "Tooltip(" in it } }
                .map { (index, line) -> "${source.path}:${index + 1}: ${line.trim()}" }
        }
        assertEquals(emptyList(), offenders, "an icon-only button names itself on hover on desktop: wrap it in Tooltip(description)")
    }
}
