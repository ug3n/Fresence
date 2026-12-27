# Quickshell

Read [guide.md](guide.md) first. `<module>` is its directory.

## Import

```qml
import "file:///<module>"
```

`Fresence`, `FresenceTile` and `FresenceScene` are then in scope. Quickshell warns `Ignoring unresolvable import`
for this line; the import works.

A shell with a `Color` singleton of its own loses it to QtQuick's `Color` (Qt 6.12): import the shell's module under
a name, `import qs.Commons as Commons`.

Set the singleton from one place of the shell:

```qml
Component.onCompleted: {
    Fresence.motion = "calm"; // the setting of the shell
    Fresence.pictures = true; // the look like Fresence only
    Fresence.samples = "<module>/samples/rooms.json"; // remove after the checks
}
```

## The list of widgets

Look for it before writing a holder:

```sh
rg -il 'registry|widgetlist|availablewidgets|WlrLayer\.(Bottom|Background)' <shell dir>
```

A registry object, a model of `{ id, name, component }` or a folder scanned for widgets is way 1. A `switch` or a
fixed set of `Loader`s with a settings page is way 2. Read one existing widget from its entry to its window: the
base component tells you what a widget gets (size, scale, pause, lock screen, settings). Where the shell takes
plugins, make one and leave the shell's files alone.

## A widget

What a widget of one tile needs, inside whatever the shell's widgets are built on:

```qml
Item {
    id: widget

    property string room
    property string person
    property string tile
    property string icon // of the catalogue entry, kept with the size
    property int cols: 2
    property int rows: 2
    property real zoom: 1
    property var palette: null // from the shell's theme, the roles "Look" in guide.md asks for
    property var style: null // "the style of the shell" only: card, font and accents, see guide.md
    property bool dark: true
    property bool live: true // bind to the shell's pause and lock screen

    implicitWidth: (cols * 80 - 8) * zoom
    implicitHeight: (rows * 80 - 8) * zoom

    readonly property var entry: (Fresence.rooms ?? []).find(r => r.id === room)
        ?.people.find(p => p.id === person)
        ?.tiles.find(t => t.id === tile) ?? null
    // In the style of the shell only custom tiles are the module's.
    readonly property bool yours: style !== null && entry !== null && entry.type !== "scene"

    FresenceTile {
        anchors.fill: parent
        visible: !widget.yours
        radius: 16
        room: widget.room
        person: widget.person
        tile: widget.tile
        icon: widget.icon
        palette: widget.palette
        style: widget.style
        dark: widget.dark
        live: widget.live && visible
        zoom: widget.zoom
    }

    // Your built-in tile of the style of the shell, drawn from `entry`.
    Loader {
        anchors.fill: parent
        active: widget.yours
        opacity: Fresence.status === "closed" || widget.entry?.stale ? 0.45 : 1
        sourceComponent: Rectangle {
            radius: 16 * widget.zoom
            Text {
                anchors.fill: parent
                anchors.margins: 12 * widget.zoom
                textFormat: Text.PlainText
                elide: Text.ElideRight
                text: widget.entry?.label ?? widget.entry?.type ?? ""
            }
        }
    }
}
```

`live` is the first thing to wire: only the shell knows that windows cover the desktop. Use its own flag. Without
one, ask the compositor whether the monitor's workspace is empty, and set `false` on the lock screen. Where a plugin
cannot see the lock or the compositor gives no window state, say so in your plan.

Where the shell replaces the object that names a tile (a widget instance, a model row), copy the three ids in its
change handler: a binding to it can loop while the shell applies a size.

## No list: the holder

Save the widget above as `FresenceWidget.qml` and this beside it as `FresenceTiles.qml`, then put
`FresenceTiles {}` in the shell's root. It shows the chosen tiles under windows and keeps them across restarts.

```qml
pragma ComponentBehavior: Bound

import QtQuick
import Quickshell
import Quickshell.Io
import Quickshell.Wayland
import "file:///<module>"

Scope {
    FresencePicker {
        id: picker
        // palette, style and dark: as the widgets get them
    }

    // `qs ipc call fresence pick` opens the picker, for a key; `move` is what your drag does.
    IpcHandler {
        target: "fresence"

        function pick(): void {
            picker.toggle();
        }

        function move(id: string, x: int, y: int): void {
            Fresence.keep(id, { x: x, y: y });
        }
    }

    // The ids, not the entries: a window stays while its place changes.
    Variants {
        model: Fresence.chosen.map(one => one.id)

        PanelWindow {
            id: window
            required property string modelData
            readonly property int at: Fresence.chosen.findIndex(one => one.id === window.modelData)
            readonly property var kept: Fresence.chosen[window.at]
            readonly property var ids: window.modelData.split("/").map(decodeURIComponent)

            WlrLayershell.layer: WlrLayer.Bottom
            WlrLayershell.namespace: "fresence"
            exclusionMode: ExclusionMode.Ignore
            color: "transparent"
            anchors {
                top: true
                left: true
            }
            margins {
                left: window.kept?.x ?? 40 + window.at * 176
                top: window.kept?.y ?? 40
            }
            implicitWidth: shown.implicitWidth
            implicitHeight: shown.implicitHeight

            FresenceWidget {
                id: shown
                anchors.fill: parent
                room: window.ids[0]
                person: window.ids[1]
                tile: window.ids[2]
                cols: window.kept?.cols ?? 2
                rows: window.kept?.rows ?? 2
            }

            // The tile takes the left button.
            MouseArea {
                anchors.fill: parent
                acceptedButtons: Qt.RightButton
                onClicked: Fresence.unchoose(window.modelData)
            }
        }
    }
}
```

`FresenceWidget.qml` starts with `import QtQuick` and `import "file:///<module>"`. Add to the holder what the
user picked, each opening `FresencePicker`: a key, a menu entry, or the "+" of an edit mode with dragging that
writes `x` and `y` with `Fresence.keep`. The left button on a tile is the tile's, so drag with another button or in
an edit mode. With several monitors keep the name of the screen (`screen.name`) beside `x` and `y` and set the
window's `screen`. The removal by right click is a stand-in: use the gesture or menu of the shell.

## Trying it

`qs -p <your shell>` with `samples` set, then `qs ipc -p <your shell> call fresence pick` and add a tile. With the
file from the checks its id is its three ids joined: `qs ipc -p <your shell> call fresence move 5a01/a001/water 400 200`.
