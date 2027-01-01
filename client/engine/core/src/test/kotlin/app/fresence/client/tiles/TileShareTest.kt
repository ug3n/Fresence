package app.fresence.client.tiles

import fresence.content.v1.TileState
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val NOW = 1_800_000_000_000

private const val RECORD = "record: { city: { type: 'text', label: 'City', friends: true }, client: { type: 'text', label: 'Client' } }, " +
    "sample: { records: [{ city: 'Oslo', client: 'Anna' }] }, on: { cheer: { label: 'Cheer', friends: true, add: t => ({ city: t.shared.last }) } }"

private const val SEES = "Object.keys(t).filter(k => ['data', 'inputs', 'state', 'settings', 'records', 'today', 'shared'].includes(k))" +
    ".join() + ' ' + t.shared.last + ' ' + t.waiting.length + ' ' + t.people.ab"

private fun program(share: String) = "tile({ api: 2, name: 'T', $RECORD, share: t => $share, render: t => [text($SEES, 0, 0, 12)] });"

private const val LAST_CITY = "({ last: t.records[0].city })"

class TileShareTest {
    private fun runner(share: String) = TileRunner("t", program(share), newApi = true)

    private fun input(shared: String? = null) = TileInput(
        cols = 1,
        rows = 1,
        now = NOW,
        people = mapOf("ab" to "Bo"),
        shared = shared?.let { Json.decodeFromString<JsonObject>(it) },
        waiting = shared?.let { Json.decodeFromString<JsonArray>("""[{"id":"1","at":$NOW,"by":"ab","act":"cheer"}]""") },
    )

    private suspend fun TileRunner.drawn(input: TileInput) =
        assertIs<TileResult.Ok<*>>(render(input)).value.toString().substringAfterLast("text=").substringBefore(",")

    private suspend fun fault(share: String) = assertIs<TileResult.Failed>(runner(share).share(input())).problem.describe()

    @Test
    fun `the owner draws from what share returns and a friend from what was sent`() = runTest {
        val runner = runner(LAST_CITY)

        assertEquals("""{"last":"Oslo"}""", assertIs<TileResult.Ok<JsonObject>>(runner.share(input())).value.toString())
        assertEquals("shared Oslo 0 Bo", runner.drawn(input()))
        assertEquals("shared Rome 1 Bo", runner.drawn(input("""{"last":"Rome"}""")))
    }

    @Test
    fun `a field with no friends and a set over 16 KiB do not leave`() = runTest {
        assertContains(fault("({ all: t.records })"), "\"client\"")
        assertContains(fault("({ big: 'ф'.repeat(8200) })"), "at most 16384 bytes")
        assertContains(fault("t.records.length"), "returns an object")
    }

    @Test
    fun `an act open to friends gets the view they have`() = runTest {
        TileEngine("t", program(LAST_CITY), newApi = true).use { engine ->
            val added = engine.added(TileState(), TileAct("cheer", NOW, who = "ab", shared = Json.decodeFromString("""{"last":"Rome"}""")))

            assertEquals("""{"city":"Rome"}""", assertIs<TileResult.Ok<JsonObject>>(added).value.toString())
        }
    }

    @Test
    fun `the check refuses friends with no share`() = runTest {
        TileApi.builtAs("0-dev")
        val code = "tile({ api: 2, $RECORD, facts: {}, render: () => [rect(8, 8, 56, 56, 8, { id: 'form', fill: 'primary' })] });"

        assertContains(assertIs<TilePut.Refused>(Workbench(this).bench.put("cheers", code)).findings.single().problem.describe(), "share(t)")
    }
}
