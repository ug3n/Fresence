package app.fresence.uikit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fresenceTypography
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val FIRST = "first"
private const val SECOND = "second"
private const val CHILD = "child"
private const val PARENT = "parent"
private val ICON_DENSITIES = listOf(1f, 1.25f, 2f, 2.625f, 3f)
private val ICON_SIZES = listOf(16, 18, 20, 24)
private const val OFF_CENTRE_PX = 0.5f

@OptIn(ExperimentalTestApi::class)
class LayoutChecksTest {
    @Test
    fun siblingsThatIntersectFailAndSiblingsThatTouchPass() = runComposeUiTest {
        setContent {
            Box(Modifier.size(200.dp)) {
                Box(Modifier.size(60.dp).testTag(FIRST))
                Box(Modifier.offset(40.dp).size(60.dp).testTag(SECOND))
            }
        }
        val failure = assertFailsWith<AssertionError> { assertNoOverlap(hasTestTag(FIRST), hasTestTag(SECOND)) }
        assertTrue("#first" in failure.message.orEmpty() && "#second" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun siblingsSideBySidePass() = runComposeUiTest {
        setContent {
            Row {
                Box(Modifier.size(60.dp).testTag(FIRST))
                Box(Modifier.size(60.dp).testTag(SECOND))
            }
        }
        assertNoOverlap(hasTestTag(FIRST), hasTestTag(SECOND))
    }

    @Test
    fun membersOfOneGroupMayOverlapButNotTheOtherGroup() = runComposeUiTest {
        setContent {
            Box(Modifier.size(300.dp)) {
                Box(Modifier.size(60.dp).testTag("note-1"))
                Box(Modifier.offset(30.dp).size(60.dp).testTag("note-2"))
                Box(Modifier.offset(200.dp).size(60.dp).testTag(FIRST))
                Box(Modifier.offset(50.dp, 30.dp).size(60.dp).testTag(SECOND))
            }
        }
        val notes = hasTestTag("note-1") or hasTestTag("note-2")
        assertApart(notes, hasTestTag(FIRST))
        val failure = assertFailsWith<AssertionError> { assertApart(notes, hasTestTag(SECOND)) }
        assertTrue("#note-1" in failure.message.orEmpty() && "#note-2" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun aChildLargerThanItsClippingParentIsOutsideAndCut() = runComposeUiTest {
        setContent {
            Box(Modifier.size(200.dp)) {
                Box(Modifier.size(50.dp).clipToBounds().testTag(PARENT)) {
                    Box(Modifier.requiredSize(100.dp).testTag(CHILD))
                }
            }
        }
        val failure = assertFailsWith<AssertionError> { assertInsideParent(hasTestTag(CHILD), container = hasTestTag(PARENT)) }
        assertTrue("leaves its parent" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun aChildInsideItsParentPasses() = runComposeUiTest {
        setContent {
            Box(Modifier.size(200.dp)) {
                Box(Modifier.size(100.dp).clipToBounds().testTag(PARENT)) {
                    Box(Modifier.size(40.dp).testTag(CHILD))
                }
            }
        }
        assertInsideParent(hasTestTag(CHILD), container = hasTestTag(PARENT))
    }

    @Test
    fun aNodeBeyondTheWindowFails() = runComposeUiTest {
        setContent {
            Box(Modifier.size(100.dp)) {
                Box(Modifier.offset(x = 4000.dp).size(10.dp).testTag(CHILD))
            }
        }
        val failure = assertFailsWith<AssertionError> { assertInsideParent(hasTestTag(CHILD)) }
        assertTrue("leaves the window" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun aLongWordInANarrowBoxIsCutAndTwoTextsOnOnePlaceOverlap() = runComposeUiTest {
        setContent {
            Themed {
                Box {
                    Text("Supercalifragilisticexpialidocious", Modifier.width(30.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("on top", Modifier.offset(y = 2.dp))
                }
            }
        }
        settleFonts()
        val failure = assertFailsWith<AssertionError> { assertTextsLaidOut() }
        val lines = failure.message.orEmpty().lines()
        assertEquals(2, lines.count { "is cut" in it || "overlaps" in it }, failure.message)
    }

    @Test
    fun shortTextsInTheirPlacePass() = runComposeUiTest {
        setContent {
            Themed {
                Row {
                    Text("one")
                    Text("two")
                }
            }
        }
        settleFonts()
        assertTextsLaidOut()
    }

    @Test
    fun aTextHiddenFromUsersBySemanticsClearingIsNotSwept() = runComposeUiTest {
        setContent {
            Themed {
                Box {
                    Text("visible")
                    Box(Modifier.clearAndSetSemantics {}) { Text("hidden") }
                }
            }
        }
        settleFonts()
        assertTextsLaidOut()
    }

    @Test
    fun aSingleGlyphWhoseLineBoxIsTallerThanItsBoxStillPasses() = runComposeUiTest {
        setContent { Themed { Text("M", Modifier.height(30.dp), fontSize = GLYPH_SIZE, style = TallLine) } }
        settleFonts()
        assertTextsLaidOut()
    }

    @Test
    fun aSingleGlyphWhoseBaselineLiesBelowItsBoxIsCut() = runComposeUiTest {
        setContent { Themed { Text("M", Modifier.height(10.dp), fontSize = GLYPH_SIZE, style = TallLine) } }
        settleFonts()
        val failure = assertFailsWith<AssertionError> { assertTextsLaidOut() }
        assertTrue("is cut" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun theShortTailOfACapitalQIsNotJudgedAsADescender() = runComposeUiTest {
        var text by mutableStateOf("QVO")
        var height by mutableStateOf(60.dp)
        setContent { Themed { Text(text, Modifier.height(height), fontSize = GLYPH_SIZE, style = TallLine) } }
        settleFonts()
        val baseline = onNode(hasText("QVO")).fetchSemanticsNode().textLayout()!!.getLineBaseline(0)
        height = with(density) { (baseline + GLYPH_SIZE.toPx() * 0.08f).toDp() }
        settleFonts()
        assertTextsLaidOut()
        text = "gVO"
        settleFonts()
        assertTrue("is cut" in assertFailsWith<AssertionError> { assertTextsLaidOut() }.message.orEmpty())
    }

    @Test
    fun rowsMayScrollUnderADockButStillTextsMayNot() = runComposeUiTest {
        var scrolls by mutableStateOf(true)
        setContent {
            Themed {
                Box(Modifier.size(200.dp)) {
                    Box(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier) { Text("row", Modifier.height(400.dp)) }
                    Box(Modifier.testTag(DOCK_TAG)) { Text("invite") }
                }
            }
        }
        settleFonts()
        assertTextsLaidOut()
        scrolls = false
        settleFonts()
        assertTrue("overlaps" in assertFailsWith<AssertionError> { assertTextsLaidOut() }.message.orEmpty())
    }

    @Test
    fun aShrunkTextIsJudgedByTheSizeItWasShownAt() = runComposeUiTest {
        var height by mutableStateOf(60.dp)
        var shown by mutableStateOf<TextUnit?>(null)
        setContent {
            Themed {
                val marked = shown?.let { Modifier.semantics { set(SemanticsPropertyKey<TextUnit>("FitFontSize"), it) } } ?: Modifier
                Text("g", Modifier.height(height).then(marked), fontSize = GLYPH_SIZE, style = TallLine)
            }
        }
        settleFonts()
        val baseline = onNode(hasText("g")).fetchSemanticsNode().textLayout()!!.getLineBaseline(0)
        height = with(density) { (baseline + 1f).toDp() }
        settleFonts()
        assertTrue("is cut" in assertFailsWith<AssertionError> { assertTextsLaidOut() }.message.orEmpty())
        shown = 2.sp
        settleFonts()
        assertTextsLaidOut()
    }

    @Test
    fun anIconStandsInTheMiddleOfItsBox() = runComposeUiTest {
        var density by mutableFloatStateOf(1f)
        var side by mutableIntStateOf(ICON_SIZES.first())
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(density)) {
                Box(Modifier.size(side.dp).background(Color.White).testTag(FIRST)) { Symbol("photo_camera", size = side.dp, tint = Color.Black) }
            }
        }
        val shifted = ICON_DENSITIES.flatMap { scale -> ICON_SIZES.map { scale to it } }.mapNotNull { (scale, dp) ->
            density = scale
            side = dp
            waitForIdle()
            val (x, y) = onNodeWithTag(FIRST).captureToImage().toPixelMap().inkOffset()
            "$dp dp at $scale: $x, $y".takeIf { abs(x) > OFF_CENTRE_PX || abs(y) > OFF_CENTRE_PX }
        }
        assertEquals(emptyList(), shifted)
    }

    private fun PixelMap.inkOffset(): Pair<Float, Float> {
        val inked = (0 until width).flatMap { x -> (0 until height).filter { this[x, it].luminance() < 0.5f }.map { x to it } }
        val x = inked.map { it.first }
        val y = inked.map { it.second }
        return (x.min() + x.max() + 1 - width) / 2f to (y.min() + y.max() + 1 - height) / 2f
    }

    @Composable
    private fun Themed(content: @Composable () -> Unit) = MaterialTheme(typography = fresenceTypography(), content = content)

    private fun androidx.compose.ui.test.ComposeUiTest.settleFonts() = waitForIdle()
}

private val GLYPH_SIZE = 20.sp
private val TallLine = TextStyle(
    lineHeight = 40.sp,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Top, LineHeightStyle.Trim.None),
)
