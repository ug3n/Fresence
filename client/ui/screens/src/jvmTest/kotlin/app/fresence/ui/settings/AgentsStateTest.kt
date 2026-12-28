package app.fresence.ui.settings

import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileRun
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class AgentsHost : TileAgentHost {
    override val state = MutableStateFlow<TileAgentState>(TileAgentState.Off)
    override val run = MutableStateFlow<TileRun?>(null)
    var taken: Int? = null

    override suspend fun connect() {
        state.value = taken?.let { TileAgentState.PortTaken(it) } ?: TileAgentState.Serving("http://127.0.0.1:1/mcp", "key")
    }

    override suspend fun disconnect() {
        state.value = TileAgentState.Off
    }

    override suspend fun agents() = listOf(TileAgentProgram("helper", "Helper", starts = true, picked = false))

    override suspend fun start(tile: String, agent: String) = false

    override suspend fun stop() = Unit

    override fun said() = ""
}

class AgentsStateTest : MainClockTest() {
    private val host = AgentsHost()
    private val put = mutableListOf<String>()

    private fun TestScope.state() = closing(AgentsState(host)).also { runCurrent() }

    private fun TestScope.act(state: AgentsState, block: AgentsState.() -> Unit) {
        state.block()
        runCurrent()
    }

    private val AgentsState.outside get() = uiState.value!!.outside

    private fun comes(client: String) {
        host.state.value = TileAgentState.Serving("http://127.0.0.1:1/mcp", "key", client)
    }

    @Test
    fun copyStartsTheHostAndCopiesItsSettings() = runTestOnMain {
        val state = state()

        act(state) { copy(put::add) }

        val settings = put.single()
        assertTrue("http://127.0.0.1:1/mcp" in settings && "Bearer key" in settings)
        assertEquals(OutsideAgent.Offered(copied = true), state.outside)
    }

    @Test
    fun aClientThatConnectsIsNamedAndTheCopiedHintGoes() = runTestOnMain {
        val state = state()
        act(state) { copy(put::add) }

        comes("cursor")
        runCurrent()
        assertEquals(OutsideAgent.Here("cursor"), state.outside)

        act(state) { disconnect() }
        assertEquals(OutsideAgent.Offered(), state.outside)
    }

    @Test
    fun aTakenPortShowsItsReasonAndCopiesNothing() = runTestOnMain {
        host.taken = 8123
        val state = state()

        act(state) { copy(put::add) }

        assertEquals(OutsideAgent.PortTaken(8123), state.outside)
        assertTrue(put.isEmpty())
    }

    @Test
    fun aFoundAgentSignedOutOfSaysSo() = runTestOnMain {
        val state = state()

        host.run.value = TileRun.Failed("tile", "Helper", outOfTime = false, signedOut = true)
        runCurrent()

        assertTrue(state.uiState.value!!.found.single().signedOut)
    }

    @Test
    fun thereIsNoRowWithoutAHost() = runTestOnMain {
        val state = closing(AgentsState(null))
        runCurrent()

        assertNull(state.uiState.value)
    }
}
