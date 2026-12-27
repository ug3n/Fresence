pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Shapes
import "link.mjs" as Link
import "outlines.mjs" as Outlines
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
    /** The `icon` of the catalogue entry, for a shell that starts while the app is closed. */
    property string icon: ""
    /** The style of the shell, see FresenceScene. */
    property var style: null

    readonly property string key: JSON.stringify([room, person, tile])
    readonly property var view: Link.view(Fresence.state, room, person, tile)
    readonly property bool newer: view.kind === "scene" && !Scene.readable(view.scene)
    readonly property var colours: Scene.paletteOf(palette, dark, style).roles
    property size kept: Qt.size(160, 160)
    property string lastIcon: ""

    implicitWidth: kept.width * zoom
    implicitHeight: kept.height * zoom

    // A scene says its size itself; a tile without one has that of its place on the card.
    onViewChanged: {
        if (view.cols > 0 && view.rows > 0)
            kept = Qt.size(view.cols * 80 - 8, view.rows * 80 - 8);
        if (view.icon)
            lastIcon = view.icon;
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

    FontLoader {
        id: symbols
        source: Qt.resolvedUrl("fonts/material_symbols_rounded.ttf")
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
            id: place
            anchors.fill: parent
            visible: !player.active && !picture.visible

            readonly property string why: {
                if (root.newer)
                    return "newer";
                if (root.view.pending && Fresence.pictures && Fresence.samples === "")
                    return "";
                if (root.view.kind === "picture")
                    return root.view.closed ? "closed" : "hidden";
                return root.view.kind;
            }
            readonly property bool closed: why === "closed"
            readonly property bool low: height < 100 * root.zoom

            radius: (root.style?.card?.radius ?? root.radius) * root.zoom
            color: root.colour("surface")
            border.width: root.style?.card ? (root.style.card.border ?? 0) * root.zoom : 1
            border.color: root.style?.card?.borderColor ?? root.colour("outlineVariant")

            Shape {
                id: figure
                anchors.centerIn: parent
                anchors.verticalCenterOffset: place.low ? 0 : -9 * root.zoom
                width: (place.low ? 36 : 60) * root.zoom
                height: width
                visible: place.closed
                preferredRendererType: Shape.CurveRenderer

                ShapePath {
                    strokeWidth: -1
                    fillColor: root.colour("secondaryContainer")

                    PathSvg {
                        path: Outlines.loopData(Outlines.outlinePoints(Link.figureOf(root.tile)), figure.width, figure.width, 0, 1, figure.width / 2, figure.width / 2)
                    }
                }

                Text {
                    anchors.centerIn: parent
                    textFormat: Text.PlainText
                    color: root.colour("onSecondaryContainer")
                    font.family: symbols.name
                    font.pixelSize: (place.low ? 20 : 32) * root.zoom
                    text: root.icon || root.lastIcon || "widgets"
                }
            }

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
                anchors.bottomMargin: place.closed ? 12 * root.zoom : 8
                visible: !place.closed || !place.low
                horizontalAlignment: Text.AlignHCenter
                verticalAlignment: place.closed ? Text.AlignBottom : Text.AlignVCenter
                wrapMode: Text.WordWrap
                fontSizeMode: Text.Fit
                minimumPixelSize: 11 * root.zoom
                elide: Text.ElideRight
                textFormat: Text.PlainText
                color: root.colour("onSurfaceVariant")
                font.pixelSize: (place.closed ? 11 : 13) * root.zoom
                font.family: root.style?.font || Qt.application.font.family
                text: Link.notice(place.why)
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
