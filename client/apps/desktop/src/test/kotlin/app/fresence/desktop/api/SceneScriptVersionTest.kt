package app.fresence.desktop.api

import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

private val SCENES = """
function scene(version) {
    var nodes = [
        { id: "art", x: 36, y: 36, picture: { path: "/a.png", w: 72, h: 72 } },
        { id: "button", x: 100, y: 36, tap: { act: "play" }, shape: { w: 48, h: 48 }, fill: "primary" }
    ];
    var sent = { width: 152, height: 72, plate: "surface", nodes: nodes, back: { plate: "surface", nodes: nodes } };
    if (version !== undefined) sent.version = version;
    return sent;
}
function drawn(player, sent) {
    var taken = player.show(sent, 0, true);
    return [taken, player.roots.length, picturesOf(sent).length, tapTargets(sent, 0).length].join(" ");
}
"""

class SceneScriptVersionTest {
    private fun asked(steps: String): String = runBlocking {
        QuickJs.create(Dispatchers.Unconfined).use { js ->
            js.loadScene()
            js.evaluate<String>("$SCENES\n$steps")
        }
    }

    @Test
    fun aSceneWithNoVersionIsDrawn() {
        assertEquals("true 2 1 1", asked("""drawn(createPlayer(), scene());"""))
    }

    @Test
    fun aSceneOfThePlayersVersionIsDrawn() {
        assertEquals("true 2 1 1", asked("""drawn(createPlayer(), scene(VERSION));"""))
    }

    @Test
    fun noPartOfANewerSceneIsDrawnNorWhatWasDrawnBefore() {
        val seen = asked(
            """
            var player = createPlayer();
            player.show(scene(), 0, true);
            [drawn(player, scene(VERSION + 1)), player.plateColor(), player.due(true)].join(", ");
            """,
        )

        assertEquals("false 0 0 0, #00000000, ", seen)
    }

    @Test
    fun theBackOfANewerSceneIsNotDrawnEither() {
        assertEquals("false 0 0 0", asked("""drawn(createPlayer(), sideOf(scene(VERSION + 1), true));"""))
    }

    @Test
    fun anUnknownNodeOfThePlayersVersionIsSkippedAndTheRestDrawn() {
        val seen = asked(
            """
            var sent = scene(VERSION);
            sent.nodes.splice(1, 0, { id: "later", x: 1, y: 1, hologram: { depth: 3 } });
            var player = createPlayer();
            player.show(sent, 0, true);
            player.roots.map(function (node) { return node.id; }).join(" ");
            """,
        )

        assertEquals("art button", seen)
    }
}
