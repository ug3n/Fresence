import QtQuick
import QtQuick.Layouts
import qs.services
import qs.modules.common
import qs.modules.common.widgets
import qs.modules.settings.configs.widgets

ContentPage {
    id: root
    forceWidth: false

    signal goBack

    WidgetPageHeader {
        title: Translation.tr("Fresence Tile Options")
        onBack: root.goBack()
    }

    ContentSection {
        title: Translation.tr("Look of all tiles")
        icon: "palette"

        ConfigSelectionArray {
            Layout.fillWidth: true
            options: [
                { displayName: "Fresence", icon: "interests", value: "fresence" },
                { displayName: Translation.tr("Shell"), icon: "palette", value: "shell" }
            ]
            currentValue: Config.options.background.widgets.fresence.look
            onSelected: value => Config.options.background.widgets.fresence.look = value
        }
    }

    ContentSection {
        title: Translation.tr("Motion of all tiles")
        icon: "animation"

        ColumnLayout {
            Layout.fillWidth: true
            spacing: 4

            ConfigSelectionArray {
                Layout.fillWidth: true
                options: [
                    { displayName: Translation.tr("Calm"), icon: "bedtime", value: "calm" },
                    { displayName: Translation.tr("Always"), icon: "animation", value: "always" }
                ]
                currentValue: Config.options.background.widgets.fresence.motion
                onSelected: value => Config.options.background.widgets.fresence.motion = value
            }

            DesktopWidgetVisualOptions {
                Layout.fillWidth: true
            }
        }
    }
}
