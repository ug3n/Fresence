package app.fresence.card.tile

import kotlin.test.Test
import kotlin.test.assertEquals

class AppKindTest {
    @Test
    fun aKnownAppIsFoundByItsLeadingWords() {
        val kinds = mapOf(
            "Android Studio" to AppKind.CODE,
            "Visual Studio Code - Insiders" to AppKind.CODE,
            "Firefox Developer Edition" to AppKind.WEB,
            "Telegram Desktop" to AppKind.CHAT,
            "Steam" to AppKind.GAME,
            "YouTube Music" to AppKind.MUSIC,
        )
        for ((name, kind) in kinds) assertEquals(kind, appKindOf(name), name)
    }

    @Test
    fun everyBuiltInNameKeepsItsKind() {
        val kinds = mapOf(
            AppKind.CODE to listOf(
                "android studio", "visual studio", "vs code", "vscode", "vscodium", "code", "cursor", "zed", "intellij", "idea", "pycharm", "webstorm",
                "goland", "clion", "rider", "rustrover", "phpstorm", "datagrip", "xcode", "sublime text", "neovim", "nvim", "vim", "emacs", "terminal",
                "windows terminal", "powershell", "konsole", "kitty", "alacritty", "foot", "ghostty", "wezterm", "iterm", "iterm2",
            ),
            AppKind.WEB to listOf(
                "firefox", "google chrome", "chrome", "chromium", "safari", "microsoft edge", "edge", "opera", "vivaldi", "brave", "yandex browser",
                "zen browser", "librewolf", "tor browser", "samsung internet",
            ),
            AppKind.CHAT to listOf(
                "telegram", "ayugram", "discord", "vesktop", "whatsapp", "signal", "slack", "microsoft teams", "teams", "zoom", "skype", "viber",
                "messenger", "messages", "pachca", "mattermost", "thunderbird", "gmail",
            ),
            AppKind.GAME to listOf("steam", "heroic", "lutris", "epic games", "battle net", "gog galaxy", "minecraft", "roblox", "prism launcher"),
            AppKind.MUSIC to listOf(
                "spotify", "youtube music", "yandex music", "apple music", "deezer", "soundcloud", "tidal", "aimp", "foobar2000", "strawberry", "music",
            ),
            AppKind.OTHER to listOf("youtube", "twitch", "kick", "itunes", "vlc", "mpv", "obs", "files", "media player"),
        )
        for ((kind, names) in kinds) for (name in names) assertEquals(kind, appKindOf(name), name)
    }

    @Test
    fun aNameThatOnlyStartsLikeAKnownAppIsUnknown() {
        for (name in listOf("Codenames", "Edgeworth", "Signalis", "My Telegram notes", "Калькулятор")) assertEquals(AppKind.OTHER, appKindOf(name), name)
    }

    @Test
    fun noNameMeansNothingIsOpen() {
        for (name in listOf(null, "", "  ")) assertEquals(AppKind.NONE, appKindOf(name))
    }
}
