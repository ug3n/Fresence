package app.fresence.ui.app

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import kotlin.test.fail

fun SemanticsNodeInteraction.assertLabelsDoNotOverlap() {
    val labeled = labeledLeaves(fetchSemanticsNode())
    val clashes = labeled.flatMapIndexed { i, a ->
        labeled.drop(i + 1).filter { b -> a.second.overlaps(b.second) }.map { b -> a to b }
    }
    if (clashes.isNotEmpty()) fail(clashes.joinToString("\n") { (a, b) -> "\"${a.first}\" ${a.second} overlaps \"${b.first}\" ${b.second}" })
}

private fun labeledLeaves(node: SemanticsNode): List<Pair<String, Rect>> {
    if (node.children.isNotEmpty()) return node.children.flatMap(::labeledLeaves)
    val label = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString()
    return if (label == null || node.boundsInRoot.isEmpty) emptyList() else listOf(label to node.boundsInRoot)
}
