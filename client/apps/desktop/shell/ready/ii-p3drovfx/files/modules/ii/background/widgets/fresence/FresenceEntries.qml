pragma Singleton
pragma ComponentBehavior: Bound

import QtQuick
import Quickshell
import Quickshell.Io
import qs.services
import qs.modules.common
import "file://<module>"

// The Fresence catalogue as entries of WidgetsRegistry, one widget id per tile.
Singleton {
    id: root

    readonly property string prefix: "fresence:"
    // A file of invented cards for checks, "" for live cards.
    readonly property string samples: ""
    // "fresence": tiles as the app draws them. "shell": cards, colours and font of the shell.
    readonly property string look: Config.options.background.widgets.fresence.look === "shell" ? "shell" : "fresence"
    readonly property var icons: ({
        "scene": "interests", "value": "monitoring", "battery": "battery_full", "computer": "memory",
        "media": "music_note", "game": "sports_esports", "weather": "partly_cloudy_day", "air": "air",
        "flight": "flight", "chess": "chess", "clock": "schedule", "text": "notes",
        "photos": "photo_library", "clips": "movie", "image": "image", "season": "eco"
    })
    readonly property var entries: Fresence.catalog.map(one => root.entryOf(root.prefix + one.id, one))

    // Friends write the names, and the drawer's labels would render markup.
    function plain(value) {
        return String(value ?? "").replace(/</g, "\uFF1C").replace(/&/g, "\uFF06");
    }

    // A tile with no label is named by its type.
    function titleOf(one) {
        const name = root.plain(one.name);
        return one.name === one.type ? Translation.tr(name.charAt(0).toUpperCase() + name.slice(1)) : name;
    }

    function entryOf(widgetId, one) {
        const name = one ? root.titleOf(one) : Translation.tr("Fresence tile");
        const person = one ? root.plain(one.personName) : "";
        return {
            "widgetId": widgetId,
            "name": person === "" ? name : name + " - " + person,
            "category": "Fresence",
            "qmlPath": Qt.resolvedUrl("FresenceWidget.qml"),
            "icon": root.icons[one?.type] ?? "widgets",
            "description": one ? Translation.tr("%1 from %2, %3x%4").arg(name).arg(person).arg(one.cols).arg(one.rows) : "",
            "configPage": "widgets/DesktopFresenceConfig.qml"
        };
    }

    // Also for a tile the catalogue does not list now, so a placed one stays.
    function entryFor(widgetId) {
        return root.entries.find(entry => entry.widgetId === widgetId) ?? root.entryOf(widgetId, null);
    }

    // A widget id carries no size, so a placed tile keeps its own while the app is closed.
    function sizeOf(id) {
        return saved.sizes[id] ?? null;
    }

    function remember(id, cols, rows) {
        const known = saved.sizes[id];
        if (known && known.cols === cols && known.rows === rows)
            return;
        const sizes = Object.assign({}, saved.sizes);
        sizes[id] = { "cols": cols, "rows": rows };
        saved.sizes = sizes;
    }

    Binding {
        target: Fresence
        property: "motion"
        value: Config.options.background.widgets.fresence.motion === "always" ? "always" : "calm"
    }

    Binding {
        target: Fresence
        property: "pictures"
        value: root.look === "fresence"
    }

    Binding {
        target: Fresence
        property: "samples"
        value: root.samples
    }

    FileView {
        path: (Quickshell.env("XDG_STATE_HOME") || Quickshell.env("HOME") + "/.local/state") + "/fresence/shell.json"
        blockLoading: true
        printErrors: false
        onAdapterUpdated: writeAdapter()

        JsonAdapter {
            id: saved
            property var sizes: ({})
        }
    }
}
