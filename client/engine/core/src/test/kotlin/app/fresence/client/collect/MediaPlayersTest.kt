package app.fresence.client.collect

import app.fresence.model.isKnownPlayer
import app.fresence.model.isMediaSite
import app.fresence.model.isVideoSite
import kotlin.test.Test
import kotlin.test.assertEquals

class MediaPlayersTest {
    @Test
    fun `music apps are known by package, app id, exe and mpris name`() {
        val music = listOf("com.spotify.music", "Spotify", "SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify", "ru.yandex.music", "AIMP", "elisa", "rhythmbox")
        val others = listOf(
            "org.telegram.messenger",
            "Telegram.TelegramDesktop",
            "org.videolan.vlc",
            "vlc",
            "mpv",
            "com.mxtech.videoplayer.ad",
            "com.android.chrome",
            "Chrome",
            "chromium.instance4827",
            "org.kde.kdeconnect_tp",
            "com.evil.spotify",
        )

        assertEquals(emptyList(), music.filterNot { isKnownPlayer(it) })
        assertEquals(emptyList(), others.filter { isKnownPlayer(it) })
    }

    @Test
    fun `twitch and kick apps are known players, so they are shared by default`() {
        assertEquals(emptyList(), listOf("tv.twitch.android.app", "com.kick.mobile").filterNot { isKnownPlayer(it) })
    }

    @Test
    fun `media sites match by host and its subdomains`() {
        val sites = listOf(
            "https://www.youtube.com/watch?v=1",
            "music.youtube.com",
            "https://artist.bandcamp.com/album/x",
            "m.soundcloud.com:443",
            "https://music.yandex.ru/album/1",
        )
        val others = listOf(null, "", "pornhub.com", "https://youtube.com.example.org/", "notyoutube.com", "https://yandex.ru/video", "10.0.2.2:18099")

        assertEquals(emptyList(), sites.filterNot(::isMediaSite))
        assertEquals(emptyList(), others.filter(::isMediaSite))
    }

    @Test
    fun `a browser tab on twitch or kick is shared as a video`() {
        val tabs = listOf("https://www.twitch.tv/jonas_runs", "https://kick.com/ilya_plays", "https://www.youtube.com/watch?v=1")

        assertEquals(emptyList(), tabs.filterNot(::isMediaSite))
        assertEquals(emptyList(), tabs.filterNot(::isVideoSite))
        assertEquals(emptyList(), listOf("https://soundcloud.com/x", "https://kick.com.example.org/").filter(::isVideoSite))
    }
}
