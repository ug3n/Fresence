package app.fresence.desktop.api

import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SCRIPT = "shell/link.mjs"
private const val CARD = """[{"id":"r","people":[{"id":"p","tiles":[{"id":"t","scene":{}}]}]}]"""

class ShellLinkScriptTest {
    private fun shown(steps: String): String = runBlocking {
        QuickJs.create(Dispatchers.Unconfined).use { js ->
            js.evaluate<Any?>(shellSource(SCRIPT))
            js.evaluate<String>(
                """
                var state = received($CARD);
                function seen() { var at = view(state, "r", "p", "t"); return at.kind + (at.dimmed ? " dimmed" : ""); }
                $steps
                """.trimIndent(),
            )
        }
    }

    @Test
    fun aClosedAppLeavesItsLastStateDimmedForTenMinutes() {
        val seen = shown(
            """
            state = lost(state, "closed", 1000);
            var first = seen();
            state = lost(state, "closed", 1000 + KEPT_MS - 1);
            var kept = seen();
            state = lost(state, "closed", 1000 + KEPT_MS);
            [first, kept, seen()].join(", ");
            """,
        )

        assertEquals("scene dimmed, scene dimmed, closed", seen)
    }

    @Test
    fun anApiTurnedOffClearsAtOnce() {
        assertEquals("off", shown("""state = lost(state, "off", 1000); seen();"""))
    }

    @Test
    fun anAppThatIsStillStartingDoesNotClearTheDimmedState() {
        val seen = shown(
            """
            state = lost(state, "closed", 1000);
            state = lost(state, "off", 2000);
            var starting = seen();
            state = lost(state, "off", 2000 + STARTING_MS);
            [starting, seen()].join(", ");
            """,
        )

        assertEquals("scene dimmed, off", seen)
    }

    @Test
    fun aTileTheCardNoLongerShowsIsNotShownAndComesBack() {
        val seen = shown(
            """
            state = received([]);
            var gone = seen();
            state = received($CARD);
            [gone, seen()].join(", ");
            """,
        )

        assertEquals("hidden, scene", seen)
    }

    @Test
    fun aTileToShowInsteadOfItsSceneHasItsLabelOrTheNameOfItsKindAndAWordToReload() {
        val seen = shown(
            """
            function labelled(tile) {
                state = received([{ id: "r", people: [{ id: "p", tiles: [Object.assign({ id: "t", scene: {} }, tile)] }] }]);
                return view(state, "r", "p", "t").label;
            }
            [labelled({ type: "scene", label: " My  mood " }), labelled({ type: "battery" }), notice("newer")].join(", ");
            """,
        )

        assertEquals("My mood, Battery, Reload the shell", seen)
    }

    @Test
    fun aTileWithNoSceneShowsItsPictureAndAwaitsOneNotDrawnYet() {
        val seen = shown(
            """
            function one(tile) {
                state = received([{ id: "r", people: [{ id: "p", tiles: [Object.assign({ id: "t", cols: 4, rows: 2 }, tile)] }] }]);
                return view(state, "r", "p", "t");
            }
            var picture = { path: "/run/a b#.png", width: 1, height: 1 };
            var drawn = one({ type: "weather", stale: true, picture: picture });
            var scened = one({ type: "scene", scene: {}, picture: picture }).kind;
            var waiting = one({ type: "weather" });
            var unknown = one({ type: "unknown" });
            one({ type: "weather", picture: picture });
            var closed = view(lost(state, "closed", 1000), "r", "p", "t");
            [
                drawn.kind, drawn.dimmed, drawn.cols + "x" + drawn.rows, urlOf(drawn.path), scened,
                waiting.kind, !!waiting.pending, !!unknown.pending, closed.kind, closed.dimmed
            ].join(" ");
            """,
        )

        assertEquals("picture false 4x2 file:///run/a%20b%23.png scene hidden true false picture true", seen)
    }

    @Test
    fun aTileWithNoPictureKeepsItsPlaceSizeWhileTheAppIsClosed() {
        val seen = shown(
            """
            state = received([{ id: "r", people: [{ id: "p", tiles: [{ id: "t", type: "weather", cols: 4, rows: 2 }] }] }]);
            var closed = view(lost(state, "closed", 1000), "r", "p", "t");
            [closed.cols + "x" + closed.rows, !!closed.pending].join(" ");
            """,
        )

        assertEquals("4x2 false", seen)
    }

    @Test
    fun aTileWithNoPictureSaysTheAppIsClosedNotThatItIsNotShown() {
        val seen = shown(
            """
            state = received([{ id: "r", people: [{ id: "p", tiles: [{ id: "t", type: "weather", cols: 4, rows: 2 }] }] }]);
            var closed = view(lost(state, "closed", 1000), "r", "p", "t");
            [notice(closed.kind), closed.dimmed, view(state, "r", "p", "gone").kind].join(", ");
            """,
        )

        assertEquals("Fresence is closed, true, hidden", seen)
    }

    @Test
    fun theReasonOfALostConnectionIsReadFromWhatFresenceSaid() {
        val reasons = shown(
            """
            [
                reasonOf(3, "fresence: the app is not running"),
                reasonOf(3, "fresence: the app closed the connection"),
                reasonOf(3, "fresence: the local API is off"),
                reasonOf(3, "fresence: the local API is off (turn it on in Settings > Advanced > Local API) or the app is waiting for the keyring"),
                reasonOf(1, "fresence: bad_request: unknown field"),
                reasonOf(-1, "")
            ].join(", ");
            """,
        )

        assertEquals("closed, closed, off, off, old, closed", reasons)
    }

    @Test
    fun samplesOfALostConnectionAreDimmedAndNameTheirFilesInFull() {
        val seen = shown(
            """
            var tiles = [{ id: "t", scene: {} }, { id: "p", playing: true, position_at: "x", items: [{ path: "a.svg" }] }];
            var file = { status: "closed", rooms: [{ id: "r", people: [{ id: "p", tiles: tiles }] }] };
            state = sampled(initial(), file, "/m/samples/closed.json", 0);
            [seen(), tiles[1].items[0].path, tiles[1].position_at].join(", ");
            """,
        )

        assertEquals("scene dimmed, /m/samples/a.svg, 1970-01-01T00:00:00.000Z", seen)
    }

    @Test
    fun aClosedSampleAfterARoomsSampleLeavesEveryTileADimmedScene() {
        val rooms = File("shell/samples/rooms.json").readText()
        val closed = File("shell/samples/closed.json").readText()

        val seen = shown(
            """
            function scenes(dimmed) {
                return catalog(state.rooms).filter(function (e) {
                    var at = view(state, e.room, e.person, e.tile);
                    return at.kind === "scene" && (at.dimmed || !dimmed);
                }).length;
            }
            state = switched(initial(), "", "/m/samples/rooms.json");
            state = sampled(state, $rooms, "/m/samples/rooms.json", 0);
            var loaded = scenes(false);
            state = switched(state, "/m/samples/rooms.json", "/m/samples/closed.json");
            state = sampled(state, $closed, "/m/samples/closed.json", 1000);
            [loaded > 0, scenes(true) === loaded].join(" ");
            """,
        )

        assertEquals("true true", seen)
    }

    @Test
    fun liveCardsDoNotFollowIntoAClosedSample() {
        val seen = shown(
            """
            state = switched(state, "", "/m/samples/closed.json");
            state = sampled(state, { status: "closed" }, "/m/samples/closed.json", 0);
            seen();
            """,
        )

        assertEquals("closed", seen)
    }

    private fun listed(steps: String): String = shown(
        """
        function room(people) { return [{ id: "r", people: people }]; }
        function who(id, tiles) { return { id: id, name: "Mara", tiles: tiles }; }
        function ids(rooms) { return catalog(rooms).map(function (e) { return e.id; }).join(" "); }
        $steps
        """.trimIndent(),
    )

    @Test
    fun aTileIsKnownByTheFirstIconItsSceneDrawsElseByWhatItShows() {
        val seen = listed(
            """
            var run = { nodes: [{ shape: {} }, { group: { children: [{ icon: { text: "directions_run" } }] } }, { icon: { text: "flag" } }] };
            var tiles = [
                { id: "a", type: "scene", scene: run },
                { id: "b", type: "battery", scene: { nodes: [{ shape: {} }] } },
                { id: "c", type: "weather" },
                { id: "d", type: "scene", scene: {} }
            ];
            catalog(room([who("p", tiles)])).map(function (e) { return e.icon; }).join(" ");
            """,
        )

        assertEquals("directions_run battery_full partly_cloudy_day widgets", seen)
    }

    @Test
    fun theFigureBehindTheIconOfATileStaysTheSame() {
        val seen = listed(
            """
            var ids = ["water", "habit", "coffee", "trip", "clock", ""];
            [ids.every(function (id) { return FIGURES.indexOf(figureOf(id)) >= 0 && figureOf(id) === figureOf(id); }), figureOf("water") !== figureOf("coffee")].join(" ");
            """,
        )

        assertEquals("true true", seen)
    }

    @Test
    fun aNewTileJoinsTheCatalogAndTheOthersKeepTheirIds() {
        val seen = listed(
            """
            var before = ids(room([who("p", [{ id: "a" }])]));
            var after = ids(room([who("p", [{ id: "b" }, { id: "a" }])]));
            [before, after].join(", ");
            """,
        )

        assertEquals("r/p/a, r/p/b r/p/a", seen)
    }

    @Test
    fun aRemovedTileLeavesTheCatalog() {
        val seen = listed(
            """
            var before = ids(room([who("p", [{ id: "a" }, { id: "b" }])]));
            var after = ids(room([who("p", [{ id: "b" }])]));
            [before, after, catalog(null).length].join(", ");
            """,
        )

        assertEquals("r/p/a r/p/b, r/p/b, 0", seen)
    }

    @Test
    fun aTileWithNoIdCannotBeAdded() {
        assertEquals(
            "r/p/a",
            listed("""ids(room([who("p", [{ type: "clock" }, { id: "a" }]), { id: "sealed", tiles: [] }]));"""),
        )
    }

    @Test
    fun twoPeopleWithTheSameTileAreTwoEntries() {
        assertEquals("r/p/t r/q/t", listed("""ids(room([who("p", [{ id: "t" }]), who("q", [{ id: "t" }])]));"""))
    }

    @Test
    fun aNameWithMarkupAndSlashesIsKeptAsTextAndStaysOutOfTheId() {
        val seen = listed(
            """
            var tile = { id: "a/b c", type: "value", label: "<img src=x>/../", cols: 2, rows: 1 };
            var entry = catalog(room([{ id: "p", name: "<b>/x</b>", tiles: [tile] }]))[0];
            var back = entry.id.split("/").map(decodeURIComponent).join("|");
            [entry.id, back, entry.name, entry.personName, entry.type, entry.cols + "x" + entry.rows].join(", ");
            """,
        )

        assertEquals("r/p/a%2Fb%20c, r|p|a/b c, <img src=x>/../, <b>/x</b>, value, 2x1", seen)
    }

    @Test
    fun theSamplesListEveryTileOfACardUnderItsOwnId() {
        val samples = File("shell/samples/rooms.json").readText()

        val seen = listed(
            """
            var rooms = sampled(initial(), $samples, "/m/samples/rooms.json", 0).rooms;
            var entries = catalog(rooms);
            var tiles = 0;
            rooms.forEach(function (r) { r.people.forEach(function (p) { tiles += (p.tiles || []).length; }); });
            var unique = new Set(entries.map(function (e) { return e.id; })).size;
            var named = entries.every(function (e) { return e.name && e.personName && e.cols > 0 && e.rows > 0; });
            [entries.length > 0, tiles - entries.length, unique === entries.length, named].join(" ");
            """,
        )

        assertEquals("true 1 true true", seen)
    }

    @Test
    fun thePickerListsPeopleWithATileToAddAndTheUserLastInTheRoom() {
        val seen = listed(
            """
            var me = { id: "me", name: "You", me: true, tiles: [{ id: "t" }] };
            var rooms = room([me, who("p", [{ id: "t" }]), who("bare", [{ type: "clock" }])]);
            gallery(rooms).map(function (one) { return one.person + ":" + one.tiles[0].id; }).join(" ");
            """,
        )

        assertEquals("p:r/p/t me:r/me/t", seen)
    }

    @Test
    fun aTileWithNoLabelIsCalledByWhatItShows() {
        val seen = listed(
            """
            var tiles = [
                { id: "1", type: "media", kind: "video" },
                { id: "2", type: "value", count: 10, goal: 20 },
                { id: "3", type: "from_a_newer_app" },
                { id: "4", type: "weather", label: "Home\ntown" }
            ];
            gallery(room([who("p", tiles)]))[0].tiles.map(function (t) { return t.name; }).join(", ");
            """,
        )

        assertEquals("Video, Steps, Tile, Home town", seen)
    }

    @Test
    fun aChosenTileIsKeptOnceWithItsPlaceThroughTheFile() {
        val seen = shown(
            """
            var entry = { room: "r", person: "p", tile: "t", cols: 2, rows: 1 };
            var chosen = choose(choose([], entry), entry);
            chosen = keep(chosen, "r/p/t", { x: 40, tile: "other" });
            var back = chosenFrom(JSON.stringify({ tiles: chosen }));
            [back.length, back[0].id, back[0].tile, back[0].x, unchoose(back, "r/p/t").length].join(" ");
            """,
        )

        assertEquals("1 r/p/t t 40 0", seen)
    }

    @Test
    fun aFileOfChosenTilesThatCannotBeReadChoosesNothing() {
        val seen = shown(
            """
            ["", "not json", "{}", '{"tiles":5}', '{"tiles":[null,{"room":"r"}]}']
                .map(function (text) { return chosenFrom(text).length; }).join("");
            """,
        )

        assertEquals("00000", seen)
    }

    @Test
    fun aTextValueOfATapStaysAText() {
        val arguments = shown(
            """
            actArguments("r", "t", { act: "set", text: "5" }).concat(actArguments("r", "t", { act: "add", number: 5 })).join(" ");
            """,
        )

        assertEquals("""act r t set "5" act r t add 5""", arguments)
    }
}
