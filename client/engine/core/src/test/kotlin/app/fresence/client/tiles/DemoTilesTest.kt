package app.fresence.client.tiles

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val COUNTER = "```js\ntile({ name: \"Cactus\", state: { n: 0 }, " +
    "on: { eat: { label: \"eat\", run: (s) => ({ n: s.n + 1 }) } }, sample: { n: 0 }, " +
    "render: ({ data }) => ({ nodes: [text(\"eaten \" + data.n, 0, 0, 12)] }) });\n```"

class DemoTilesTest {
    @Test
    fun theDemoSendsTheGuideAndShowsThePastedProgramItself() = runTest {
        TileApi.closeAgain()
        val engine = localTiles(backgroundScope, "here".encodeUtf8(), StandardTestDispatcher(testScheduler))
        val agent = SampleAgent(DemoClock(), agentScope = backgroundScope, tileEngine = engine)
        val tiles = agent.customTiles
        val id = tiles.newCustomTile()

        assertTrue(TileGuide.chatText() in tiles.tileTask(id, "a cat eats a cactus"))

        val version = assertIs<TilePasted.Added>(tiles.pasteTile(id, COUNTER)).version
        val look = TileLook(id, version, TileSize(2, 2), null, TileSetup())
        tiles.placeTile(look, emptyList())

        suspend fun onCard(text: String) = agent.model.first { model ->
            model.roomlessReadings.values.any { elements ->
                elements.any { (element, value) -> element.value == TILE_PREFIX + id && text in value.toString() }
            }
        }
        onCard("eaten 0")
        tiles.actOnTile(id, "eat")
        onCard("eaten 1")
        assertEquals("Cactus", agent.model.value.me?.content?.tiles?.get(id)?.name)
        assertEquals("eaten 1", tiles.tilePreview(flowOf(look.copy(version = null))).first { "eaten 1" in it.toString() }.scene?.nodes?.single()?.text?.text)
    }
}
