package app.fresence.client.tiles

import fresence.content.v1.Scene
import kotlinx.coroutines.test.runTest
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val AIR = 6f
private const val CORE = 0.75f
private const val CORE_AIR = 2f
private val sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)
private val values = listOf("2", "12", "62%", "128", "+24°", "100%", "88888", "Go!")
private val small = listOf(
    "layout: 'side'",
    "layout: 'side', look: 'grow', share: 1",
    "layout: 'side', look: 'stack', count: 9",
    "layout: 'cut'",
    "layout: 'center'",
)

private suspend fun drawn(options: String, cols: Int, rows: Int): Scene {
    val code = "tile({ name: 'W', render: t => widget(t, { $options }) });"
    return assertIs<TileResult.Ok<Scene>>(TileRunner("w", code).render(TileInput(cols, rows, 0)), options).value
}

private fun apart(one: Box, other: Box) = max(-one.overlapX(other), -one.overlapY(other))

class WidgetAirTest {
    @Test
    fun theLabelTheValueTheUnitAndTheBadgeOfAPosterNeverCrowdEachOther() = runTest {
        val crowded = mutableListOf<String>()
        for (value in values) {
            for (words in listOf("label: 'Laptop', unit: 'cups'", "label: 'Бег подряд', unit: 'дней'", "label: 'Laptop', foot: 'on battery'")) {
                for (look in listOf("look: 'bold'", "look: 'grow', share: 1")) {
                    for ((cols, rows) in sizes) {
                        val options = "layout: 'poster', $look, icon: 'bolt', value: '$value', $words"
                        val parts = drawn(options, cols, rows).items().filter { it.name in listOf("label", "value", "unit", "badge") }
                        for ((at, one) in parts.withIndex()) {
                            for (other in parts.drop(at + 1)) {
                                val gap = apart(one.box, other.box)
                                if (gap < AIR) crowded += "${cols}x$rows $options: ${one.name} and ${other.name} are $gap apart"
                            }
                        }
                    }
                }
            }
        }
        assertEquals(emptyList(), crowded.take(10), "${crowded.size} crowded")
    }

    @Test
    fun theValueAndTheUnitOfAWideWidgetStandClearOfItsShape() = runTest {
        val wrong = mutableListOf<String>()
        for (value in values) {
            for (unit in listOf("", "cups", "дней", "чашек", "минут")) {
                for (words in listOf("", ", foot: 'today'")) {
                    for (look in listOf("bold", "soft", "grow", "fill", "band")) {
                        val options = "look: '$look', share: 1, icon: 'bolt', value: '$value', label: 'Coffee', unit: '$unit'$words"
                        val items = drawn(options, 4, 2).items()
                        val shape = items.filter { it.name == "badge" || it.name == "halo" && look == "band" }.map { it.box }
                        val beside = items.filter { it.name == "value" || it.name == "unit" }
                        if (unit.isNotEmpty() && beside.none { it.name == "unit" }) wrong += "$options: no unit"
                        for (one in beside) {
                            val gap = shape.minOf { apart(one.box, it) }
                            if (gap < AIR) wrong += "$options: ${one.name} is $gap from the shape"
                        }
                    }
                }
            }
        }
        assertEquals(emptyList(), wrong.take(10), "${wrong.size} wrong")
    }

    @Test
    fun aValueOnAShapeOfASmallTileStaysInsideItWithAir() = runTest {
        val crossed = mutableListOf<String>()
        for (value in values) {
            for (shape in listOf("cookie9", "burst")) {
                for (look in small) {
                    for ((cols, rows) in listOf(1 to 1, 2 to 1)) {
                        if (cols == 2 && look != "layout: 'center'") continue
                        val options = "$look, icon: 'bolt', shape: '$shape', value: '$value'"
                        val items = drawn(options, cols, rows).items()
                        val words = items.single { it.name == "value" }.box
                        val badge = items.firstOrNull { it.name == "badge" }?.box ?: continue
                        val reach = hypot(
                            max(badge.centreX - words.left, words.right - badge.centreX),
                            max(badge.centreY - words.top, words.bottom - badge.centreY),
                        )
                        val room = min(badge.width, badge.height) / 2 * CORE - CORE_AIR
                        if (reach > room) crossed += "${cols}x$rows $options: reaches $reach of $room"
                    }
                }
            }
        }
        assertEquals(emptyList(), crossed.take(10), "${crossed.size} crossed")
    }

    @Test
    fun aPileOfManyIsAFewCopiesWholeInsideTheTile() = runTest {
        for ((cols, rows) in sizes) {
            val scene = drawn("look: 'stack', count: 12, icon: 'bolt', shape: 'burst', value: '12', label: 'Coffee', unit: 'cups'", cols, rows)
            val copies = scene.items().filter { it.name.startsWith("copy") }
            val cut = copies.map { it.name to it.box }
                .filter { (_, box) -> box.left < 0 || box.top < 0 || box.right > scene.width || box.bottom > scene.height }
            assertEquals((if (cols == 1) 0 else 2) to emptyList(), copies.size to cut.map { it.first }, "${cols}x$rows")
        }
    }
}
