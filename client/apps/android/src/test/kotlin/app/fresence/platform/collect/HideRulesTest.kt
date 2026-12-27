package app.fresence.platform.collect

import app.fresence.client.collect.hideRulesOf
import fresence.content.v1.Game
import fresence.content.v1.GameSource
import fresence.content.v1.HideSettings
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.local.v1.Config
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private fun session(player: String, title: String, playing: Boolean = true, artist: String = "", url: String = "") =
    PlayerSession(Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = playing, title = title, artist = artist, url = url, player = player))

private const val CHROME = "com.android.chrome"
private const val SPOTIFY = "com.spotify.music"
private const val YOUTUBE = "com.google.android.youtube"
private const val KDE_CONNECT = "org.kde.kdeconnect_tp"
private const val TELEGRAM = "org.telegram.messenger"
private const val VLC = "org.videolan.vlc"
private const val POCKET_CASTS = "au.com.shiftyjelly.pocketcasts"

private val noRules = HideSettings()

private fun androidGame(name: String, id: String) =
    Game(name = name, source = GameSource.GAME_SOURCE_ANDROID, id = id, started_at = Instant.parse("2026-01-01T00:00:00Z"))

class HideRulesTest {
    @Test
    fun `a hidden session is dropped before a playing one is picked`() {
        val sessions = listOf(session(YOUTUBE, "Some Video - Pornhub.com"), session(SPOTIFY, "Song"))

        val picked = selectSession(sessions, Config(), hideRulesOf(HideSettings(rules = listOf("pornhub"))))

        assertEquals(SPOTIFY, picked?.media?.player)
    }

    @Test
    fun `playback mirrored from a computer by KDE Connect is not ours`() {
        val mirrored = session(KDE_CONNECT, "Song from the computer")

        assertNull(selectSession(listOf(mirrored), Config(), hideRulesOf(noRules)))
        assertEquals(YOUTUBE, selectSession(listOf(mirrored, session(YOUTUBE, "Video")), Config(), hideRulesOf(noRules))?.media?.player)
    }

    @Test
    fun `a telegram voice message gives way to music unless asked for in players`() {
        val sessions = listOf(session(TELEGRAM, "А мира", artist = "Voice message"), session(SPOTIFY, "Song"))

        assertEquals(SPOTIFY, selectSession(sessions, Config(), hideRulesOf(noRules))?.media?.player)
        assertEquals(TELEGRAM, selectSession(sessions, Config(players = listOf(TELEGRAM)), hideRulesOf(noRules))?.media?.player)
    }

    @Test
    fun `a browser or a video player shows only when asked for in players`() {
        for (player in listOf(CHROME, VLC)) {
            val sessions = listOf(session(player, "holiday.mkv"))

            assertNull(selectSession(sessions, Config(), hideRulesOf(noRules)))
            assertEquals(player, selectSession(sessions, Config(players = listOf(player)), hideRulesOf(noRules))?.media?.player)
        }
    }

    @Test
    fun `a hidden preferred player falls through to the next visible one`() {
        val sessions = listOf(session(POCKET_CASTS, "Lecture"), session(SPOTIFY, "Song", artist = "Payroll Band"), session(YOUTUBE, "Video"))

        val picked = selectSession(sessions, Config(players = listOf(SPOTIFY, YOUTUBE)), hideRulesOf(HideSettings(rules = listOf("payroll"))))

        assertEquals(YOUTUBE, picked?.media?.player)
    }

    @Test
    fun `a session is hidden by any of its fields`() {
        val sessions = listOf(session(SPOTIFY, "Song", url = "https://open.spotify.com/track/secret"))

        assertNull(selectSession(sessions, Config(), hideRulesOf(HideSettings(rules = listOf("track/secret")))))
        assertNull(selectSession(sessions, Config(), hideRulesOf(HideSettings(rules = listOf("com.spotify")))))
    }

    @Test
    fun `a hidden session gives way to a visible one`() {
        val sessions = listOf(session(YOUTUBE, "Instagram"), session(SPOTIFY, "Song"))

        val picked = selectSession(sessions, Config(), hideRulesOf(HideSettings(rules = listOf("instagram"))))

        assertEquals(SPOTIFY, picked?.media?.player)
    }

    @Test
    fun `a hidden foreground app and game disappear`() {
        val onScreen = Foreground(app = "Tinder", packageName = "com.tinder", game = androidGame("Tinder Quest", "com.example.quest"))

        val visible = onScreen.visible(hideRulesOf(HideSettings(rules = listOf("com.tinder", "example.quest"))), Config(shown_apps = listOf("com.tinder")))

        assertNull(visible.app)
        assertNull(visible.game)
    }

    @Test
    fun `a chosen app is hidden whatever it calls itself`() {
        val game = androidGame("Totally Normal Game", "com.example.quest")
        val rules = hideRulesOf(HideSettings(apps = listOf("org.telegram.messenger", "com.example.quest", SPOTIFY)))

        val shared = Config(shown_apps = listOf(TELEGRAM))

        assertNull(Foreground(app = "Chats", packageName = TELEGRAM, game = null).visible(rules, shared).app)
        assertNull(Foreground(app = null, packageName = null, game = game).visible(rules, shared).game)
        assertEquals(YOUTUBE, selectSession(listOf(session(SPOTIFY, "Song"), session(YOUTUBE, "Video")), Config(), rules)?.media?.player)
    }

    @Test
    fun `a chosen app matches only its own package`() {
        val rules = hideRulesOf(HideSettings(apps = listOf("com.spotify")))

        assertEquals(SPOTIFY, selectSession(listOf(session(SPOTIFY, "com.spotify")), Config(), rules)?.media?.player)
    }

    @Test
    fun `a shared foreground app stays`() {
        val signal = "org.thoughtcrime.securesms"
        val onScreen = Foreground(app = "Signal", packageName = signal, game = null)

        assertEquals("Signal", onScreen.visible(hideRulesOf(HideSettings(rules = listOf("payroll"))), Config(shown_apps = listOf(signal))).app)
    }

    @Test
    fun `an app the owner did not choose is not shared but a game still is`() {
        val game = androidGame("Chess", "com.example.chess")
        val onScreen = Foreground(app = "Signal", packageName = "org.thoughtcrime.securesms", game = game)

        val visible = onScreen.visible(hideRulesOf(noRules), Config())

        assertNull(visible.app)
        assertEquals(game, visible.game)
    }

    @Test
    fun `a known player switched off is not shared`() {
        val sessions = listOf(session(SPOTIFY, "Song"), session(POCKET_CASTS, "Episode"))

        assertEquals(POCKET_CASTS, selectSession(sessions, Config(players_off = listOf(SPOTIFY)), hideRulesOf(noRules))?.media?.player)
        assertNull(selectSession(sessions, Config(players_off = listOf(SPOTIFY, POCKET_CASTS)), hideRulesOf(noRules)))
    }
}
