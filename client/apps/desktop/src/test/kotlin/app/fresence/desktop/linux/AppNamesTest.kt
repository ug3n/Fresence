package app.fresence.desktop.linux

import app.fresence.desktop.windows.playerName
import app.fresence.model.AppCatalog
import app.fresence.model.overlaidApps
import app.fresence.protocol.APP_CATALOG
import kotlin.test.Test
import kotlin.test.assertEquals

class AppNamesTest {
    @Test
    fun `a known window class has its app name`() {
        val names = mapOf(
            "brave-browser" to "Brave",
            "google-chrome" to "Chrome",
            "chromium" to "Chromium",
            "firefox" to "Firefox",
            "org.mozilla.firefox" to "Firefox",
            "telegram-desktop" to "Telegram",
            "org.telegram.desktop" to "Telegram",
            "discord" to "Discord",
            "com.discordapp.Discord" to "Discord",
            "spotify" to "Spotify",
            "com.spotify.Client" to "Spotify",
            "code" to "VS Code",
            "Code" to "VS Code",
            "obsidian" to "Obsidian",
            "kitty" to "Kitty",
            "alacritty" to "Alacritty",
            "org.wezfurlong.wezterm" to "WezTerm",
            "steam" to "Steam",
            "thunar" to "Thunar",
            "nautilus" to "Files",
            "org.gnome.Nautilus" to "Files",
            "vlc" to "VLC",
            "mpv" to "mpv",
            "gimp" to "GIMP",
            "blender" to "Blender",
            "libreoffice" to "LibreOffice",
            "obs" to "OBS",
            "com.obsproject.Studio" to "OBS",
            "slack" to "Slack",
            "com.slack.Slack" to "Slack",
        )

        assertEquals(names, names.mapValues { (windowClass, _) -> appName(windowClass) { null } })
    }

    @Test
    fun `a window class that starts with a known one takes its name, any other is shortened`() {
        val names = mapOf(
            "firefox-developer-edition" to "Firefox",
            "google-chrome-beta" to "Chrome",
            "code-oss" to "VS Code",
            "steam_app_730" to "Steam",
            "libreoffice-writer" to "LibreOffice",
            "Steam_app_1" to "Steam",
            "org.kde.dolphin" to "dolphin",
            "com.example.Vlc" to "Vlc",
        )

        assertEquals(names, names.mapValues { (windowClass, _) -> appName(windowClass) { null } })
    }

    @Test
    fun `the window of one site is named after its browser, never after its host or path`() {
        val names = mapOf(
            "chrome-mail.example.org__inbox.private-Default" to "Chrome",
            "brave-wiki.example.org__team.secret-Profile_1" to "Brave",
            "msedge-example.org__docs.private-Default" to "Edge",
            "vivaldi-example.org__-Default" to "Vivaldi",
            "unlisted-mail.example.org__inbox.private-Default" to "",
        )

        assertEquals(names, names.mapValues { (windowClass, _) -> appName(windowClass) { null } })
    }

    @Test
    fun `the window of one site keeps the name of its desktop entry or of the apps file`() {
        val windowClass = "chrome-mail.example.org__inbox.private-Default"
        val local = """[{"id": "mail", "name": "Mail", "window_classes": ["$windowClass"]}]"""

        assertEquals("Team Mail", appName(windowClass) { "Team Mail" })
        assertEquals("Mail", windowName(windowClass, { null }, AppCatalog(overlaidApps(APP_CATALOG, local))).name)
    }

    @Test
    fun `a windows app id has its app name`() {
        val names = mapOf(
            "chrome" to "Chrome",
            "MSEdge" to "Edge",
            "308046B0AF4A39CB" to "Firefox",
            "Microsoft.ZuneMusic_8wekyb3d8bbwe!Microsoft.ZuneMusic" to "Media Player",
            "Spotify.exe" to "Spotify",
            "SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify" to "Spotify",
            "Vendor.Some.Player_abc!App" to "Player",
        )

        assertEquals(names, names.mapValues { (appId, _) -> playerName(appId) })
    }
}
