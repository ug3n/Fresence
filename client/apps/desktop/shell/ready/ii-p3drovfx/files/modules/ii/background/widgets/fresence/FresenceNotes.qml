pragma ComponentBehavior: Bound

import QtQuick
import qs.services
import qs.modules.common
import qs.modules.common.widgets

// Words, and the kinds with nothing more to draw: they show their label and kind.
Item {
    id: root

    required property var face
    readonly property var entry: face.entry
    readonly property bool bleed: false

    readonly property string said: face.str(entry?.text)
    readonly property string icon: said !== "" ? "notes" : face.type === "image" ? "image"
        : face.type === "season" ? "eco" : face.type === "text" ? "notes" : "widgets"
    readonly property string kindName: face.type === "image" ? Translation.tr("Image")
        : face.type === "season" ? Translation.tr("Season")
        : face.type === "text" || face.type === "value" ? Translation.tr("Note")
        : Translation.tr("New kind of tile")
    readonly property string title: face.str(entry?.label) || (said !== "" ? Translation.tr("Note") : "Fresence")

    Column {
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: parent.bottom
        spacing: 2

        StyledText {
            width: parent.width
            textFormat: Text.PlainText
            text: root.said || root.kindName
            color: root.said !== "" ? root.face.textColor : root.face.subColor
            wrapMode: Text.Wrap
            elide: Text.ElideRight
            maximumLineCount: Math.max(1, Math.floor((root.height - (more.visible ? more.height + 2 : 0))
                / (font.pixelSize * 1.35)))
            font.pixelSize: root.face.low ? Appearance.font.pixelSize.normal : Appearance.font.pixelSize.huge
        }

        StyledText {
            id: more
            width: parent.width
            visible: text !== ""
            textFormat: Text.PlainText
            elide: Text.ElideRight
            text: root.face.str(root.entry?.subtext)
            color: root.face.subColor
            font.pixelSize: Appearance.font.pixelSize.smaller
        }
    }
}
