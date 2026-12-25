package app.fresence.model

import app.fresence.model.scene.TileAgentState
import kotlin.test.Test
import kotlin.test.assertFalse

class TileAgentStateTest {
    @Test
    fun aPrintedStateKeepsTheTokenOut() {
        val serving: TileAgentState = TileAgentState.Serving("http://127.0.0.1:8790/mcp", "secret")

        assertFalse("secret" in "$serving")
    }
}
