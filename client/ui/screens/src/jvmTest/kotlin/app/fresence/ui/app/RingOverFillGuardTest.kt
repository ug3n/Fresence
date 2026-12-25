package app.fresence.ui.app

import kotlin.test.Test
import kotlin.test.assertEquals

class RingOverFillGuardTest {
    private val ui = inUiModules("src/commonMain/kotlin/app/fresence")

    private val translucentOrFillless = mapOf(
        "ui/settings/Widgets.kt" to "Modifier.border(2.dp, accent, CircleShape)",
    )

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun roundDiscsDrawTheirRingUnderTheFill() {
        val offenders = ui.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" }.map { root to it } }.flatMap { (root, file) ->
            val path = file.relativeTo(root).invariantSeparatorsPath
            val lines = file.readLines()
            lines.indices
                .filter { strokesCircle(lines, it) && translucentOrFillless[path]?.let { marker -> marker in lines[it] } != true }
                .map { "$path:${it + 1}: ${lines[it].trim()}" }
        }.toList()
        assertEquals(
            emptyList(),
            offenders,
            "a border stroked over a filled circle leaves a halo of the fill; use background(ring).padding(width).background(fill)",
        )
    }

    private fun strokesCircle(lines: List<String>, i: Int): Boolean {
        val line = lines[i]
        if ("border(" in line && "CircleShape" in line) return true
        if (!Regex("""\bborder\s*=\s*BorderStroke\(""").containsMatchIn(line)) return false
        return lines.subList((i - SURFACE_REACH).coerceAtLeast(0), i + 1).any { "shape = CircleShape" in it }
    }

    private companion object {
        const val SURFACE_REACH = 8
    }
}
