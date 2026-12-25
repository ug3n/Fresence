package app.fresence.card.media

import app.fresence.model.toWire
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private fun video(player: String = "", url: String = "", kind: MediaKind = MediaKind.MEDIA_KIND_VIDEO, lengthS: Int? = null) =
    Media(kind = kind, playing = true, title = "Clip", player = player, url = url, length = lengthS?.seconds?.toWire())

class VideoPlatformTest {
    @Test
    fun `desktop platform comes from the url host`() {
        val browser = "plasma-browser-integration"
        assertEquals(VideoPlatform.YOUTUBE, video(browser, "https://www.youtube.com/watch?v=9-2CSJC114k").videoPlatform)
        assertEquals(VideoPlatform.YOUTUBE, video("firefox", "https://youtu.be/9-2CSJC114k").videoPlatform)
        assertEquals(VideoPlatform.TWITCH, video(browser, "https://www.twitch.tv/jonas_runs").videoPlatform)
        assertEquals(VideoPlatform.KICK, video(browser, "https://kick.com/xqc").videoPlatform)
    }

    @Test
    fun `a site name in the path or query is not the platform`() {
        assertNull(video("firefox", "https://example.org/kick.com/twitch.tv").videoPlatform)
        assertNull(video("firefox", "https://notkick.com/x").videoPlatform)
    }

    @Test
    fun `android platform comes from the package`() {
        assertEquals(VideoPlatform.YOUTUBE, video("com.google.android.youtube").videoPlatform)
        assertEquals(VideoPlatform.TWITCH, video("tv.twitch.android.app").videoPlatform)
        assertEquals(VideoPlatform.KICK, video("com.kick.mobile").videoPlatform)
    }

    @Test
    fun `every built-in host, package and youtube build has its platform`() {
        val byUrl = mapOf(
            "https://youtube.com/x" to VideoPlatform.YOUTUBE,
            "https://music.youtube.com:443/x" to VideoPlatform.YOUTUBE,
            "https://youtu.be?v=1" to VideoPlatform.YOUTUBE,
            "https://m.twitch.tv/x" to VideoPlatform.TWITCH,
            "https://www.kick.com/x" to VideoPlatform.KICK,
            "youtube.com/x" to null,
        )
        assertEquals(byUrl, byUrl.mapValues { (url, _) -> video("firefox", url).videoPlatform })
        val byPlayer = mapOf(
            "com.google.android.youtube" to VideoPlatform.YOUTUBE,
            "com.vanced.android.youtube" to VideoPlatform.YOUTUBE,
            "app.revanced.android.youtube" to VideoPlatform.YOUTUBE,
            "app.rvx.android.youtube" to VideoPlatform.YOUTUBE,
            "com.google.android.apps.youtube.music" to VideoPlatform.YOUTUBE,
            "org.example.MyYouTubeClient" to VideoPlatform.YOUTUBE,
            "tv.twitch.android.app" to VideoPlatform.TWITCH,
            "com.kick.mobile" to VideoPlatform.KICK,
            "com.spotify.music" to null,
        )
        assertEquals(byPlayer, byPlayer.mapValues { (player, _) -> video(player).videoPlatform })
    }

    @Test
    fun `music and local files have no video platform`() {
        assertNull(video("com.google.android.apps.youtube.music", kind = MediaKind.MEDIA_KIND_MUSIC).videoPlatform)
        assertNull(video("mpv", "file:///home/x/movie.mp4").videoPlatform)
    }

    @Test
    fun `a video site video is bare until it has a thumbnail`() {
        assertTrue(video("com.kick.mobile").isBareVideo)
        assertFalse(video("com.kick.mobile").copy(art_url = "https://img/x.jpg").isBareVideo)
        assertFalse(video("mpv", "file:///a.mp4").isBareVideo)
    }

    @Test
    fun `a video without a length is live and one with a length is not`() {
        assertTrue(video("com.kick.mobile").isLive)
        assertFalse(video("com.kick.mobile", lengthS = 38_400).isLive)
        assertFalse(video("mpv", "file:///a.mp4").isLive)
    }
}
