package app.fresence.desktop.api

import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

private val TILE = """
var button = { id: "b", x: 38, y: 36, tap: { act: "like" }, shape: { w: 40 } };
var nodes = [button, { id: "p", x: 110, y: 36, picture: { path: "/cat.png" } }];
var bare = { width: 152, height: 72, plate: "surface", nodes: nodes };
var sided = { width: 152, height: 72, plate: "surface", nodes: nodes, back: { plate: "primary", nodes: [] } };
var tapped = { width: 152, height: 72, plate: "surface", nodes: nodes, tap: { act: "open" } };
function at(scene, x, y) {
    var player = createPlayer();
    var targets = present(player, scene, false, null, false, null, 0, false).targets;
    var aimed = aim(scene, targets, x, y, 304, 144);
    var action = tapAction(scene, aimed);
    return action.kind + (action.tap ? " " + action.tap.act : "") + (aimed ? " " + aimed.dip.toFixed(3) : "");
}
"""

class SceneScriptSurfaceTest {
    private fun asked(steps: String): String = runBlocking {
        QuickJs.create(Dispatchers.Unconfined).use { js ->
            js.loadScene()
            js.evaluate<String>("$TILE\n$steps")
        }
    }

    @Test
    fun aPressOnANodeSendsItsTapAndSinksItBySixPixels() {
        assertEquals("send like 0.075", asked("""at(sided, 76, 72);"""))
    }

    @Test
    fun aPressBesideTheNodesTurnsSendsTheTapOfTheSceneOrDoesNothing() {
        val seen = asked("""[at(sided, 290, 72), at(tapped, 290, 72), at(bare, 290, 72)].join(", ");""")

        assertEquals("turn 0.020, send open 0.020, none", seen)
    }

    @Test
    fun presentingATurnedTileGivesTheFilesAndTargetsOfTheSideThatFacesTheUser() {
        val seen = asked(
            """
            var player = createPlayer();
            var front = present(player, sided, false, null, false, null, 0, false);
            var back = present(player, sided, true, null, false, null, 0, true);
            [front.files, front.targets.length, back.files.length, back.targets.length].join(" ");
            """,
        )

        assertEquals("/cat.png 1 0 0", seen)
    }

    @Test
    fun aTileNotSeenOrAtRestForgetsWhenItsLastFrameWas() {
        val seen = asked(
            """
            var player = createPlayer();
            present(player, bare, false, null, false, null, 0, false);
            function plan(seen) { var of = schedule(player, seen, true); return of.wait + " " + of.forget; }
            var rest = plan(true);
            present(player, { width: 72, height: 72, plate: "surface", nodes: bare.nodes }, false, null, false, null, 0, true);
            [rest, plan(true), plan(false)].join(", ");
            """,
        )

        assertEquals("null true, 0 false, null true", seen)
    }

    @Test
    fun aFrameIsAtMostATenthOfASecondAndTheFirstOneASixtieth() {
        val seen = asked("""[dtOf(5000, 0), dtOf(5000, 4968), dtOf(5000, 1000), dtOf(5000, 6000)].map(function (s) { return s.toFixed(4); }).join(" ");""")

        assertEquals("0.0167 0.0320 0.1000 0.0000", seen)
    }
}
