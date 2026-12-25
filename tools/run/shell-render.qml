pragma ComponentBehavior: Bound

import QtQuick
import Quickshell
import Quickshell.Io
import "module"

ShellRoot {
    id: shell

    readonly property string out: Quickshell.env("SHELL_RENDER_OUT")
    readonly property bool dark: Quickshell.env("SHELL_RENDER_DARK") === "1"
    readonly property bool counting: Quickshell.env("SHELL_RENDER_FRAMES") === "1"
    readonly property bool square: Quickshell.env("SHELL_RENDER_SQUARE") === "1"
    readonly property var scenes: JSON.parse(source.text())
    readonly property var names: Object.keys(scenes)
    property int saved: 0
    property string motion: "calm"
    property bool covered: false
    property int swapped: 0
    property var before: null
    property int halves: 0

    FileView {
        id: source
        path: Quickshell.env("SHELL_RENDER_SCENES")
        blockLoading: true
    }

    function counts() {
        return {
            window: swapped,
            tiles: names.map((name, i) => tiles.itemAt(i).scene.frames)
        };
    }

    function report(phase, seconds) {
        const now = counts();
        const asked = names.map((name, i) => [name, now.tiles[i] - before.tiles[i]]).filter(tile => tile[1] > 0);
        console.log("frames " + phase + ": window " + ((now.window - before.window) / seconds).toFixed(1) + "/s, " + asked.length + " of " + names.length + " tiles ask" + asked.map(tile => ", " + tile[0] + " " + (tile[1] / seconds).toFixed(1) + "/s").join(""));
    }

    function count() {
        switch (++halves) {
        case 2:
        case 38:
        case 46:
        case 54:
            before = counts();
            break;
        case 8:
            report("calm, living", 3);
            break;
        case 44:
            report("calm, after 15 s", 3);
            motion = "always";
            break;
        case 52:
            report("always", 3);
            covered = true;
            break;
        case 60:
            report("always, not live", 3);
            Qt.quit();
        }
    }

    FloatingWindow {
        color: shell.dark ? "#000000" : "#ffffff"

        Item {
            id: probe
        }

        Connections {
            target: probe.Window.window

            function onFrameSwapped() {
                shell.swapped++;
            }
        }

        Repeater {
            id: tiles
            model: shell.names.length

            Rectangle {
                id: frame
                required property int index
                readonly property alias scene: player
                width: player.width + 16
                height: player.height + 16
                color: "#ff00ff"

                FresenceScene {
                    id: player
                    x: 8
                    y: 8
                    zoom: 3
                    radius: shell.square ? 0 : 22
                    dark: shell.dark
                    live: shell.counting && !shell.covered
                    motion: shell.motion
                    scene: shell.scenes[shell.names[frame.index]]
                }
            }
        }

        Timer {
            interval: 500
            repeat: true
            running: shell.counting
            onTriggered: shell.count()
        }

        Timer {
            interval: 1500
            running: !shell.counting
            onTriggered: shell.names.forEach((name, i) => tiles.itemAt(i).grabToImage(result => {
                        result.saveToFile(shell.out + "/" + name + (shell.dark ? "-dark" : "-light") + ".png");
                        if (++shell.saved === shell.names.length)
                            Qt.quit();
                    }))
        }
    }
}
