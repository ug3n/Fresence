package app.fresence.client.tiles

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TileAddsTest {
    private suspend fun TestScope.badAdds(add: String, ask: String = ""): List<Pair<String, AddFault>> {
        TileApi.builtAs("0-dev")
        val record = "{ ml: { type: 'number' }, note: { type: 'text' }, drink: { type: 'choice', choices: ['tea', 'water'] } }"
        val code = "tile({ api: 2, record: $record, on: { cup: { label: 'Cup', $ask add: () => $add } }, " +
            "render: () => ({ nodes: [], tap: 'cup' }) });"
        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", code))
        return put.findings.map { it.problem }.filterIsInstance<TileLook.BadAdd>().map { it.field to it.wrong }
    }

    @Test
    fun aTapThatAddsWhatTheRecordCannotHoldIsReported() = runTest {
        assertEquals(listOf("cups" to AddFault.UNDECLARED), badAdds("({ cups: 1 })"))
        assertEquals(listOf("ml" to AddFault.WRONG_TYPE), badAdds("({ ml: 'a lot' })"))
        assertEquals(listOf("drink" to AddFault.WRONG_TYPE), badAdds("({ drink: 'beer' })"))
        assertEquals(listOf("note" to AddFault.TOO_LONG), badAdds("({ note: 'x'.repeat(201) })"))
        assertEquals(emptyList(), badAdds("({ ml: 250, note: 'x'.repeat(200), drink: 'tea' })"))
    }

    @Test
    fun theFieldThePersonFillsIsNotJudgedByWhatAddReturnsForIt() = runTest {
        assertEquals(emptyList(), badAdds("({ note: 5, ml: 1 })", ask = "ask: 'note',"))
        assertEquals(listOf("ml" to AddFault.WRONG_TYPE), badAdds("({ ml: 'a lot' })", ask = "ask: 'note',"))
    }
}
