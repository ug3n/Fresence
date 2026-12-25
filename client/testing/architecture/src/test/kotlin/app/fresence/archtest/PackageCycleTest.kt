package app.fresence.archtest

import kotlin.test.Test
import kotlin.test.assertEquals

internal object PackageCycles {
    private const val ROOT = "root"
    private const val GENERATED = "resources"
    private val PACKAGE_LINE = Regex("""^package\s+[\w.]+""", RegexOption.MULTILINE)

    val MODULE_ROOTS = mapOf("screens" to "app.fresence.ui", "card" to "app.fresence.card", "core" to "app.fresence.client")

    private fun node(path: List<String>): String {
        val first = path.firstOrNull()
        return if (first != null && path.size > 1 && first.first().isLowerCase()) first else ROOT
    }

    private fun uses(units: List<SourceUnit>, module: String, root: String): Map<String, Set<String>> {
        val use = Regex("""(?<![\w.])${Regex.escape(root)}\.((?:\w+\.)*(?:\w+|\*))""")
        val edges = HashMap<String, MutableSet<String>>()
        for (unit in Structure.main(units)) {
            if (unit.module != module || (unit.pkg != root && !unit.pkg.startsWith("$root."))) continue
            val from = unit.pkg.removePrefix(root).removePrefix(".").substringBefore('.').ifEmpty { ROOT }
            val code = PACKAGE_LINE.replace(SourceScan.blank(unit.source), "")
            for (match in use.findAll(code)) {
                val to = node(match.groupValues[1].split('.'))
                if (to != from && to != GENERATED) edges.getOrPut(from) { HashSet() } += to
            }
        }
        return edges
    }

    private fun reaches(edges: Map<String, Set<String>>, from: String, target: String): Boolean {
        val seen = HashSet<String>()
        val next = ArrayDeque(listOf(from))
        while (next.isNotEmpty()) {
            for (to in edges[next.removeFirst()].orEmpty()) {
                if (to == target) return true
                if (seen.add(to)) next.add(to)
            }
        }
        return false
    }

    fun onCycles(units: List<SourceUnit>, module: String, root: String): Set<String> {
        val edges = uses(units, module, root)
        return edges.flatMap { (from, targets) -> targets.filter { reaches(edges, it, from) }.map { "$module: $from -> $it" } }.toSet()
    }

    fun listed(module: String, lines: String): List<String> = lines.lines().filter { it.isNotBlank() }.flatMap { line ->
        val from = line.substringBefore(':').trim()
        line.substringAfter(':').trim().split(' ').map { "$module: $from -> $it" }
    }
}

class PackageCycleTest {
    private val units = Structure.scan()
    private val found = PackageCycles.MODULE_ROOTS.flatMap { (module, root) -> PackageCycles.onCycles(units, module, root) }.toSet()
    private val known = CYCLES_TODAY.flatMap { (module, lines) -> PackageCycles.listed(module, lines) }.toSet()

    @Test
    fun noNewEdgeOnAPackageCycle() {
        assertEquals(emptyList(), (found - known).sorted(), "move the symbol to a leaf package or invert the dependency")
    }

    @Test
    fun aBrokenEdgeLeavesTheBaseline() {
        assertEquals(emptyList(), (known - found).sorted(), "delete the edge from CYCLES_TODAY")
    }

    @Test
    fun theRuleFindsItsFixtures() {
        fun unit(pkg: String, source: String) = SourceUnit("ui", "commonMain", pkg, "F.kt", "package $pkg\n$source")
        val files = listOf(
            unit("r", "import r.a.Screen"),
            unit("r.a", "import r.b.deep.Model\nimport r.resources.Res"),
            unit("r.b.deep", "val x = r.RootThing()"),
            unit("r.c", "import r.a.Screen\n// r.d.Comment\nval s = \"r.d.Text\""),
            unit("r.d", "import r.d.Own"),
        )
        assertEquals(
            setOf("ui: root -> a", "ui: a -> b", "ui: b -> root"),
            PackageCycles.onCycles(files, "ui", "r"),
        )
        assertEquals(listOf("ui: a -> b", "ui: a -> root"), PackageCycles.listed("ui", "\n  a: b root\n"))
    }

    private companion object {
        val CYCLES_TODAY = mapOf(
            "screens" to "",
            "card" to """
                media: tile
                tile: media
            """,
            "core" to "",
        )
    }
}
