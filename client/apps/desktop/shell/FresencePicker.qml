pragma ComponentBehavior: Bound

import QtQuick
import Quickshell
import Quickshell.Wayland
import "link.mjs" as Link
import "scene.mjs" as Scene

/**
 * The list of tiles for a shell with no list of its own: people on the left, the tiles of one of them on the right.
 * What is added there is in `Fresence.chosen`.
 */
PanelWindow {
    id: root

    /** The inputs of FresenceTile, for the list and the tiles in it. */
    property var palette: null
    property bool dark: true
    property var style: null

    readonly property var colours: Scene.paletteOf(palette, dark).roles
    readonly property string family: style?.font || flex.name

    readonly property string listed: JSON.stringify(Link.gallery(Fresence.rooms))
    readonly property var people: JSON.parse(listed)
    property string selected: ""
    /** Where the selected person was, to take a neighbour when they leave. */
    property int place: 0
    readonly property string shown: JSON.stringify(people.find(one => one.key === selected)?.tiles ?? [])
    readonly property var tiles: JSON.parse(shown)
    readonly property var added: Fresence.chosen.map(one => one.id)

    /** The keyboard: which of "people", "tiles" and "done" has it, and its tile. Seen after a key alone. */
    property string zone: "people"
    property int cursor: 0
    property bool keyed: false

    function open() {
        keyed = false;
        zone = "people";
        cursor = 0;
        visible = true;
    }

    function close() {
        visible = false;
    }

    function toggle() {
        if (visible)
            close();
        else
            open();
    }

    function colour(role) {
        return Scene.hexOf(colours[role]);
    }

    function settle() {
        let at = people.findIndex(one => one.key === selected);
        if (at < 0) {
            at = Math.max(0, Math.min(place, people.length - 1));
            selected = people[at]?.key ?? "";
            cursor = 0;
        }
        place = at;
    }

    function select(at) {
        if (at < 0 || at >= people.length || people[at].key === selected)
            return;
        selected = people[at].key;
        place = at;
        cursor = 0;
    }

    function flip(entry) {
        if (added.includes(entry.id))
            Fresence.unchoose(entry.id);
        else
            Fresence.choose(entry);
    }

    onPeopleChanged: settle()
    onTilesChanged: cursor = Math.max(0, Math.min(cursor, tiles.length - 1))
    Component.onCompleted: settle()

    visible: false
    color: "transparent"
    exclusionMode: ExclusionMode.Ignore
    WlrLayershell.layer: WlrLayer.Overlay
    WlrLayershell.keyboardFocus: WlrKeyboardFocus.Exclusive
    WlrLayershell.namespace: "fresence-picker"
    anchors {
        top: true
        bottom: true
        left: true
        right: true
    }

    FontLoader {
        id: flex
        source: Qt.resolvedUrl("fonts/google_sans_flex.ttf")
    }
    FontLoader {
        id: symbols
        source: Qt.resolvedUrl("fonts/material_symbols_rounded.ttf")
    }

    component Words: Text {
        textFormat: Text.PlainText
        elide: Text.ElideRight
        maximumLineCount: 1
        verticalAlignment: Text.AlignVCenter
        color: root.colour("onSurface")
        font.family: root.family
        font.pixelSize: 14
    }

    component Icon: Text {
        textFormat: Text.PlainText
        color: root.colour("onSurfaceVariant")
        font.family: symbols.name
    }

    // Around the item that the keys act on.
    component Cursor: Rectangle {
        anchors.fill: parent
        anchors.margins: -5
        color: "transparent"
        border.width: 2
        border.color: root.colour("outline")
    }

    Loader {
        anchors.fill: parent
        active: root.visible
        focus: true

        sourceComponent: FocusScope {
            id: stage
            focus: true

            function order() {
                return root.people.length === 0 ? ["done"] : ["done", "people", "tiles"];
            }

            function tab(step) {
                const zones = order();
                const at = Math.max(0, zones.indexOf(root.zone));
                root.zone = zones[(at + step + zones.length) % zones.length];
            }

            // The tile in the nearest row above or below, closest across.
            function beside(step) {
                const from = grid.itemAt(root.cursor);
                let best = -1;
                let bestRow = 0;
                let bestAcross = 0;
                for (let i = 0; from && i < grid.count; i++) {
                    const item = grid.itemAt(i);
                    const row = (item.y - from.y) * step;
                    const across = Math.abs(item.x + item.width / 2 - from.x - from.width / 2);
                    if (row <= 0 || best >= 0 && (row > bestRow || row === bestRow && across >= bestAcross))
                        continue;
                    best = i;
                    bestRow = row;
                    bestAcross = across;
                }
                return best;
            }

            function pressed(key) {
                const go = key === Qt.Key_Return || key === Qt.Key_Enter || key === Qt.Key_Space;
                if (key === Qt.Key_Escape) {
                    root.close();
                } else if (key === Qt.Key_Tab) {
                    tab(1);
                } else if (key === Qt.Key_Backtab) {
                    tab(-1);
                } else if (root.zone === "done") {
                    if (go)
                        root.close();
                    else if (key === Qt.Key_Down || key === Qt.Key_Left)
                        root.zone = order()[order().length - 1];
                    else
                        return false;
                } else if (root.zone === "people") {
                    if (key === Qt.Key_Up)
                        root.select(root.place - 1);
                    else if (key === Qt.Key_Down)
                        root.select(root.place + 1);
                    else if ((go || key === Qt.Key_Right) && root.tiles.length > 0)
                        root.zone = "tiles";
                    else
                        return false;
                } else {
                    const from = grid.itemAt(root.cursor);
                    if (go && from) {
                        root.flip(root.tiles[root.cursor]);
                    } else if (key === Qt.Key_Right) {
                        root.cursor = Math.min(root.cursor + 1, grid.count - 1);
                    } else if (key === Qt.Key_Left) {
                        if (from && grid.itemAt(root.cursor - 1)?.y === from.y)
                            root.cursor--;
                        else
                            root.zone = "people";
                    } else if (key === Qt.Key_Down) {
                        const below = beside(1);
                        if (below >= 0)
                            root.cursor = below;
                    } else if (key === Qt.Key_Up) {
                        const above = beside(-1);
                        if (above >= 0)
                            root.cursor = above;
                        else
                            root.zone = "done";
                    } else {
                        return false;
                    }
                }
                return true;
            }

            Keys.onPressed: event => {
                if (!stage.pressed(event.key))
                    return;
                event.accepted = true;
                root.keyed = true;
            }
            Component.onCompleted: forceActiveFocus()

            Rectangle {
                anchors.fill: parent
                color: "#80000000"

                MouseArea {
                    anchors.fill: parent
                    onClicked: root.close()
                }
            }

            Rectangle {
                id: sheet
                anchors.centerIn: parent
                width: Math.min(852, parent.width - 32)
                height: Math.min(620, parent.height - 32)
                radius: 24
                color: root.colour("surface")

                MouseArea {
                    anchors.fill: parent
                }

                Words {
                    x: 21
                    y: 15
                    height: 36
                    text: "Add tiles"
                    font.pixelSize: 20
                    font.weight: 700
                }

                Rectangle {
                    id: done
                    anchors.right: parent.right
                    anchors.rightMargin: 17
                    y: 15
                    width: 75
                    height: 36
                    radius: 18
                    color: root.colour("primary")

                    Words {
                        anchors.centerIn: parent
                        text: "Done"
                        color: root.colour("onPrimary")
                        font.weight: 600
                    }

                    Cursor {
                        visible: root.keyed && root.zone === "done"
                        radius: 23
                    }

                    MouseArea {
                        anchors.fill: parent
                        cursorShape: Qt.PointingHandCursor
                        onClicked: root.close()
                    }
                }

                Flickable {
                    id: side
                    x: 4
                    y: 67
                    width: 246
                    height: parent.height - y - 13
                    contentWidth: width
                    contentHeight: names.height + 6
                    boundsBehavior: Flickable.StopAtBounds
                    clip: true
                    onContentHeightChanged: returnToBounds()

                    function reveal(top, bottom) {
                        if (top < contentY)
                            contentY = Math.max(0, top);
                        else if (bottom > contentY + height)
                            contentY = bottom - height;
                    }

                    Column {
                        id: names
                        x: 6
                        width: 234

                        Repeater {
                            model: root.people

                            Column {
                                id: entry
                                required property var modelData
                                required property int index
                                readonly property bool first: index === 0 || root.people[index - 1].room !== modelData.room
                                readonly property bool current: modelData.key === root.selected
                                readonly property int count: modelData.tiles.filter(one => root.added.includes(one.id)).length

                                readonly property real viewport: side.height

                                // The list has a negative height until the window has its size.
                                function reveal() {
                                    if (current && viewport > 0)
                                        side.reveal(y, y + height);
                                }

                                width: names.width
                                onCurrentChanged: reveal()
                                onYChanged: reveal()
                                onViewportChanged: reveal()

                                Words {
                                    visible: entry.first
                                    x: 11
                                    width: parent.width - 22
                                    height: 32
                                    topPadding: 6
                                    text: entry.modelData.roomName
                                    color: root.colour("onSurfaceVariant")
                                    font.pixelSize: 11
                                    font.weight: 700
                                }

                                Rectangle {
                                    width: parent.width
                                    height: 46
                                    radius: 23
                                    color: entry.current ? root.colour("secondaryContainer") : "transparent"

                                    Rectangle {
                                        x: 9
                                        anchors.verticalCenter: parent.verticalCenter
                                        width: 28
                                        height: 28
                                        radius: 14
                                        color: root.colour("surfaceContainerHighest")

                                        Words {
                                            anchors.centerIn: parent
                                            text: (Array.from(entry.modelData.name)[0] ?? "?").toUpperCase()
                                            font.pixelSize: 12
                                            font.weight: 700
                                        }
                                    }

                                    Words {
                                        x: 48
                                        width: parent.width - x - (entry.count > 0 ? 40 : 14)
                                        height: parent.height
                                        text: entry.modelData.name
                                    }

                                    Rectangle {
                                        visible: entry.count > 0
                                        x: parent.width - 33
                                        anchors.verticalCenter: parent.verticalCenter
                                        width: 21
                                        height: 21
                                        radius: 10.5
                                        color: root.colour("primary")

                                        Words {
                                            anchors.centerIn: parent
                                            text: entry.count
                                            color: root.colour("onPrimary")
                                            font.pixelSize: 11
                                            font.weight: 700
                                        }
                                    }

                                    Cursor {
                                        anchors.margins: 0
                                        visible: root.keyed && root.zone === "people" && entry.current
                                        radius: 23
                                    }

                                    MouseArea {
                                        anchors.fill: parent
                                        cursorShape: Qt.PointingHandCursor
                                        onClicked: {
                                            root.keyed = false;
                                            root.zone = "people";
                                            root.select(entry.index);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Rectangle {
                    id: panel
                    x: 256
                    y: 67
                    width: parent.width - x - 14
                    height: parent.height - y - 13
                    radius: 18
                    color: root.colour("surfaceContainer")

                    Words {
                        anchors.fill: parent
                        anchors.margins: 17
                        visible: root.people.length === 0
                        horizontalAlignment: Text.AlignHCenter
                        wrapMode: Text.Wrap
                        maximumLineCount: 3
                        color: root.colour("onSurfaceVariant")
                        text: Link.notice(Fresence.status) || (Fresence.status === "on" ? "No tiles to add yet" : "Connecting to Fresence")
                    }

                    Flickable {
                        id: view
                        anchors.fill: parent
                        contentWidth: width
                        contentHeight: flow.height + 34
                        boundsBehavior: Flickable.StopAtBounds
                        clip: true
                        onContentHeightChanged: returnToBounds()

                        readonly property string person: root.selected
                        onPersonChanged: contentY = 0

                        function reveal(top, bottom) {
                            if (top < contentY)
                                contentY = Math.max(0, top);
                            else if (bottom > contentY + height)
                                contentY = bottom - height;
                        }

                        Flow {
                            id: flow
                            x: 17
                            y: 17
                            width: view.width - 34
                            spacing: 14

                            Repeater {
                                id: grid
                                model: root.tiles

                                Item {
                                    id: cell
                                    required property var modelData
                                    required property int index
                                    readonly property real zoom: Math.min(135 / 152, flow.width / (modelData.cols * 80 - 8))
                                    readonly property bool chosen: root.added.includes(modelData.id)
                                    readonly property var card: Link.tileOf(Fresence.rooms, modelData.room, modelData.person, modelData.tile)
                                    readonly property bool drawn: !!(card?.scene || card?.picture)
                                    readonly property real corner: (root.style?.card?.radius ?? 22) * zoom
                                    readonly property bool current: root.keyed && root.zone === "tiles" && root.cursor === index

                                    width: (modelData.cols * 80 - 8) * zoom
                                    height: body.height + 23
                                    onCurrentChanged: {
                                        if (current)
                                            view.reveal(y, y + height + 34);
                                    }

                                    Item {
                                        id: body
                                        width: cell.width
                                        height: (cell.modelData.rows * 80 - 8) * cell.zoom

                                        Loader {
                                            anchors.fill: parent
                                            active: cell.drawn

                                            sourceComponent: FresenceTile {
                                                room: cell.modelData.room
                                                person: cell.modelData.person
                                                tile: cell.modelData.tile
                                                palette: root.palette
                                                dark: root.dark
                                                style: root.style
                                                zoom: cell.zoom
                                                preview: true
                                            }
                                        }

                                        Rectangle {
                                            anchors.fill: parent
                                            visible: !cell.drawn
                                            opacity: Fresence.status === "closed" || cell.card?.stale ? 0.45 : 1
                                            radius: cell.corner
                                            color: root.style?.card?.plate ?? root.colour("surfaceContainerHighest")

                                            Column {
                                                anchors.centerIn: parent
                                                width: parent.width - 14
                                                spacing: cell.modelData.rows > 1 ? 5 : 0

                                                Icon {
                                                    anchors.horizontalCenter: parent.horizontalCenter
                                                    text: cell.modelData.icon
                                                    font.pixelSize: cell.modelData.rows > 1 ? 32 : 26
                                                }

                                                Words {
                                                    width: parent.width
                                                    horizontalAlignment: Text.AlignHCenter
                                                    text: cell.modelData.name
                                                    color: root.colour("onSurfaceVariant")
                                                    font.pixelSize: 12
                                                }
                                            }
                                        }

                                        Rectangle {
                                            anchors.fill: parent
                                            anchors.margins: -2
                                            radius: cell.corner + 2
                                            color: "transparent"
                                            border.width: 3
                                            border.color: root.colour("primary")
                                            opacity: cell.chosen ? 1 : 0

                                            Behavior on opacity {
                                                NumberAnimation {
                                                    duration: 120
                                                }
                                            }
                                        }

                                        Cursor {
                                            anchors.margins: -6
                                            visible: cell.current
                                            radius: cell.corner + 6
                                        }

                                        Rectangle {
                                            x: parent.width - width + 5
                                            y: -5
                                            width: 24
                                            height: 24
                                            radius: 12
                                            color: root.colour(cell.chosen ? "primary" : "surface")
                                            border.width: cell.chosen ? 0 : 1
                                            border.color: root.colour("outline")

                                            Behavior on color {
                                                ColorAnimation {
                                                    duration: 120
                                                }
                                            }

                                            Icon {
                                                anchors.centerIn: parent
                                                text: cell.chosen ? "check" : "add"
                                                color: root.colour(cell.chosen ? "onPrimary" : "onSurface")
                                                font.pixelSize: 17
                                                font.variableAxes: ({
                                                        wght: 600
                                                    })
                                            }
                                        }
                                    }

                                    Words {
                                        anchors.top: body.bottom
                                        anchors.topMargin: 6
                                        width: parent.width
                                        height: 17
                                        horizontalAlignment: Text.AlignHCenter
                                        text: cell.modelData.name
                                        color: root.colour("onSurfaceVariant")
                                        font.pixelSize: 12
                                    }

                                    // Over the tile, so a tap chooses it and does not act on it.
                                    MouseArea {
                                        anchors.fill: parent
                                        anchors.margins: -5
                                        cursorShape: Qt.PointingHandCursor
                                        onClicked: {
                                            root.keyed = false;
                                            root.zone = "tiles";
                                            root.cursor = cell.index;
                                            root.flip(cell.modelData);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
