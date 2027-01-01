package app.fresence.client.tiles

import app.fresence.model.toWire
import fresence.content.v1.Date
import fresence.content.v1.FieldValue
import fresence.content.v1.TileArt
import fresence.content.v1.TileFact
import fresence.content.v1.TilePlace
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

private const val NOW = 1_766_400_000_000L

private const val READ_AT = NOW - 90_000

private val states = buildJsonObject {
    putJsonObject("chess") {
        put("at", READ_AT)
        put("stale", true)
        putJsonObject("failed") { put("at", NOW - 1_000) }
    }
    putJsonObject("unread") { put("stale", false) }
}

private fun program(facts: String) = "tile({ api: 2, name: 'T', sample: { rating: 1520 }, facts: $facts, render: () => ({ nodes: [] }) });"

private suspend fun result(facts: String) = TileRunner("a", program(facts), newApi = true).draw(TileInput(2, 1, NOW, inputs = states))

private suspend fun art(facts: String): TileArt = assertIs<TileResult.Ok<TileArt>>(result(facts)).value

private suspend fun refused(facts: String): String = assertIs<TileProblem.Thrown>(assertIs<TileResult.Failed>(result(facts), facts).problem, facts).message

class TileFactsTest {
    @Test
    fun `facts come with the drawing in the order of the program`() = runTest {
        val art = art(
            """{
                rating: { type: 'number', label: 'Rating', unit: 'pt', min: 0, max: 3000, of: 'chess', value: t => t.data.rating },
                week: { type: 'number', label: 'This week', signed: true, value: () => undefined },
                mode: { type: 'choice', label: 'Mode', choices: { b: 'Blitz' }, value: () => 'b' },
                last: { type: 'text', label: 'Last', value: () => 'won' },
                day: { type: 'date', label: 'Day', value: () => ({ year: 2027, month: 1, day: 2, at: 5 }) },
                at: { type: 'time', label: 'At', value: () => 90 },
                where: { type: 'place', label: 'Where', value: () => ({ name: 'Oslo', lat: 59.91, lon: 10.75 }) },
            }""",
        )

        val readAt = Instant.fromEpochMilliseconds(READ_AT).toWire()
        assertEquals(TileFact(name = "rating", label = "Rating", unit = "pt", min = 0.0, max = 3000.0, at = readAt), art.facts.first())
        assertEquals(listOf("rating", "week", "mode", "last", "day", "at", "where"), art.facts.map { it.name })
        assertEquals(listOf("week"), art.facts.filter { it.signed }.map { it.name })
        val said = listOf(
            FieldValue(number = 1520.0),
            null,
            FieldValue(choice = "Blitz"),
            FieldValue(text = "won"),
            FieldValue(date = Date(2027, 1, 2)),
            FieldValue(time = 90),
            FieldValue(place = TilePlace(name = "Oslo", lat_e4 = 599_100, lon_e4 = 107_500)),
        )
        assertEquals(said, art.fact_sets.single().values.map { it.value_ })
        assertEquals(1, art.sizes.size)
    }

    @Test
    fun `a fact has the age of its input and a program cannot change it`() = runTest {
        val art = art(
            """{
                moved: { type: 'number', label: 'A', of: 'chess', value: t => { t.inputs.chess.at = 1; return 1; } },
                mode: { type: 'choice', label: 'B', of: 'chess', choices: { b: 'Blitz' }, value: () => 'b' },
                unread: { type: 'number', label: 'C', of: 'unread', value: () => undefined },
                own: { type: 'number', label: 'D', value: () => 1 },
            }""",
        )

        val readAt = Instant.fromEpochMilliseconds(READ_AT).toWire()
        assertEquals(listOf(readAt, readAt, null, null), art.facts.map { it.at })
    }

    @Test
    fun `a tile that is only a picture has no facts and no set`() = runTest {
        val art = art("{}")

        assertEquals(emptyList(), art.facts)
        assertEquals(emptyList(), art.fact_sets)
    }

    @Test
    fun `a wrong fact is refused by its name`() = runTest {
        assertContains(refused("{ a: { type: 'number', label: 'A', value: () => 'x' } }"), "facts.a.value")
        assertContains(refused("{ a: { type: 'colour', label: 'A', value: () => 'x' } }"), "facts.a.type")
        assertContains(refused("{ a: { type: 'text', value: () => 'x' } }"), "facts.a.label")
        assertContains(refused("{ a: { type: 'text', label: 'A' } }"), "facts.a.value")
        assertContains(refused("{ a: { type: 'text', label: 'A', of: 'ches', value: () => 'x' } }"), "facts.a.of: there is no input \"ches\"")
        assertContains(refused("{ a: { type: 'choice', label: 'A', choices: ['x'], value: () => 'y' } }"), "facts.a.value")
        assertContains(refused("{ a: { type: 'text', label: 'A', value: () => 'x'.repeat(81) } }"), "at most 8")
        assertContains(refused("Object.fromEntries(range(9, i => ['f' + i, { type: 'time', label: 'A', value: () => 1 }]))"), "at most 8")
    }
}
