pragma ComponentBehavior: Bound

import QtQuick
import qs
import qs.services
import qs.modules.common
import qs.modules.ii.background.widgets
import qs.modules.ii.background.widgets.fresence
import "file://<module>"

// One Fresence tile on the desktop; which one is in the widget id.
ExpressiveCardWidget {
    id: root

    configEntryName: "fresence"

    // Not a binding: the shell replaces widgetInstance on every move, also while the size below is being applied.
    property string catalogueId: ""
    onWidgetInstanceChanged: catalogueId = String(widgetInstance?.widgetId ?? "").slice(FresenceEntries.prefix.length)
    readonly property var ids: catalogueId.split("/").map(part => decodeURIComponent(part))
    readonly property var entry: (Fresence.rooms ?? []).find(r => r.id === root.ids[0])
        ?.people.find(p => p.id === root.ids[1])
        ?.tiles.find(t => t.id === root.ids[2]) ?? null
    readonly property var size: (entry?.cols > 0 && entry?.rows > 0 ? entry : FresenceEntries.sizeOf(catalogueId))
        ?? ({ "cols": 2, "rows": 2 })
    readonly property bool shellLook: FresenceEntries.look === "shell"
    // Drawn here only in the look of the shell; scenes and the empty place are always the module's.
    readonly property bool ownFace: shellLook && entry !== null && entry.type !== "scene"

    readonly property var listed: Fresence.catalog.find(one => one.id === root.catalogueId) ?? null
    onListedChanged: FresenceEntries.remember(listed)

    // A 2x2 tile (152 px in Fresence) takes the shell's 240 px unit.
    readonly property real baseZoom: 240 / 152
    designWidth: (size.cols * 80 - 8) * baseZoom
    designHeight: (size.rows * 80 - 8) * baseZoom
    // A tile of the module draws its own plate, which would double a translucent card.
    showCard: root.shellLook && (root.ownFace || WidgetColorScheme.backgroundTintOpacity === 1)

    readonly property var shellPalette: ["primary", "onPrimary", "primaryContainer", "onPrimaryContainer",
        "inversePrimary", "secondary", "onSecondary", "secondaryContainer", "onSecondaryContainer",
        "tertiary", "onTertiary", "tertiaryContainer", "onTertiaryContainer", "error", "onError",
        "errorContainer", "onErrorContainer", "surface", "onSurface", "onSurfaceVariant", "inverseSurface",
        "inverseOnSurface", "outline", "outlineVariant", "surfaceContainer", "surfaceContainerHigh",
        "surfaceContainerHighest"].reduce((found, role) => {
            found[role] = Appearance.m3colors["m3" + role];
            return found;
        }, {})

    // Only the empty place takes these, so scenes keep their own colours.
    readonly property var placePalette: ({
        surface: Appearance.colors.colSurfaceContainerHigh,
        secondaryContainer: Appearance.colors.colSecondaryContainer,
        onSecondaryContainer: Appearance.colors.colOnSecondaryContainer,
        onSurfaceVariant: Appearance.colors.colOnSurfaceVariant,
        outlineVariant: Appearance.colors.colOutlineVariant
    })

    readonly property var tileStyle: ({
        card: {
            // The tile scales its radius by its zoom.
            radius: root.cardRadius / root.baseZoom,
            border: 0,
            plate: root.cardColor
        },
        font: Appearance.font.family.main,
        accents: {
            red: Appearance.m3colors.term1,
            green: Appearance.m3colors.term2,
            yellow: Appearance.m3colors.term3,
            blue: Appearance.m3colors.term4,
            purple: Appearance.m3colors.term5,
            teal: Appearance.m3colors.term6
        }
    })

    FresenceTile {
        visible: !root.ownFace
        // A tap would take the press that edit mode drags with, and must not act from the lock screen.
        enabled: !root.editModeActive && root.actionsEnabled && !GlobalStates.screenLocked
        // Drawn at the size it is shown at, then scaled back: the shell's own scale would blur it.
        width: root.designWidth * root.renderScale
        height: root.designHeight * root.renderScale
        transformOrigin: Item.TopLeft
        scale: 1 / root.renderScale
        zoom: root.baseZoom * root.renderScale
        radius: 16
        room: root.ids[0] ?? ""
        person: root.ids[1] ?? ""
        tile: root.ids[2] ?? ""
        icon: FresenceEntries.sizeOf(root.catalogueId)?.icon ?? ""
        palette: root.shellLook ? root.shellPalette : root.placePalette
        style: root.shellLook ? root.tileStyle : null
        dark: Appearance.m3colors.darkmode
        live: root.live && visible
        preview: root.isPreview
    }

    Loader {
        anchors.fill: parent
        active: root.ownFace
        opacity: Fresence.status === "closed" || root.entry?.stale ? 0.45 : 1

        Behavior on opacity {
            animation: Appearance.animation.elementMoveFast.numberAnimation.createObject(this)
        }

        sourceComponent: FresenceBuiltIn {
            entry: root.entry
            live: root.live
            current: Fresence.status === "on" && !root.entry?.stale
            radius: root.cardRadius
            renderScale: root.renderScale
        }
    }
}
