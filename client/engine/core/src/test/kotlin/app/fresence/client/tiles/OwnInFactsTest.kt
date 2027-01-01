package app.fresence.client.tiles

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val SHOOTS = "record: { client: { type: 'text', label: 'Client' }, city: { type: 'text', label: 'City', friends: true }, " +
    "day: { type: 'date', label: 'Day' }, kind: { type: 'choice', label: 'Kind', choices: { w: 'Wedding', p: 'Portrait' } } }, " +
    "sample: { records: [{ client: 'Anna', city: 'Oslo', day: { year: 2027, month: 5, day: 2 }, kind: 'w' }] }"

private const val CUPS = "record: { ml: { type: 'number', label: 'Volume', value: 250 } }, sample: { records: [{ ml: 250 }] }, " +
    "states: { Goal: { records: [{ ml: 2000 }] }, Empty: { records: [] } }"

class OwnInFactsTest {
    private suspend fun TestScope.put(declared: String, type: String, value: String): TilePut.Added {
        TileApi.builtAs("0-dev")
        val facts = "facts: { said: { type: '$type', label: 'Said', value: t => $value } }"
        val code = "tile({ api: 2, $declared, $facts, render: () => ({ nodes: [rect(8, 8, 56, 56, 8, { id: 'form', fill: 'primary' })] }) });"
        return assertIs<TilePut.Added>(Workbench(this).bench.put("shoots", code))
    }

    private suspend fun TestScope.seen(declared: String, type: String, value: String) = put(declared, type, value).friendsSee

    @Test
    fun `an own field in a fact is named and one open to friends is not`() = runTest {
        val put = put(SHOOTS, "text", "t.records[0]?.client + ' in ' + t.records[0]?.city")

        assertEquals(listOf("Client"), put.friendsSee)
        val told = put.findings.single { it.problem is TileLook.FriendsSee }
        assertEquals(true, told.problem.describe().startsWith("friends will see: Client."))
        assertEquals(false, told.fault)
        assertEquals(emptyList(), seen(SHOOTS, "text", "t.records[0]?.city"))
    }

    @Test
    fun `a shortened or recased text and a title of a choice are found`() = runTest {
        for (cut in listOf("client.slice(0, 3)", "client.toUpperCase()", "client.split(' ')[1]", "client[0] + '.'")) {
            assertEquals(listOf("Client"), seen(SHOOTS, "text", "t.records[0]?.$cut"), cut)
        }
        assertEquals(listOf("Kind"), seen(SHOOTS, "text", "({ w: 'Wedding', p: 'Portrait' })[t.records[0]?.kind]"))
        assertEquals(listOf("Day"), seen(SHOOTS, "date", "t.records[0]?.day"))
    }

    @Test
    fun `a count, a sum and a constant name nothing`() = runTest {
        assertEquals(emptyList(), seen(SHOOTS, "text", "t.records.length + ' shoots, Wedding'"))
        assertEquals(emptyList(), seen(CUPS, "number", "sum(t.today, 'ml')"))
        assertEquals(listOf("Volume"), seen(CUPS, "text", "Math.round(t.records[0]?.ml) + ' ml'"))
    }

    @Test
    fun `an own value a fact gives only at a later moment is found`() = runTest {
        val moments = "$SHOOTS, moments: t => [t.nextDay - 1000]"

        assertEquals(listOf("Client"), seen(moments, "text", "t.time.hour === 23 && t.time.minute === 59 ? t.records[0]?.client : 'soon'"))
    }

    @Test
    fun `an own setting in a fact is named unless it is open to friends`() = runTest {
        fun nick(open: String) = "settings: { nick: { type: 'text', label: 'Nick', value: 'anna'$open }, goal: { type: 'number', value: 8 } }"

        assertEquals(listOf("Nick"), seen(nick(""), "text", "t.settings.nick"))
        assertEquals(listOf("goal"), seen(nick(""), "number", "t.settings.goal"))
        assertEquals(emptyList(), seen(nick(", friends: true"), "text", "t.settings.nick"))
    }
}
