package app.fresence.desktop.tileagent

import app.fresence.client.TestClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TilePut
import app.fresence.desktop.api.SilentLog
import app.fresence.model.AccountContent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val SUBJECTS = """{
    coffee: { color: "orange", icon: "local_cafe", shape: "sunny", look: "bold", label: "Coffee", value: "2", unit: "cups", foot: "awake" },
    weather: { color: "blue", icon: "rainy", shape: "cookie9", look: "bold", label: "Outside", value: "12°", unit: "", foot: "take umbrella" },
    trip: { color: "indigo", icon: "flight", shape: "softburst", look: "grow", share: 0.7, label: "Trip", value: "34", unit: "days", foot: "" },
    cat: { color: "pink", icon: "cat", shape: "clover4", look: "soft", label: "Cat", value: "Мяу", unit: "", foot: "" } }"""

class TileLayoutsTest {
    @Test
    fun theLookChecksHaveNothingToSayAboutAnyLayout() = runTest {
        val env = CoreEnv(
            TestScope(testScheduler),
            CoreDispatchers.of(UnconfinedTestDispatcher(testScheduler)),
            TestClock(testScheduler),
            SilentLog,
        )
        val account = MutableStateFlow<AccountContent?>(AccountContent())
        val bench = TileBench(env, account, { emptySet() }, { null }, { block -> account.update { block(it!!) } })
        val told = listOf("side", "poster", "cut", "center", "split").associateWith { layout ->
            val code = """const s = $SUBJECTS;
                tile({ sample: s.coffee, states: { weather: s.weather, trip: s.trip, cat: s.cat },
                    render: t => widget(t, { ...t.data, layout: "$layout" }) });"""
            assertIs<TilePut.Added>(bench.put(layout, code, schemes = tilePalettes)).findings
        }

        assertEquals(told.mapValues { "" }, told.mapValues { it.value.toString().removeSurrounding("[", "]") })
    }
}
