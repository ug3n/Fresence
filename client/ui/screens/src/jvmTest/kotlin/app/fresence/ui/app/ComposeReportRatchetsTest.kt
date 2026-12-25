package app.fresence.ui.app

import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ComposeReportRatchetsTest {
    @Test
    fun unstableParametersDoNotGrow() {
        val counts = STABILITY.mapValues { (module, _) ->
            composeReport(module, "composables.txt")?.let { report -> report.lineSequence().count { UNSTABLE_PARAMETER.containsMatchIn(it) } }
        }
        assumeReports(counts)
        val over = counts.filter { (module, count) -> count!! > STABILITY.getValue(module).unstableParameters }
        val ceilings = STABILITY.mapValues { it.value.unstableParameters }
        assertTrue(over.isEmpty(), "unstable parameters $counts, ceilings $ceilings; make the type stable or list it in compose-stability.conf")
    }

    @Test
    fun nonSkippableRestartableComposablesDoNotGrow() {
        val counts = STABILITY.mapValues { (module, _) ->
            composeReport(module, "composables.txt")?.let { report -> report.lineSequence().count { NON_SKIPPABLE.containsMatchIn(it) } }
        }
        assumeReports(counts)
        val over = counts.filter { (module, count) -> count!! > STABILITY.getValue(module).nonSkippable }
        val ceilings = STABILITY.mapValues { it.value.nonSkippable }
        assertTrue(over.isEmpty(), "non-skippable restartable composables $counts, ceilings $ceilings; make its parameters stable")
    }

    @Test
    fun theStabilityCountersSeeAnUnstableParameterAndANonSkippableComposable() {
        val report = "restartable skippable fun a.B(\n  stable x: Int\n  unstable y: Foo\n)\nrestartable scheme(\"[x]\") fun a.C(\n  unstable z: Bar\n)\n"
        assertEquals(2, report.lines().count { UNSTABLE_PARAMETER.containsMatchIn(it) })
        assertEquals(1, report.lines().count { NON_SKIPPABLE.containsMatchIn(it) })
    }

    private fun composeReport(module: String, suffix: String): String? =
        File(APP, "../unsynced/app/build/$module/compose-reports").listFiles().orEmpty().firstOrNull { it.name.endsWith("-$suffix") }?.readText()

    private fun assumeReports(counts: Map<String, Int?>) =
        assumeTrue("no compose reports for ${counts.filterValues { it == null }.keys}; compile with -PcomposeReports=true", counts.values.none { it == null })

    private data class Stability(val unstableParameters: Int, val nonSkippable: Int)

    private companion object {
        val APP = File("../..")
        val UNSTABLE_PARAMETER = Regex("""^\s+unstable \S""")
        val NON_SKIPPABLE = Regex("""^restartable (?!skippable)""")
        val STABILITY = mapOf("screens" to Stability(28, 0), "card" to Stability(21, 0))
    }
}
