package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.MediaScreenLayout
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.protocol.SlotRole
import app.fresence.protocol.TileRuleLayout
import app.fresence.protocol.TileRuleSlot
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Recompositions
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val PHONE_DENSITY = 2.75f
private const val CARD_SETTLE_MS = 3_000L
private val RuleValue = TileRuleSlot("value", SlotRole.VALUE, fit = listOf(20f, 14f))
private val RuleLabel = TileRuleSlot("label", SlotRole.LABEL, fit = listOf(14f, 10f), drop = 1)
private val RuleNote = TileRuleSlot("note", SlotRole.LABEL, fit = listOf(14f, 10f), drop = 2)

@OptIn(ExperimentalTestApi::class)
class FitTextTest {
    @Suppress("ktlint:standard:max-line-length")
    private class Case(
        val text: String,
        val max: TextUnit,
        val width: Dp,
        val height: Dp,
        val lines: Int = 1,
        val style: @Composable () -> TextStyle = { valueStyle() },
    )

    private val label: @Composable () -> TextStyle = { MaterialTheme.typography.labelMedium }
    private val sentence: @Composable () -> TextStyle = { MaterialTheme.typography.bodyLarge }

    private val cases = listOf(
        Case("42%", 40.sp, 60.dp, 52.dp),
        Case("100%", 40.sp, 60.dp, 52.dp),
        Case("23:59", 40.sp, 140.dp, 52.dp),
        Case("23:59", 64.sp, 150.dp, 80.dp),
        Case("06:42", 36.sp, 60.dp, 44.dp),
        Case("12 345", 22.sp, 60.dp, 28.dp),
        Case("Диск", 12.sp, 60.dp, 16.dp, style = label),
        Case("Оперативная память", 12.sp, 60.dp, 16.dp, style = label),
        Case("Слушает музыку", 20.sp, 150.dp, 52.dp, lines = 2, style = sentence),
        Case("Работает над презентацией к пятнице", 20.sp, 150.dp, 52.dp, lines = 2, style = sentence),
    )

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun aTextFittingAtTheLargestSizeIsLaidOutOnceAndAShrunkOneStaysWithinABisection() = runComposeUiTest {
        val fits = cases.map { CountedFit(MinFitSize, it.max) }
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(PHONE_DENSITY)) {
                MaterialTheme(typography = fresenceTypography()) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        cases.forEachIndexed { i, case ->
                            key(i) {
                                Box(Modifier.requiredSize(case.width, case.height)) {
                                    val style = case.style()
                                    Text(
                                        case.text,
                                        style = style.copy(lineHeight = style.fitLineHeight),
                                        autoSize = fits[i],
                                        maxLines = case.lines,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()
        @Suppress("ktlint:standard:max-line-length")
        val rows = cases.zip(fits).map { (case, fit) ->
            "${case.text} max ${case.max} -> ${fit.chosen} (largest fitting ${fit.largestFitting}): ${fit.layouts} layouts, budget ${fit.budget}"
        }
        val wrong = cases.zip(fits).filter { (_, fit) ->
            fit.chosen != fit.largestFitting || fit.layouts > if (fit.chosen == fit.max) 1 else fit.budget
        }
        assertTrue(wrong.isEmpty(), rows.joinToString("\n"))
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun aNumberWithSeparatorsIsNotSplitAcrossLinesToFitALargerSize() = runComposeUiTest {
        val numbers = listOf("23:59", "1:07:00", "12.5")
        val lines = IntArray(numbers.size)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(PHONE_DENSITY)) {
                MaterialTheme(typography = fresenceTypography()) {
                    Column {
                        numbers.forEachIndexed { i, number ->
                            Box(Modifier.requiredSize(70.dp, 100.dp)) {
                                val style = valueStyle()
                                Text(
                                    number,
                                    style = style.copy(
                                        lineHeight = style.fitLineHeight,
                                    ),
                                    autoSize = CountedFit(MinFitSize, 40.sp),
                                    maxLines = 2,
                                    onTextLayout = {
                                        lines[i] =
                                            it.lineCount
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()
        assertEquals(List(numbers.size) { 1 }, lines.toList(), numbers.toString())
    }

    @Test
    fun aShorterAlternativeIsShownInTheFirstFrame() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(PHONE_DENSITY)) {
                MaterialTheme(typography = fresenceTypography()) {
                    Box(Modifier.requiredSize(50.dp, 28.dp)) {
                        FitText(listOf("19.5 of 32 GB", "19.5 GB"), style = valueStyle(), maxSize = 22.sp)
                    }
                }
            }
        }
        onNodeWithText("19.5 of 32 GB").assertIsNotDisplayed()
        mainClock.advanceTimeByFrame()
        onNodeWithText("19.5 GB").assertIsDisplayed()
    }

    @Test
    fun aNumeralTopsOutAtTheQuietSizeAndALabelAtItsOwn() = runComposeUiTest {
        setContent {
            MaterialTheme(typography = fresenceTypography()) {
                Column {
                    Box(Modifier.requiredSize(200.dp, 100.dp)) { FitText("12", style = valueStyle(), maxSize = 40.sp) }
                    Box(Modifier.requiredSize(200.dp, 100.dp)) { FitText("Steps", style = MaterialTheme.typography.labelMedium, maxSize = 40.sp) }
                }
            }
        }
        waitForIdle()
        fun size(text: String) = onNodeWithText(text).fetchSemanticsNode().config[FitFontSize].value
        assertEquals(40f * NUMERAL_SCALE, size("12"), 0.01f)
        assertEquals(40f, size("Steps"), 0.01f)
    }

    @Test
    fun aTextInAnEightDpSlotAtFontOnePointThreeKeepsTheFloor() = floorHolds(1.3f)

    @Test
    fun aTextInAnEightDpSlotAtFontTwoKeepsTheFloor() = floorHolds(2f)

    @Test
    fun aTextInAnEightDpSlotAtFontThreeKeepsTheFloor() = floorHolds(3f)

    private fun floorHolds(scale: Float) = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(PHONE_DENSITY, scale)) {
                MaterialTheme(typography = fresenceTypography()) {
                    Box(Modifier.requiredSize(60.dp, 8.dp)) { FitText("SVO", style = MaterialTheme.typography.labelMedium, maxSize = 20.sp) }
                }
            }
        }
        waitForIdle()
        val size = onNodeWithText("SVO").fetchSemanticsNode().config[FitFontSize].value
        assertTrue(size >= TILE_FLOOR_SP - 0.01f, "font $scale chose $size sp")
    }

    @Test
    fun aTileAtFontTwoLaysItsTextOutAtOnePointThree() = runComposeUiTest {
        val widget = Widget(place = Place(cols = 2, rows = 1), forms = listOf(Form.FORM_TIMER), label = "Probation", measure = MeasureTile())
        setContent {
            val now = mutableStateOf(Instant.parse("2026-11-10T12:00:00Z"))
            CompositionLocalProvider(LocalDensity provides Density(PHONE_DENSITY, 2f), LocalNow provides now) {
                MaterialTheme(typography = fresenceTypography()) {
                    Box(Modifier.requiredSize(180.dp, 84.dp)) {
                        WidgetTile(WidgetView(widget, WidgetState.Absent, null), null, null, dimmed = false, Modifier.requiredSize(180.dp, 84.dp))
                    }
                }
            }
        }
        waitForIdle()
        val scales = onAllNodesWithText("Probation").fetchSemanticsNodes().mapNotNull { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            results.firstOrNull()?.layoutInput?.density?.fontScale
        }
        assertTrue(scales.isNotEmpty())
        scales.forEach { assertEquals(TILE_MAX_FONT_SCALE, it) }
    }

    @Test
    fun theCapLeavesASmallerScaleAlone() {
        assertEquals(Density(PHONE_DENSITY, 1.1f), Density(PHONE_DENSITY, 1.1f).cappedForTile())
        assertEquals(Density(PHONE_DENSITY, 1.3f), Density(PHONE_DENSITY, 2f).cappedForTile())
    }

    @Test
    fun aCardMountAndANewReadingStayWithinTheirCompositions() = runComposeUiTest {
        val now = Instant.parse("2026-10-01T12:00:00Z")
        var views by mutableStateOf(sampleCard(now, 0.4f))
        var mounted by mutableStateOf(false)
        val counts = Recompositions()
        mainClock.autoAdvance = false
        setContent {
            counts.Observe()
            CompositionLocalProvider(LocalNow provides mutableStateOf(now), LocalZone provides TimeZone.UTC) {
                MaterialTheme {
                    MediaScreenLayout {
                        if (mounted) {
                            Column(Modifier.width(360.dp)) {
                                views.chunked(SAMPLE_TILES_PER_GRID).forEach { CardGrid(it, GridKind.DETAIL, null, null, liveValues = SampleLive) }
                            }
                        }
                    }
                }
            }
        }

        fun counted(label: String, file: String, change: () -> Unit): Int {
            counts.start()
            change()
            mainClock.advanceTimeBy(CARD_SETTLE_MS)
            counts.stop()
            counts.report(label, file)
            return counts.scopeRuns
        }
        mainClock.advanceTimeBy(CARD_SETTLE_MS)
        assertEquals(WidgetKind.entries.toSet() - SampleUndrawnKinds, views.map { it.widget.kind }.toSet())

        val first = counted("card first mount", "card-first-mount.txt") { mounted = true }
        val reading = counted("card new reading", "card-new-reading.txt") { views = sampleCard(now, 0.7f) }
        mounted = false
        mainClock.advanceTimeBy(CARD_SETTLE_MS)
        val again = counted("card mount again on the same page", "card-remount.txt") { mounted = true }

        assertTrue(first in 1..SAMPLE_MOUNT_SCOPE_RUNS, "a first mount took $first scope runs")
        assertTrue(reading in 1..SAMPLE_READING_SCOPE_RUNS, "a new reading took $reading scope runs")
        assertTrue(again in 1..SAMPLE_REMOUNT_SCOPE_RUNS, "a mount again took $again scope runs")
    }

    private fun ruleTile(side: Dp, vararg slots: TileRuleSlot): Pair<Int, List<String>> {
        var composed = 0
        var shown = emptyList<String>()
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalNow provides remember { mutableStateOf(Instant.fromEpochSeconds(0)) }) {
                    MaterialTheme {
                        Box(Modifier.size(side)) {
                            RuleLayout(TileRuleLayout(slots = slots.toList()), emptySet(), key = Unit) {
                                val drawn = slots.map { it.id }.filter { shows(it) }
                                SideEffect {
                                    composed++
                                    shown = drawn
                                }
                                drawn.forEach { RuleText(it, "Presentation") }
                            }
                        }
                    }
                }
            }
            waitForIdle()
        }
        return composed to shown
    }

    @Test
    fun aRuleTileMountedAgainOnTheSameScreenDoesNotProbeItsCandidatesAgain() = runComposeUiTest {
        var side by mutableStateOf<Dp?>(8.dp)
        var composed = 0
        var shown = emptyList<String>()
        val slots = listOf(RuleValue, RuleLabel, RuleNote)
        setContent {
            CompositionLocalProvider(LocalNow provides remember { mutableStateOf(Instant.fromEpochSeconds(0)) }) {
                MaterialTheme {
                    MediaScreenLayout {
                        side?.let { side ->
                            Box(Modifier.size(side)) {
                                RuleLayout(TileRuleLayout(slots = slots), emptySet(), key = Unit) {
                                    val drawn = slots.map { it.id }.filter { shows(it) }
                                    SideEffect {
                                        composed++
                                        shown = drawn
                                    }
                                    drawn.forEach { RuleText(it, "Presentation") }
                                }
                            }
                        }
                    }
                }
            }
        }

        fun mounted(at: Dp): Pair<Int, List<String>> {
            side = null
            waitForIdle()
            composed = 0
            side = at
            waitForIdle()
            return composed to shown
        }

        waitForIdle()
        assertEquals(3 to listOf("value"), composed to shown)
        assertEquals(1 to listOf("value"), mounted(8.dp))
        assertEquals(listOf("value", "label", "note"), mounted(200.dp).second)
        assertEquals(listOf("value"), mounted(8.dp).second)
    }

    @Test
    fun aRuleTileWithNothingToDropComposesItsContentOnce() = assertEquals(1 to listOf("value"), ruleTile(200.dp, RuleValue))

    @Test
    fun theLastCandidateOfARuleTileIsShownWithoutAProbe() = assertEquals(3 to listOf("value"), ruleTile(8.dp, RuleValue, RuleLabel, RuleNote))

    @Test
    fun theFirstRuleCandidateThatFitsIsShown() = assertEquals(2 to listOf("value", "label", "note"), ruleTile(200.dp, RuleValue, RuleLabel, RuleNote))
}

private class CountedFit(private val min: TextUnit, val max: TextUnit) : TextAutoSize {
    private val steps = (max.value - min.value).toInt()
    val budget = ceil(log2(steps + 2f)).toInt() + 1
    var layouts = 0
    var chosen = TextUnit.Unspecified
    var largestFitting = TextUnit.Unspecified

    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val real = this
        largestFitting = (0..steps).map { (max.value - it).sp }.firstOrNull { real.performLayout(constraints, text, it).fits() } ?: min
        var probes = 0
        var last = TextUnit.Unspecified
        chosen = fitFontSize(min, max) { size ->
            real.performLayout(constraints, text, size).also {
                probes++
                last = size
            }
        }
        // MultiParagraphLayoutCache reuses the last probe when its size is the chosen one, otherwise lays out again.
        layouts = probes + if (chosen == last) 0 else 1
        return chosen
    }

    override fun equals(other: Any?): Boolean = this === other

    override fun hashCode(): Int = System.identityHashCode(this)
}
