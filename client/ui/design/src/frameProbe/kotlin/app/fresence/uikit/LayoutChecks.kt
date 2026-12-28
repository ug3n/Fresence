package app.fresence.uikit

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.toSize
import kotlin.test.fail

private val DefaultTolerance = 1.dp
private val DefaultOverlap = 2.dp
private const val CUT_TOLERANCE_PX = 1f
private const val DESCENDERS = "gjpqy,;()[]{}|/@"
private const val DESCENT_SHARE = 0.25f
private const val Q_TAIL_SHARE = 0.07f

internal class Placed(val label: String, val bounds: Rect, val node: SemanticsNode? = null)

internal fun SemanticsNode.label(): String {
    val text = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")?.takeIf { it.isNotBlank() }
    val described = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(", ")?.takeIf { it.isNotBlank() }
    val tag = config.getOrNull(SemanticsProperties.TestTag)
    return text?.let { "\"$it\"" } ?: described?.let { "[$it]" } ?: tag?.let { "#$it" } ?: "node $id"
}

internal fun SemanticsNode.hidesItsSubtree() =
    config.isClearingSemantics && listOf(SemanticsProperties.Text, SemanticsProperties.ContentDescription, SemanticsActions.OnClick).none { it in config }

internal fun SemanticsNode.placedTree(): List<SemanticsNode> = when {
    !layoutInfo.isPlaced -> emptyList()
    hidesItsSubtree() -> listOf(this)
    else -> listOf(this) + children.flatMap { it.placedTree() }
}

internal fun SemanticsNode.isAncestorOf(other: SemanticsNode): Boolean = generateSequence(other.parent) { it.parent }.any { it.id == id }

internal fun SemanticsNode.textLayout(): TextLayoutResult? {
    val results = mutableListOf<TextLayoutResult>()
    config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
    return results.firstOrNull()
}

internal fun SemanticsNode.shownFontSize(): TextUnit? = config.firstOrNull { it.key.name == "FitFontSize" }?.value as? TextUnit

internal fun TextLayoutResult.isClipped(shownSize: TextUnit? = null): Boolean {
    val paragraph = multiParagraph
    return paragraph.didExceedMaxLines || (0 until lineCount).any(::isLineEllipsized) ||
        lineCount == 1 && paragraph.intrinsics.maxIntrinsicWidth - size.width > CUT_TOLERANCE_PX ||
        heightOverflows(shownSize)
}

private fun String.descentShare(): Float = when {
    any { it in DESCENDERS } -> DESCENT_SHARE
    'Q' in this -> Q_TAIL_SHARE
    else -> 0f
}

internal fun TextLayoutResult.heightOverflows(shownSize: TextUnit? = null): Boolean {
    val fontPx = with(layoutInput.density) { (shownSize ?: layoutInput.style.fontSize).takeIf { it.isSpecified }?.toPx() } ?: 0f
    return getLineBaseline(lineCount - 1) + fontPx * layoutInput.text.text.descentShare() - size.height > CUT_TOLERANCE_PX
}

private fun Rect.crosses(other: Rect, tolerance: Float): Boolean = intersect(other).let { it.width > tolerance && it.height > tolerance }

private fun Rect.sticksOutOf(outer: Rect, tolerance: Float): Boolean =
    left < outer.left - tolerance || top < outer.top - tolerance || right > outer.right + tolerance || bottom > outer.bottom + tolerance

internal fun overlapProblems(boxes: List<Placed>, tolerancePx: Float): List<String> = boxes.flatMapIndexed { i, a ->
    boxes.drop(i + 1).filter { b ->
        a.bounds.crosses(b.bounds, tolerancePx) && !(a.node != null && b.node != null && (a.node.isAncestorOf(b.node) || b.node.isAncestorOf(a.node)))
    }.map { b -> "${a.label} ${a.bounds} overlaps ${b.label} ${b.bounds}" }
}

internal fun insideProblems(node: SemanticsNode, container: Rect?, window: Rect, tolerancePx: Float): List<String> {
    val coordinates = node.layoutInfo.coordinates
    val full = Rect(coordinates.positionInRoot(), coordinates.size.toSize())
    val shown = coordinates.boundsInRoot()
    val label = node.label()
    return listOfNotNull(
        "$label $full leaves the window $window".takeIf { full.sticksOutOf(window, tolerancePx) },
        container?.let { "$label $full leaves its parent $it" }?.takeIf { full.sticksOutOf(container, tolerancePx) },
        "$label $full is cut to $shown by a clipping ancestor".takeIf { full.sticksOutOf(shown, tolerancePx) },
    )
}

private fun SemanticsNodeInteractionsProvider.window(): SemanticsNode = onAllNodes(isRoot()).fetchSemanticsNodes().first()

private fun SemanticsNode.px(dp: Dp): Float = dp.value * layoutInfo.density.density

private fun SemanticsNodeInteractionsProvider.matching(matchers: Array<out SemanticsMatcher>): List<SemanticsNode> =
    onAllNodes(matchers.reduce { a, b -> a or b }, useUnmergedTree = true).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }

private fun report(what: String, problems: List<String>) {
    if (problems.isNotEmpty()) fail("$what:\n" + problems.joinToString("\n"))
}

// Nodes matched by any of the matchers must not intersect each other by more than the tolerance in both axes; a node and its own descendant are not a pair.
@OptIn(ExperimentalTestApi::class)
fun SemanticsNodeInteractionsProvider.assertNoOverlap(vararg matchers: SemanticsMatcher, tolerance: Dp = DefaultOverlap) {
    val nodes = matching(matchers)
    if (nodes.size < 2) fail("assertNoOverlap needs at least two placed nodes, found ${nodes.size}")
    report("overlapping nodes", overlapProblems(nodes.map { it.placed() }, window().px(tolerance)))
}

private fun SemanticsNode.placed() = Placed(label(), boundsInRoot, this)

private fun SemanticsNode.windowRect() = Rect(positionInRoot, size.toSize())

// Like assertNoOverlap, but only between the two groups: members of one group may overlap each other, as the notes of a pile do.
@OptIn(ExperimentalTestApi::class)
fun SemanticsNodeInteractionsProvider.assertApart(first: SemanticsMatcher, second: SemanticsMatcher, tolerance: Dp = DefaultOverlap) {
    val a = matching(arrayOf(first))
    val b = matching(arrayOf(second)).filter { other -> a.none { it.id == other.id } }
    if (a.isEmpty() || b.isEmpty()) fail("assertApart needs placed nodes in both groups, found ${a.size} and ${b.size}")
    val tolerancePx = window().px(tolerance)
    report("groups overlap", a.flatMap { left -> b.flatMap { right -> overlapProblems(listOf(left.placed(), right.placed()), tolerancePx) } })
}

@OptIn(ExperimentalTestApi::class)
fun SemanticsNodeInteractionsProvider.assertInsideWindow(vararg matchers: SemanticsMatcher, tolerance: Dp = DefaultTolerance) {
    val nodes = matching(matchers)
    if (nodes.isEmpty()) fail("assertInsideWindow found no placed node")
    val root = window()
    val window = root.windowRect()
    val outside = nodes.filter { it.boundsInRoot.sticksOutOf(window, root.px(tolerance)) }
    report("nodes outside the window", outside.map { "${it.label()} ${it.boundsInRoot} leaves the window $window" })
}

@OptIn(ExperimentalTestApi::class)
fun SemanticsNodeInteractionsProvider.assertNoticeOnScreen(tolerance: Dp = DefaultTolerance) {
    val notices = matching(arrayOf(hasTestTag(NOTICE_TAG)))
    if (notices.isEmpty()) fail("assertNoticeOnScreen found no placed notice")
    val root = window()
    val window = root.windowRect()
    val problems = notices.flatMap { notice ->
        val bounds = notice.boundsInRoot
        listOfNotNull(
            "notice $bounds is empty".takeIf { bounds.isEmpty },
            "notice $bounds leaves the window $window".takeIf { bounds.sticksOutOf(window, root.px(tolerance)) },
        )
    }
    report("a shown notice is not on screen", problems)
}

// A matched node lies inside the window and its container (nearest ancestor matching `container`, else the semantic parent) and is not cut by an ancestor.
@OptIn(ExperimentalTestApi::class)
fun SemanticsNodeInteractionsProvider.assertInsideParent(
    vararg matchers: SemanticsMatcher,
    container: SemanticsMatcher? = null,
    tolerance: Dp = DefaultTolerance,
) {
    val nodes = matching(matchers)
    if (nodes.isEmpty()) fail("assertInsideParent found no placed node")
    val root = window()
    val window = root.windowRect()
    val problems = nodes.flatMap { node ->
        val parent = if (container == null) node.parent else generateSequence(node.parent) { it.parent }.firstOrNull { container.matches(it) }
        insideProblems(node, parent?.boundsInRoot, window, root.px(tolerance))
    }
    report("nodes outside their parent or window", problems)
}

private val HorizontalScroll = SemanticsProperties.HorizontalScrollAxisRange

private fun SemanticsNode.scrollsUnder(dock: SemanticsNode): Boolean =
    generateSequence(parent) { it.parent }.any { SemanticsProperties.VerticalScrollAxisRange in it.config && !it.isAncestorOf(dock) }

// The sweep of a screen: every text under `scope` is inside the window sideways, is not cut and does not intersect another text.
// Rows that scroll under an opaque dock do not intersect what stands on it.
@OptIn(ExperimentalTestApi::class)
fun SemanticsNodeInteractionsProvider.assertTextsLaidOut(
    scope: SemanticsMatcher = isRoot(),
    ignore: (String) -> Boolean = { false },
    tolerance: Dp = DefaultOverlap,
) {
    val root = window()
    val window = root.windowRect().copy(bottom = Float.MAX_VALUE)
    val scopes = onAllNodes(scope, useUnmergedTree = true).fetchSemanticsNodes()
    val texts = scopes.flatMap { it.placedTree() }.distinctBy { it.id }.filter { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.isNotBlank() } == true && !ignore(node.label()) && !node.boundsInRoot.isEmpty
    }
    val tolerancePx = root.px(tolerance)
    val problems = texts.flatMap { node ->
        val sideways = generateSequence(node.parent) { it.parent }.any { HorizontalScroll in it.config }
        val text = node.config.getOrNull(SemanticsProperties.Text)!!.joinToString(" ")
        val layout = node.textLayout()
        val shown = node.shownFontSize()
        val cut = layout != null && layout.isClipped(shown) && (text.none(Char::isWhitespace) || layout.heightOverflows(shown))
        listOfNotNull(
            "${node.label()} ${node.boundsInRoot} leaves the window".takeIf { !sideways && node.boundsInRoot.sticksOutOf(window, tolerancePx) },
            "${node.label()} is cut".takeIf { cut },
        )
    }
    val docks = onAllNodes(hasTestTag(DOCK_TAG), useUnmergedTree = true).fetchSemanticsNodes()
    val dockOf = texts.associateWith { text -> docks.firstOrNull { it.isAncestorOf(text) } }
    val overlaps = texts.flatMapIndexed { i, a ->
        texts.drop(i + 1)
            .filterNot { b -> dockOf[b]?.let(a::scrollsUnder) == true || dockOf[a]?.let(b::scrollsUnder) == true }
            .flatMap { b -> overlapProblems(listOf(a.placed(), b.placed()), tolerancePx) }
    }
    report("texts laid out badly", problems + overlaps)
}
