pragma ComponentBehavior: Bound

import QtQuick
import Quickshell
import qs.services
import qs.modules.common
import qs.modules.common.widgets

// The shell's own face for a tile that is not a scene: a header and the body of its kind.
// Every text of a card is drawn as plain text.
Item {
    id: root

    property var entry: null
    property bool live: true
    // The card is connected and not stale, so what plays on it goes on.
    property bool current: true
    property real radius: 0
    property real renderScale: 1
    // Set by a body while it shows seconds.
    property bool seconds: false

    readonly property string type: String(entry?.type ?? "")
    readonly property bool narrow: width < 150
    readonly property bool low: height < 150
    readonly property int pad: low ? 12 : 18

    readonly property color textColor: WidgetColorScheme.textColorOnBg
    readonly property color subColor: WidgetColorScheme.subtextColorOnBg
    readonly property color accentColor: WidgetColorScheme.accentColor
    readonly property color trackColor: Qt.alpha(textColor, 0.14)

    readonly property string kind: {
        if (["media", "game", "photos", "clips"].indexOf(type) >= 0)
            return "media";
        if (["battery", "computer", "weather", "air", "flight", "chess", "clock"].indexOf(type) >= 0)
            return "readings";
        const numbers = ["fill", "used_bytes", "time", "since", "count", "duration_s", "charging"];
        return type === "value" && numbers.some(name => entry[name] !== undefined) ? "readings" : "note";
    }

    SystemClock {
        id: ticks
        enabled: root.live && (root.type === "clock" || root.kind === "media"
            || root.entry?.since !== undefined || root.entry?.time !== undefined)
        precision: root.seconds ? SystemClock.Seconds : SystemClock.Minutes
    }
    readonly property real now: ticks.date.getTime()

    function str(value) {
        return value === undefined || value === null ? "" : String(value);
    }

    function span(seconds) {
        const minutes = Math.floor(Math.max(0, seconds) / 60);
        if (minutes < 60)
            return minutes + " min";
        const hours = Math.floor(minutes / 60);
        if (hours < 48)
            return hours + "h " + (minutes % 60) + "m";
        return Math.floor(hours / 24) + " d";
    }

    Row {
        id: head
        x: root.pad
        y: root.pad
        width: root.width - root.pad * 2
        spacing: 6
        visible: !(body.item?.bleed ?? false)

        MaterialSymbol {
            id: headIcon
            anchors.verticalCenter: parent.verticalCenter
            text: body.item?.icon ?? "widgets"
            iconSize: Appearance.font.pixelSize.normal
            color: root.accentColor
        }

        StyledText {
            anchors.verticalCenter: parent.verticalCenter
            width: head.width - headIcon.width - head.spacing
            textFormat: Text.PlainText
            elide: Text.ElideRight
            text: body.item?.title ?? ""
            font.pixelSize: Appearance.font.pixelSize.smaller
            color: root.subColor
        }
    }

    Loader {
        id: body
        readonly property bool bleed: item?.bleed ?? false
        x: bleed ? 0 : root.pad
        y: bleed ? 0 : root.pad + head.height + 4
        width: root.width - x * 2
        height: root.height - y - (bleed ? 0 : root.pad)
        sourceComponent: root.kind === "media" ? media : root.kind === "readings" ? readings : note
    }

    Component {
        id: media
        FresenceMedia {
            face: root
        }
    }

    Component {
        id: readings
        FresenceReadings {
            face: root
        }
    }

    Component {
        id: note
        FresenceNotes {
            face: root
        }
    }
}
