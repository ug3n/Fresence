pragma ComponentBehavior: Bound

import QtQuick
import Qt5Compat.GraphicalEffects
import qs.services
import qs.modules.common
import qs.modules.common.widgets

// Music, video, a game, photos and clips. A photo fills the card.
Item {
    id: root

    required property var face
    readonly property var entry: face.entry
    readonly property bool isMedia: face.type === "media"
    readonly property bool isGame: face.type === "game"
    readonly property bool isFiles: face.type === "photos" || face.type === "clips"

    readonly property var posts: isFiles ? (entry?.items ?? [])
        .filter(item => !(Date.parse(item.expires_at ?? "") <= face.now))
        .sort((a, b) => Date.parse(b.posted_at) - Date.parse(a.posted_at)) : []
    readonly property var photo: face.type === "photos" ? posts.find(item => !!item.path) ?? null : null
    readonly property bool bleed: photo !== null

    // A picture of a card is loaded from https, data:image/ or the path of a photo, nothing else.
    readonly property string art: {
        const url = face.str(entry?.art_url);
        return url.startsWith("https://") || url.startsWith("data:image/") ? url : "";
    }

    readonly property string icon: {
        if (isGame)
            return "sports_esports";
        if (face.type === "photos")
            return "photo_library";
        if (face.type === "clips")
            return "movie";
        if (entry?.title !== undefined && !entry?.playing)
            return "pause";
        return entry?.kind === "video" ? "movie" : "music_note";
    }
    readonly property string title: face.str(entry?.label) || (isGame ? Translation.tr("Game")
        : face.type === "photos" ? Translation.tr("Photos") : face.type === "clips" ? Translation.tr("Clips")
        : entry?.kind === "video" ? Translation.tr("Video") : Translation.tr("Music"))

    readonly property string headline: {
        if (isGame)
            return face.str(entry?.name) || Translation.tr("No game");
        if (isMedia)
            return face.str(entry?.title) || Translation.tr("Nothing playing");
        if (posts.length === 0)
            return face.type === "clips" ? Translation.tr("No clips") : Translation.tr("No photos");
        return face.type === "clips" ? Translation.tr("Clips: %1").arg(posts.length)
            : Translation.tr("Photos: %1").arg(posts.length);
    }
    readonly property string second: {
        if (isMedia)
            return face.str(entry?.artist);
        const at = Date.parse((isGame ? entry?.since : posts[0]?.posted_at) ?? "");
        if (isNaN(at))
            return "";
        const ago = face.span((face.now - at) / 1000);
        return isGame ? Translation.tr("for %1").arg(ago) : Translation.tr("%1 ago").arg(ago);
    }

    readonly property real length: isMedia ? entry?.length_s ?? 0 : 0
    readonly property real position: {
        let at = entry?.position_s ?? 0;
        const since = Date.parse(entry?.position_at ?? "");
        if (entry?.playing && face.current && !isNaN(since))
            at += (face.now - since) / 1000;
        return Math.max(0, Math.min(length, at));
    }

    readonly property bool wide: width > height * 1.5
    readonly property bool timesShown: length > 0 && !face.low

    Binding {
        target: root.face
        property: "seconds"
        value: root.timesShown && !!root.entry?.playing && root.face.current
    }

    function clock(seconds) {
        const whole = Math.floor(seconds);
        return Math.floor(whole / 60) + ":" + String(whole % 60).padStart(2, "0");
    }

    component Picture: Image {
        id: picture
        property real corner: 0
        fillMode: Image.PreserveAspectCrop
        asynchronous: true
        sourceSize.width: width * root.face.renderScale
        sourceSize.height: height * root.face.renderScale
        layer.enabled: true
        layer.smooth: true
        layer.textureSize: Qt.size(width * root.face.renderScale, height * root.face.renderScale)
        layer.effect: OpacityMask {
            maskSource: Rectangle {
                width: picture.width
                height: picture.height
                radius: picture.corner
            }
        }
    }

    Loader {
        anchors.fill: parent
        active: root.bleed

        sourceComponent: Item {
            Picture {
                anchors.fill: parent
                corner: root.face.radius
                source: "file://" + String(root.photo?.path ?? "").split("/").map(encodeURIComponent).join("/")
            }

            Rectangle {
                anchors.left: parent.left
                anchors.bottom: parent.bottom
                anchors.margins: 12
                width: Math.min(chip.implicitWidth + 20, parent.width - 24)
                height: chip.implicitHeight + 10
                radius: Appearance.rounding.scale === 0 ? 0 : height / 2
                color: WidgetColorScheme.cardBgColor

                StyledText {
                    id: chip
                    anchors.fill: parent
                    anchors.leftMargin: 10
                    anchors.rightMargin: 10
                    textFormat: Text.PlainText
                    elide: Text.ElideRight
                    text: root.title + " · " + root.posts.length
                    color: root.face.textColor
                    font.pixelSize: Appearance.font.pixelSize.smaller
                }
            }
        }
    }

    Item {
        anchors.fill: parent
        visible: !root.bleed

        Rectangle {
            id: cover
            // A low narrow tile has room for the words only.
            readonly property real side: root.face.narrow || (root.face.low && !root.wide) ? 0
                : root.wide ? root.height : Math.max(0, root.height - words.height - 8)
            visible: side >= 32
            width: visible ? side : 0
            height: width
            radius: Appearance.rounding.normal
            color: root.face.trackColor

            MaterialSymbol {
                anchors.centerIn: parent
                visible: picture.status !== Image.Ready
                text: root.icon
                iconSize: parent.width * 0.45
                color: root.face.accentColor
            }

            Picture {
                id: picture
                anchors.fill: parent
                corner: cover.radius
                source: root.art
                visible: status === Image.Ready
            }
        }

        Column {
            id: words
            anchors.left: root.wide && cover.visible ? cover.right : parent.left
            anchors.leftMargin: root.wide && cover.visible ? 12 : 0
            anchors.right: parent.right
            anchors.bottom: parent.bottom
            spacing: 2

            StyledText {
                width: parent.width
                textFormat: Text.PlainText
                text: root.headline
                color: root.face.textColor
                wrapMode: Text.Wrap
                elide: Text.ElideRight
                maximumLineCount: root.face.low ? 1 : 2
                font.pixelSize: root.face.low ? Appearance.font.pixelSize.small : Appearance.font.pixelSize.larger
                font.weight: Font.Bold
            }

            StyledText {
                width: parent.width
                visible: text !== ""
                textFormat: Text.PlainText
                elide: Text.ElideRight
                text: root.second
                color: root.face.subColor
                font.pixelSize: Appearance.font.pixelSize.smaller
            }

            StyledText {
                width: parent.width
                visible: root.wide && !root.face.low && text !== ""
                textFormat: Text.PlainText
                elide: Text.ElideRight
                text: root.isMedia ? root.face.str(root.entry?.album) : ""
                color: root.face.subColor
                font.pixelSize: Appearance.font.pixelSize.smaller
            }

            Item {
                width: parent.width
                height: 10
                visible: root.length > 0

                Rectangle {
                    anchors.verticalCenter: parent.verticalCenter
                    width: parent.width
                    height: 4
                    radius: 2
                    color: root.face.trackColor

                    Rectangle {
                        width: root.length > 0 ? parent.width * root.position / root.length : 0
                        height: parent.height
                        radius: 2
                        color: root.face.accentColor
                    }
                }
            }

            StyledText {
                visible: root.timesShown
                text: root.clock(root.position) + " / " + root.clock(root.length)
                color: root.face.subColor
                font.pixelSize: Appearance.font.pixelSize.smallest
            }
        }
    }
}
