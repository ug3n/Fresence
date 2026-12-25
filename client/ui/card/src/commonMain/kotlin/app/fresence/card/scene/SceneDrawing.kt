package app.fresence.card.scene

import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.vector.PathParser
import app.fresence.uikit.theme.Motion

/** The outline of a path node. A new one with the same steps is reached point by point, any other takes over at once, as in CSS `d`. */
internal class LiveDrawing {
    private var words = ""
    private var steps: List<PathSegment.Type> = emptyList()
    private var points = LivePoints(FloatArray(0))
    private val path = Path()
    private var drawn: Pair<Int, Float>? = null

    fun aim(next: String, animate: Boolean) {
        if (next == words) return
        words = next
        val segments = parsed(next)
        val outline = segments.flatMap { it.reached() }.toFloatArray()
        val before = steps
        steps = segments.map { it.type }
        if (steps == before) {
            points.aim(outline, animate)
        } else {
            points = LivePoints(outline)
            drawn = null
        }
    }

    /** Whether it still moves. */
    fun step(dt: Float): Boolean {
        points.step(dt, Motion.sceneShape)
        return !points.resting
    }

    fun path(unit: Float): Path {
        val wanted = points.version to unit
        if (drawn == wanted) return path
        drawn = wanted
        path.rewind()
        val at = points.points
        var i = 0
        fun next() = at[i++] * unit
        for (step in steps) {
            when (step) {
                PathSegment.Type.Move -> path.moveTo(next(), next())
                PathSegment.Type.Line -> path.lineTo(next(), next())
                PathSegment.Type.Quadratic, PathSegment.Type.Conic -> path.quadraticTo(next(), next(), next(), next())
                PathSegment.Type.Cubic -> path.cubicTo(next(), next(), next(), next(), next(), next())
                PathSegment.Type.Close -> path.close()
                PathSegment.Type.Done -> Unit
            }
        }
        return path
    }
}

private fun parsed(words: String): List<PathSegment> = try {
    PathParser().parsePathString(words).toPath().iterator().asSequence().filter { it.type != PathSegment.Type.Done }.toList()
} catch (_: IllegalArgumentException) {
    emptyList()
}

/** The points a step adds; every step but a move starts where the last one ended. */
private fun PathSegment.reached(): List<Float> = if (type == PathSegment.Type.Move) points.asList() else points.drop(2)
