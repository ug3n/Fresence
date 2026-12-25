pragma ComponentBehavior: Bound

import QtQuick
import "link.mjs" as Link
import "scene.mjs" as Scene

Item {
    id: root

    /** The pin: ids of the room, the person and the tile, as `fresence get --json` gives them. */
    property string room: ""
    property string person: ""
    property string tile: ""

    property var palette: null
    property bool dark: false
    /** False while the shell pauses its widgets: under windows, on the lock screen. */
    property bool live: true
    /** A tile in a list to choose from: in calm motion it stays still and leaves the living tile alone. */
    property bool preview: false
    property real radius: 22
    property real zoom: 1
    /** The style of the shell, see FresenceScene. */
    property var style: null

    readonly property string key: JSON.stringify([room, person, tile])
    readonly property var view: Link.view(Fresence.state, room, person, tile)
    readonly property bool newer: view.kind === "scene" && !Scene.readable(view.scene)
    readonly property var colours: Scene.paletteOf(palette, dark, style).roles
    property size kept: Qt.size(160, 160)

    implicitWidth: kept.width * zoom
    implicitHeight: kept.height * zoom

    // A scene says its size itself; a tile without one has that of its place on the card.
    onViewChanged: {
        if (view.cols > 0 && view.rows > 0)
            kept = Qt.size(view.cols * 80 - 8, view.rows * 80 - 8);
    }

    function claim() {
        const scene = player.item;
        if (!preview && scene && scene.shown && scene.loops && !view.closed)
            Fresence.wake(key);
    }

    // The empty place takes the roles the shell names, though a scene needs them all.
    function colour(role) {
        const plated = role === "surface" && style?.card?.plate;
        return !plated && palette?.[role] || Scene.hexOf(colours[role]);
    }

    Connections {
        target: Fresence

        function onActed(key, done, drawnElsewhere) {
            if (key === root.key && !done)
                refused.restart();
        }
    }

    Item {
        id: body
        width: root.width
        height: root.height
        opacity: root.view.dimmed ? 0.45 : 1

        Behavior on opacity {
            NumberAnimation {
                duration: 200
                easing.type: Easing.OutQuad
            }
        }

        // Destroyed with the scene, so nothing of a card that is cleared stays in memory or on screen.
        Loader {
            id: player
            anchors.fill: parent
            active: root.view.kind === "scene" && !root.newer

            sourceComponent: FresenceScene {
                scene: root.view.scene
                palette: root.palette
                dark: root.dark
                live: root.live
                radius: root.radius
                zoom: root.zoom
                style: root.style
                awake: !root.view.closed && (Fresence.motion === "always" || !root.preview && Fresence.living === root.key)
                // Later, when the scene that woke it is drawn and it is known whether it has loops.
                onWoken: Qt.callLater(root.claim)
                onExtentChanged: {
                    if (extent.width > 0 && extent.height > 0)
                        root.kept = extent;
                }
                onTapped: tap => {
                    if (root.view.own)
                        Fresence.act(root.key, root.room, root.tile, tap);
                }
            }
        }

        Image {
            id: picture
            anchors.fill: parent
            visible: status === Image.Ready
            source: root.view.kind === "picture" ? Link.urlOf(root.view.path) : ""
            fillMode: Image.PreserveAspectFit
            mipmap: true
            // A cached one would outlive the card it shows.
            cache: false
        }

        Rectangle {
            anchors.fill: parent
            visible: !player.active && !picture.visible
            radius: (root.style?.card?.radius ?? root.radius) * root.zoom
            color: root.colour("surface")
            border.width: root.style?.card ? (root.style.card.border ?? 0) * root.zoom : 1
            border.color: root.style?.card?.borderColor ?? root.colour("outlineVariant")

            Text {
                id: named
                x: 8
                y: words.y + (words.height - words.contentHeight) / 2 - height
                width: parent.width - 16
                visible: root.newer && parent.height - 16 >= 4 * font.pixelSize
                horizontalAlignment: Text.AlignHCenter
                maximumLineCount: 1
                elide: Text.ElideRight
                textFormat: Text.PlainText
                color: words.color
                font.pixelSize: 13 * root.zoom
                font.family: words.font.family
                text: root.newer ? root.view.label : ""
            }

            Text {
                id: words
                anchors.fill: parent
                anchors.margins: 8
                anchors.topMargin: named.visible ? 8 + named.height : 8
                horizontalAlignment: Text.AlignHCenter
                verticalAlignment: Text.AlignVCenter
                wrapMode: Text.WordWrap
                fontSizeMode: Text.Fit
                minimumPixelSize: 11 * root.zoom
                elide: Text.ElideRight
                textFormat: Text.PlainText
                color: root.colour("onSurfaceVariant")
                font.pixelSize: 13 * root.zoom
                font.family: root.style?.font || Qt.application.font.family
                text: {
                    if (root.newer)
                        return Link.notice("newer");
                    if (root.view.pending && Fresence.pictures && Fresence.samples === "")
                        return "";
                    if (root.view.kind === "picture")
                        return Link.notice(root.view.closed ? "closed" : "hidden");
                    return Link.notice(root.view.kind);
                }
            }
        }
    }

    // A tap that did not work: the tile shakes its head and keeps its scene.
    SequentialAnimation {
        id: refused

        NumberAnimation {
            target: body
            property: "x"
            to: -5
            duration: 50
        }
        NumberAnimation {
            target: body
            property: "x"
            to: 4
            duration: 80
        }
        NumberAnimation {
            target: body
            property: "x"
            to: -2
            duration: 70
        }
        NumberAnimation {
            target: body
            property: "x"
            to: 0
            duration: 60
        }
    }
}
