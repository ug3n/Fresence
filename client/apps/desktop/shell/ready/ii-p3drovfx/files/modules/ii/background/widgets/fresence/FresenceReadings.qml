pragma ComponentBehavior: Bound

import QtQuick
import qs.services
import qs.modules.common
import qs.modules.common.widgets

// Numbers: one large reading, or a row per device for batteries and computers.
Item {
    id: root

    required property var face
    readonly property var entry: face.entry
    readonly property bool bleed: false
    readonly property bool listed: face.type === "battery" || face.type === "computer"

    readonly property var one: root.reading()
    readonly property string icon: one.icon
    readonly property string title: face.str(entry?.label) || one.title

    readonly property var items: listed ? (entry?.items ?? []).map(item => root.row(item)) : []
    readonly property int rowHeight: face.low ? 20 : 30
    readonly property int fit: Math.max(1, Math.floor(height / rowHeight))
    readonly property int shown: items.length > fit ? fit - 1 : items.length

    function percent(fill) {
        return fill === undefined ? "-" : Math.round(fill * 100) + "%";
    }

    function gigabytes(bytes) {
        return Math.round(bytes / 1e9) + " GB";
    }

    function row(item) {
        const names = { "cpu": "CPU", "memory": Translation.tr("Memory"), "disk": Translation.tr("Disk") };
        const device = face.str(item.device);
        let name = face.type === "computer" ? (names[item.source] ?? face.str(item.source)) : device;
        if (face.type === "computer" && face.width > 300 && device !== "")
            name += " · " + device;
        return {
            "name": name || Translation.tr("Device"),
            "value": root.percent(item.fill),
            "fill": item.fill ?? 0,
            "stale": !!item.stale,
            "charging": !!item.charging
        };
    }

    function made(icon, title, value, sub, fill) {
        return { "icon": icon, "title": title, "value": value, "sub": sub ?? "", "fill": fill ?? -1 };
    }

    function reading() {
        const e = root.entry ?? {};
        switch (face.type) {
        case "battery":
            return made("battery_full", Translation.tr("Battery"), "", "");
        case "computer":
            return made("memory", Translation.tr("Computer"), "", "");
        case "weather":
            return weather(e);
        case "air": {
            const aqi = e.us_aqi;
            const word = aqi === undefined ? "" : aqi <= 50 ? Translation.tr("Good") : aqi <= 100 ? Translation.tr("Moderate")
                : aqi <= 150 ? Translation.tr("Poor for some") : Translation.tr("Poor");
            return made("air", Translation.tr("Air"), aqi === undefined ? "-" : String(aqi), word);
        }
        case "flight": {
            const phases = {
                "scheduled": Translation.tr("Scheduled"), "in_air": Translation.tr("In the air"),
                "landing": Translation.tr("Landing"), "landed": Translation.tr("Landed"),
                "lost_signal": Translation.tr("Signal lost"), "hidden": Translation.tr("Hidden")
            };
            return made("flight", Translation.tr("Flight"), face.str(e.callsign) || "-", phases[e.phase] ?? "");
        }
        case "chess":
            return made("chess", Translation.tr("Chess"), e.rating === undefined ? "-" : String(e.rating),
                [face.str(e.user), face.str(e.mode)].filter(part => part !== "").join(" · "));
        case "clock": {
            const offset = e.utc_offset_s ?? 0;
            const there = new Date(face.now + offset * 1000);
            const local = new Date(2000, 0, 1, there.getUTCHours(), there.getUTCMinutes());
            const hours = offset / 3600;
            return made("schedule", Translation.tr("Local time"), Qt.formatTime(local, Config.options.time.format),
                "UTC" + (hours < 0 ? "" : "+") + hours);
        }
        }
        return value(e);
    }

    function weather(e) {
        const kinds = {
            "clear": ["clear_day", Translation.tr("Clear")], "mostly_clear": ["clear_day", Translation.tr("Mostly clear")],
            "partly": ["partly_cloudy_day", Translation.tr("Partly cloudy")], "clouds": ["cloud", Translation.tr("Cloudy")],
            "fog": ["foggy", Translation.tr("Fog")], "drizzle": ["rainy", Translation.tr("Drizzle")],
            "rain": ["rainy", Translation.tr("Rain")], "showers": ["rainy", Translation.tr("Showers")],
            "snow": ["weather_snowy", Translation.tr("Snow")], "snow_grains": ["weather_snowy", Translation.tr("Snow grains")],
            "snow_showers": ["weather_snowy", Translation.tr("Snow showers")], "thunder": ["thunderstorm", Translation.tr("Thunder")],
            "hail": ["weather_hail", Translation.tr("Hail")], "sleet": ["weather_mix", Translation.tr("Sleet")],
            "freezing_rain": ["weather_mix", Translation.tr("Freezing rain")]
        };
        const kind = kinds[e.condition] ?? ["partly_cloudy_day", ""];
        return made(kind[0], face.str(e.place) || Translation.tr("Weather"),
            e.temp_c === undefined ? "-" : Math.round(e.temp_c) + "°", kind[1]);
    }

    function value(e) {
        const source = face.str(e.source);
        const name = source === "" ? Translation.tr("Value") : source.charAt(0).toUpperCase() + source.slice(1);
        const said = face.str(e.subtext);
        if (e.count !== undefined) {
            const goal = e.goal > 0 ? e.goal : 0;
            return made("footprint", name, String(e.count), goal ? Translation.tr("of %1").arg(goal) : said,
                goal ? Math.min(1, e.count / goal) : -1);
        }
        if (e.duration_s !== undefined)
            return made("bedtime", name, face.span(e.duration_s), said);
        if (e.time !== undefined) {
            const at = Date.parse(e.time);
            const from = Date.parse(e.since ?? "");
            const left = (at - face.now) / 1000;
            const day = Qt.formatDate(new Date(at), "d MMM yyyy");
            return made("event", name, left > 0 ? face.span(left) : day, left > 0 ? day : said,
                at > from ? Math.max(0, Math.min(1, (face.now - from) / (at - from))) : -1);
        }
        if (e.since !== undefined)
            return made("timer", name, face.span((face.now - Date.parse(e.since)) / 1000), said);
        if (e.used_bytes !== undefined)
            return made("hard_drive", name, percent(e.fill),
                e.total_bytes ? gigabytes(e.used_bytes) + " / " + gigabytes(e.total_bytes) : gigabytes(e.used_bytes), e.fill);
        return made(e.charging ? "bolt" : "monitoring", name, face.str(e.text) || percent(e.fill), said, e.fill);
    }

    Column {
        visible: !root.listed
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: parent.bottom
        spacing: root.face.low ? 1 : 4

        StyledText {
            width: parent.width
            height: root.face.low ? 36 : 72
            textFormat: Text.PlainText
            verticalAlignment: Text.AlignBottom
            text: root.one.value
            color: root.face.textColor
            elide: Text.ElideRight
            fontSizeMode: Text.Fit
            minimumPixelSize: 12
            font.pixelSize: root.face.low ? 30 : 60
            font.family: Appearance.font.family.numbers
            font.weight: Font.Bold
        }

        StyledText {
            width: parent.width
            visible: text !== ""
            textFormat: Text.PlainText
            text: root.one.sub
            color: root.face.subColor
            elide: Text.ElideRight
            font.pixelSize: root.face.low ? Appearance.font.pixelSize.smaller : Appearance.font.pixelSize.normal
        }

        Rectangle {
            width: parent.width
            height: root.face.low ? 4 : 8
            visible: root.one.fill >= 0
            radius: height / 2
            color: root.face.trackColor

            Rectangle {
                width: parent.width * Math.max(0, Math.min(1, root.one.fill))
                height: parent.height
                radius: height / 2
                color: root.face.accentColor

                Behavior on width {
                    animation: Appearance.animation.elementMoveFast.numberAnimation.createObject(this)
                }
            }
        }
    }

    Column {
        visible: root.listed
        width: parent.width

        Repeater {
            model: root.items.slice(0, root.shown)

            Item {
                id: line
                required property var modelData
                width: parent.width
                height: root.rowHeight
                opacity: modelData.stale ? 0.45 : 1

                StyledText {
                    id: nameText
                    anchors.verticalCenter: parent.verticalCenter
                    width: line.width * (root.face.narrow ? 0.55 : 0.34)
                    textFormat: Text.PlainText
                    elide: Text.ElideRight
                    text: line.modelData.name
                    color: root.face.textColor
                    font.pixelSize: Appearance.font.pixelSize.smaller
                }

                Rectangle {
                    anchors.left: nameText.right
                    anchors.right: valueText.left
                    anchors.leftMargin: 8
                    anchors.rightMargin: 8
                    anchors.verticalCenter: parent.verticalCenter
                    visible: !root.face.narrow
                    height: root.face.low ? 6 : 8
                    radius: height / 2
                    color: root.face.trackColor

                    Rectangle {
                        width: parent.width * Math.max(0, Math.min(1, line.modelData.fill))
                        height: parent.height
                        radius: height / 2
                        color: root.face.accentColor
                    }
                }

                StyledText {
                    id: valueText
                    anchors.right: parent.right
                    anchors.verticalCenter: parent.verticalCenter
                    width: 44
                    horizontalAlignment: Text.AlignRight
                    text: line.modelData.value
                    color: root.face.textColor
                    font.pixelSize: Appearance.font.pixelSize.smaller
                }

                MaterialSymbol {
                    anchors.right: valueText.right
                    anchors.rightMargin: 34
                    anchors.verticalCenter: parent.verticalCenter
                    visible: line.modelData.charging && root.face.narrow
                    text: "bolt"
                    iconSize: Appearance.font.pixelSize.small
                    color: root.face.accentColor
                }
            }
        }

        StyledText {
            visible: root.items.length > root.shown || root.items.length === 0
            text: root.items.length === 0 ? Translation.tr("Nothing to show")
                : Translation.tr("+%1 more").arg(root.items.length - root.shown)
            color: root.face.subColor
            font.pixelSize: Appearance.font.pixelSize.smaller
        }
    }
}
