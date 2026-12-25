pragma Singleton
pragma ComponentBehavior: Bound

import QtQuick
import Quickshell
import Quickshell.Io
import "link.mjs" as Link

Singleton {
    id: root

    /** "calm" or "always", one value for all tiles. */
    property string motion: "calm"
    /** A JSON file of invented cards, shown instead of the live ones: see samples/. */
    property string samples: ""
    /** True to ask the app for a picture of every tile: FresenceTile draws one for a tile with no scene. */
    property bool pictures: false
    property string command: Link.pathOf(Qt.resolvedUrl("../fresence"))

    property var state: Link.initial()
    readonly property var rooms: state.rooms
    readonly property string status: state.status
    // A string signals only when it differs, so the list stays the same object while the cards only change values.
    readonly property string listed: JSON.stringify(Link.catalog(state.rooms))
    /** The tiles that can be added: `{id, room, person, tile, name, personName, type, cols, rows}`. */
    readonly property var catalog: JSON.parse(listed)

    /**
     * The tiles chosen for a shell with no list of its own, in the order chosen, kept across restarts:
     * `{id, room, person, tile, cols, rows}` and what `keep` added.
     */
    readonly property var chosen: held
    property var held: []

    /** The tile that plays its loops in calm motion. */
    property string living: ""

    signal acted(string key, bool done, bool drawnElsewhere)

    property var queue: []
    property string complaint: ""
    property int code: 0
    property int failures: 0

    // Compiled now, so an update under a running shell cannot mix two versions of the module.
    readonly property var parts: [Qt.createComponent("FresenceScene.qml"), Qt.createComponent("FresenceTile.qml"),
        Qt.createComponent("FresencePicker.qml")]

    function choose(entry) {
        hold(Link.choose(held, entry));
    }

    function unchoose(id) {
        hold(Link.unchoose(held, id));
    }

    /** Keeps what the shell knows of a chosen tile, its place or size, beside it. */
    function keep(id, values) {
        hold(Link.keep(held, id, values));
    }

    function hold(chosen) {
        held = chosen;
        file.setText(JSON.stringify({
            tiles: chosen
        }));
    }

    function wake(key) {
        living = key;
        calm.restart();
    }

    function act(key, room, tile, tap) {
        if (samples !== "") {
            acted(key, status === "on", false);
            return;
        }
        if (status !== "on") {
            acted(key, false, false);
            return;
        }
        queue.push({
            key: key,
            arguments: Link.actArguments(room, tile, tap)
        });
        send();
    }

    // One process at a time: the app keeps the order of a connection, not of several.
    function send() {
        if (acting.running || queue.length === 0)
            return;
        acting.code = -1;
        acting.command = [command].concat(queue[0].arguments);
        acting.running = true;
    }

    function sent() {
        const first = queue.shift();
        if (first)
            acted(first.key, acting.code === 0, acting.code === 0 && said.text.trim() !== "");
        // Without the app the waiting taps must not run later, on a card the user no longer sees.
        if (acting.code !== 0 && acting.code !== 1)
            drop();
        send();
    }

    function drop() {
        const waiting = queue.splice(acting.running ? 1 : 0);
        waiting.forEach(one => acted(one.key, false, false));
    }

    function watch() {
        if (samples !== "" || watching.running)
            return;
        restarting = false;
        complaint = "";
        code = -1;
        watching.running = true;
    }

    function read(line) {
        let reply;
        try {
            reply = JSON.parse(line);
        } catch (e) {
            return;
        }
        failures = 0;
        state = Link.received(reply.rooms ?? []);
    }

    function ended() {
        if (samples !== "" || watching.running)
            return;
        // Ended to ask for something else: the connection is not lost and the cards stay.
        if (restarting) {
            watch();
            return;
        }
        state = Link.lost(state, Link.reasonOf(code, complaint), Date.now());
        if (status !== "on")
            drop();
        failures++;
        again.interval = Math.min(500 * Math.pow(2, failures), 5000);
        again.restart();
    }

    property bool restarting: false
    onPicturesChanged: {
        if (!watching.running)
            return;
        restarting = true;
        watching.running = false;
    }

    property string shownSamples: ""

    onSamplesChanged: {
        state = Link.switched(state, shownSamples, samples);
        shownSamples = samples;
        again.stop();
        failures = 0;
        if (samples !== "") {
            watching.running = false;
            drop();
        } else {
            Qt.callLater(root.watch);
        }
    }
    Component.onCompleted: {
        held = Link.chosenFrom(file.text());
        Qt.callLater(root.watch);
    }

    FileView {
        id: file
        path: (Quickshell.env("XDG_STATE_HOME") || Quickshell.env("HOME") + "/.local/state") + "/fresence/tiles.json"
        blockLoading: true
        printErrors: false
    }

    Process {
        id: watching
        command: [root.command, "watch", "--json", "--scenes"].concat(root.pictures ? ["--pictures"] : [])
        stdout: SplitParser {
            onRead: line => {
                if (root.samples === "")
                    root.read(line);
            }
        }
        stderr: SplitParser {
            onRead: line => root.complaint += line + "\n"
        }
        onExited: exit => root.code = exit
        // A command that cannot start never exits.
        onRunningChanged: {
            if (!running)
                Qt.callLater(root.ended);
        }
    }

    Process {
        id: acting
        property int code: -1
        stdout: StdioCollector {
            id: said
        }
        onExited: exit => acting.code = exit
        onRunningChanged: {
            if (!running)
                Qt.callLater(root.sent);
        }
    }

    FileView {
        path: root.samples
        watchChanges: true
        onFileChanged: reload()
        onLoaded: {
            try {
                root.state = Link.sampled(root.state, JSON.parse(text()), Link.pathOf(root.samples), Date.now());
            } catch (e) {
                console.warn("fresence: the samples are not JSON:", e);
                root.state = Link.received([]);
            }
        }
        onLoadFailed: {
            if (root.samples !== "")
                root.state = Link.received([]);
        }
    }

    Timer {
        id: again
        onTriggered: root.watch()
    }

    Timer {
        id: calm
        interval: 15000
        onTriggered: root.living = ""
    }
}
