package app.fresence.card.tile

import app.fresence.protocol.TileRule
import app.fresence.protocol.TileRules
import app.fresence.ui.editor.preferredSizes
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

private val BatterySizes = (1..4).flatMap(::batterySizes).distinct()

class TileRulesTest {
    private fun targets(rule: TileRule): List<Target> {
        val forms = rule.layouts.map { it.form }.distinct().ifEmpty { listOf(null) }
        return forms.flatMap { form ->
            val sources = rule.layouts.filter { it.form == form }.flatMap { it.sources.orEmpty() }.distinct() + null
            sources.flatMap { source ->
                val wire = form?.toContent()
                val sizes = if (rule.type.toKind() == WidgetKind.BATTERY) BatterySizes else preferredSizes(rule.type.toKind(), wire, source)
                sizes.flatMap { size ->
                    shapesFor(size).map { shape -> Target(wire, source, size, shape) }
                }
            }
        }
    }

    @Test
    fun rulesAreFound() = assertTrue(TileRules.isNotEmpty(), "no rules generated from ${TileCases.path}/rules")

    @Test
    fun everyPreferredSizeHasALayoutWithoutCondition() {
        val missing = TileRules.flatMap { rule ->
            targets(rule).filter { target -> rule.layouts.none { it.condition == null && it.matches(target) } }.map { "${rule.type.wire}: $it" }
        }
        if (missing.isNotEmpty()) fail("no unconditional layout for:\n" + missing.joinToString("\n"))
    }

    @Test
    fun everyLayoutMatchesAPreferredSize() {
        val dead = TileRules.flatMap { rule ->
            val targets = targets(rule)
            rule.layouts.withIndex().filter { (_, layout) -> targets.none(layout::matches) }.map { "${rule.type.wire}: layout ${it.index}" }
        }
        if (dead.isNotEmpty()) fail("matches no preferred size:\n" + dead.joinToString("\n"))
    }

    @Test
    fun slotIdsAreUniqueInALayout() {
        val repeated = TileRules.flatMap { rule ->
            rule.layouts.withIndex().flatMap { (index, layout) ->
                layout.slots.groupBy { it.id }.filterValues { it.size > 1 }.keys.map { "${rule.type.wire}: layout $index: $it" }
            }
        }
        if (repeated.isNotEmpty()) fail("repeated slot ids:\n" + repeated.joinToString("\n"))
    }

    @Test
    fun edgeNamesAreUnique() {
        val names = TileCases.edges.map { "edges.json: ${it.name}" } +
            TileCases.ruleEdges.flatMap { (kind, edges) -> edges.map { "${kind.name.lowercase()}: ${it.name}" } }
        val repeated = names.groupBy { it }.filterValues { it.size > 1 }.keys
        assertTrue(repeated.isEmpty(), "repeated edge names: $repeated")
    }
}
