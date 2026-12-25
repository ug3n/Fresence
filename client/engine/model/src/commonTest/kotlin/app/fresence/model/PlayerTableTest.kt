package app.fresence.model

import app.fresence.protocol.APP_CATALOG
import app.fresence.protocol.KnownApp
import kotlin.test.Test
import kotlin.test.assertEquals

private val PACKAGES = listOf(
    "com.spotify.music", "com.google.android.youtube", "com.vanced.android.youtube", "app.revanced.android.youtube", "app.rvx.android.youtube",
    "com.google.android.apps.youtube.music", "com.vanced.android.apps.youtube.music", "app.revanced.android.apps.youtube.music",
    "app.rvx.android.apps.youtube.music", "tv.twitch.android.app", "com.kick.mobile", "ru.yandex.music", "com.apple.android.music",
    "deezer.android.app", "com.soundcloud.android", "com.aspiro.tidal", "com.amazon.mp3", "com.pandora.android", "com.bandcamp.android",
    "com.uma.musicvk", "com.zvooq.openplay", "ru.mts.music.android", "au.com.shiftyjelly.pocketcasts", "com.maxmpz.audioplayer",
    "com.aimp.player", "com.foobar2000.foobar2000", "in.krosbits.musicolet", "com.sec.android.app.music", "com.miui.player",
)

private val DESKTOP_IDS = listOf(
    "spotify", "youtube music", "youtube-music", "yandexmusic", "\u044f\u043d\u0434\u0435\u043a\u0441 \u043c\u0443\u0437\u044b\u043a\u0430",
    "yandex-music", "applemusic", "applemusicwin", "itunes", "deezer", "tidal", "tidal-hifi", "aimp", "foobar2000", "musicbee", "winamp",
    "mediamonkey", "dopamine", "cider", "ncspot", "spotifyd", "spotify_player", "strawberry", "rhythmbox", "elisa", "lollypop", "audacious",
    "clementine", "amarok", "deadbeef", "quodlibet", "cmus", "mpd", "cantata", "tauon", "feishin", "supersonic", "g4music", "amberol",
    "gapless", "harmonoid", "spotify.exe", "spotifyab.spotifymusic_zpdnekdrzrea0!spotify",
)

private val VIDEO_SERVICES = listOf("youtube.com", "youtu.be", "twitch.tv", "kick.com")

private val MUSIC_SERVICES = listOf(
    "spotify.com", "music.yandex.ru", "music.yandex.com", "music.apple.com", "deezer.com", "soundcloud.com", "tidal.com", "music.amazon.com",
    "bandcamp.com", "mixcloud.com", "zvuk.com",
)

class PlayerTableTest {
    @Test
    fun everyBuiltInPlayerIsKnown() {
        assertEquals(emptyList(), (PACKAGES + DESKTOP_IDS).filterNot { isKnownPlayer(it) })
        val others = listOf("chrome", "msedge", "308046b0af4a39cb", "firefox", "discord", "vlc", "mpv", "google-chrome", "brave-browser")
        assertEquals(emptyList(), others.filter { isKnownPlayer(it) })
    }

    @Test
    fun everyBuiltInSiteKeepsItsKind() {
        assertEquals(emptyList(), (VIDEO_SERVICES + MUSIC_SERVICES).filterNot(::isMediaSite))
        assertEquals(emptyList(), VIDEO_SERVICES.filterNot(::isVideoSite))
        assertEquals(emptyList(), MUSIC_SERVICES.filter(::isVideoSite))
    }

    @Test
    fun onlySpotifyIsMusicByItsMprisName() {
        assertEquals(emptyList(), listOf("Spotify", "spotifyd", "spotify_player", "spotify.instance12").filterNot(::isMprisMusicPlayer))
        assertEquals(emptyList(), (DESKTOP_IDS.filterNot { it.startsWith("spotify") } + "chromium").filter(::isMprisMusicPlayer))
    }

    @Test
    fun noIdIsInTwoEntries() {
        val columns = listOf<(KnownApp) -> List<String>>(
            { listOf(it.id) },
            { it.android + it.desktop + it.smtc },
            { it.sites },
            { it.windowClasses },
            { if (it.tile == null) emptyList() else it.tileNames.ifEmpty { listOf(it.name.lowercase()) } },
        )

        for (column in columns) assertEquals(emptyList(), APP_CATALOG.flatMap(column).groupBy { it }.filterValues { it.size > 1 }.keys.toList())
    }

    @Test
    fun idsAreLowerCaseAndNotEmpty() {
        val ids = APP_CATALOG.flatMap {
            listOf(it.id) + it.android + it.desktop + it.smtc + it.sites + it.tileNames + listOfNotNull(it.mprisPrefix, it.playerContains)
        }

        assertEquals(emptyList(), ids.filter { it.isBlank() || it != it.lowercase() })
        assertEquals(emptyList(), APP_CATALOG.flatMap { it.windowClasses }.filter { it.isBlank() })
    }

    @Test
    fun everyEntryHasANameAndSomethingThatUsesIt() {
        val bad = APP_CATALOG.filter { app ->
            val playerIds = app.android + app.desktop + app.sites
            val unused = if (app.player == null) app.tile == null && (app.smtc + app.windowClasses).isEmpty() else (playerIds + app.smtc).isEmpty()
            val ignored = app.player == null && (playerIds.isNotEmpty() || app.mprisPrefix != null)
            app.name.isBlank() || unused || ignored || (app.tile == null && app.tileNames.isNotEmpty())
        }

        assertEquals(emptyList(), bad.map { it.id })
    }
}
