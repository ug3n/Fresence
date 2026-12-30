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
    fun aTileWhoseDataKeepsChangingComesToRestInCalmMotion() {
        val seen = asked(
            """
            var player = createPlayer();
            var awake = false;
            function newData(size) {
                var beats = { id: "beats", scale: { loop: { keys: [1, 2], seconds: 3 } }, shape: { w: size } };
                var scene = { width: 152, height: 72, plate: "surface", nodes: [beats] };
                awake = present(player, scene, false, null, false, null, 0, true).appeared || awake;
            }
            function framesOfTenSeconds() {
                var frames = 0;
                for (var ms = 0; ms < 10000; frames++) {
                    var wait = schedule(player, true, awake).wait;
                    if (wait === null) break;
                    ms += wait || 16;
                    player.step((wait || 16) / 1000, awake, ms);
                }
                return frames;
            }
            newData(40);
            var first = awake;
            framesOfTenSeconds();
            awake = false;
            framesOfTenSeconds();
            newData(48);
            [first, awake, framesOfTenSeconds() < 150, String(schedule(player, true, awake).wait)].join(" ");
            """,
        )

        assertEquals("true false true null", seen)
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
    fun onlyANodeThatChangedIsDrawnAnewInAStep() {
        val seen = asked(
            """
            var player = createPlayer();
            function word(size) { return { id: "w", text: { text: "hi", size: size } }; }
            function scene(size) {
                var beats = { id: "beats", scale: { loop: { keys: [1, 2], seconds: 3 } }, shape: { w: 40 } };
                var ends = { id: "ends", text: { text: "{until:9500:ms}" } };
                return { width: 152, height: 72, plate: "surface", nodes: [word(size), beats, ends] };
            }
            function views() { return player.roots.map(function (node) { return viewData(player, node, 1, 152, null); }); }
            function anew(move) {
                var before = views(), roots = player.roots;
                move();
                var names = player.roots.filter(function (node, i) { return views()[i] !== before[i]; }).map(function (node) { return node.id; });
                return (names.join(" ") || "none") + (player.roots === roots ? "" : ", new list");
            }
            function step(ms) { return function () { player.step(0.016, true, ms); }; }
            player.show(scene(16), 1000, false);
            step(1000)();
            var said = [anew(step(1016)), anew(step(2100)), anew(function () { player.time.wallMs = 4000; }), anew(function () {})];
            player.show(scene(20), 4000, true);
            said.push(anew(step(4000)));
            while (player.settling) step(4000)();
            said.push(anew(step(4000)), viewData(player, player.roots[0], 1, 152, null).runs[0].size);
            said.join("; ");
            """,
        )

        assertEquals("beats; beats ends; ends; none; w beats ends; beats; 20", seen)
    }

    @Test
    fun gooComesAsNumbersOnlyWhenAskedForAndUpToSixteenBlobs() {
        val seen = asked(
            """
            function drawn(count, fields) {
                var blobs = [];
                for (var i = 0; i < count; i++) blobs.push(20 + i, 30, 8);
                var player = createPlayer();
                player.show({ width: 152, height: 72, plate: "surface", nodes: [{ id: "g", fill: "primary", goo: { blobs: blobs } }] }, 0, false);
                var view = viewData(player, player.roots[0], 2, 304, null, fields);
                return view.shapes.length + " " + (view.goo ? view.goo.blobs.slice(3 * count - 3, 3 * count).join(",") + " " + view.goo.width : "traced");
            }
            [drawn(2, false), drawn(2, true), drawn(16, true), drawn(17, true)].join("; ");
            """,
        )

        assertEquals("1 traced; 0 21,30,8 164; 0 35,30,8 164; 1 traced", seen)
    }

    @Test
    fun aFrameIsAtMostATenthOfASecondAndTheFirstOneASixtieth() {
        val seen = asked("""[dtOf(5000, 0), dtOf(5000, 4968), dtOf(5000, 1000), dtOf(5000, 6000)].map(function (s) { return s.toFixed(4); }).join(" ");""")

        assertEquals("0.0167 0.0320 0.1000 0.0000", seen)
    }
}
