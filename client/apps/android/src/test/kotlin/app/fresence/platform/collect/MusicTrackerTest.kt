package app.fresence.platform.collect

import android.app.Application
import android.media.MediaMetadata
import android.media.session.PlaybackState
import app.fresence.client.collect.PlayerPick
import app.fresence.client.collect.hideRulesOf
import fresence.content.v1.HideSettings
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.local.v1.Config
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.robolectric.annotation.Config as RobolectricConfig

private fun metadata(title: String?) = MediaMetadata.Builder().apply { title?.let { putString(MediaMetadata.METADATA_KEY_TITLE, it) } }.build()

@RunWith(RobolectricTestRunner::class)
@RobolectricConfig(application = Application::class, sdk = [35])
class MusicTrackerTest {
    private val playing = PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build()

    @Test
    fun `sessionWithEmptyTitleIsNotShown`() {
        assertNull(sessionOf("com.spotify.music", metadata(""), playing))
    }

    @Test
    fun `a session without a title is not shown`() {
        assertNull(sessionOf("com.spotify.music", metadata(null), playing))
        assertNull(sessionOf("com.spotify.music", null, playing))
    }

    @Test
    fun `a session with a title is shown`() {
        assertEquals("Song", sessionOf("com.spotify.music", metadata("Song"), playing)?.media?.title)
    }

    @Test
    fun `twitch and kick sessions are video and a stream has no length`() {
        listOf("tv.twitch.android.app", "com.kick.mobile").forEach {
            val media = sessionOf(it, metadata("Stream"), playing)?.media
            assertEquals(MediaKind.MEDIA_KIND_VIDEO, media?.kind)
            assertNull(media?.length)
        }
    }
}

private const val SPOTIFY = "com.spotify.music"
private const val POCKET_CASTS = "au.com.shiftyjelly.pocketcasts"

private fun track(player: String, playing: Boolean) =
    PlayerSession(Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = playing, title = player, player = player))

private fun PlayerPick.select(vararg sessions: PlayerSession, config: Config = Config()) =
    selectSession(sessions.toList(), config, hideRulesOf(HideSettings()), this)?.media?.player

class SelectSessionTest {
    @Test
    fun `a playing player beats a paused preferred one`() {
        val config = Config(players = listOf(SPOTIFY))

        assertEquals(POCKET_CASTS, PlayerPick().select(track(SPOTIFY, playing = false), track(POCKET_CASTS, playing = true), config = config))
    }

    @Test
    fun `nothing playing and nothing shown before shows nothing`() {
        assertNull(PlayerPick().select(track(SPOTIFY, playing = false), track(POCKET_CASTS, playing = false)))
    }

    @Test
    fun `a paused track stays shown until its player closes`() {
        val pick = PlayerPick()
        assertEquals(SPOTIFY, pick.select(track(SPOTIFY, playing = true), track(POCKET_CASTS, playing = false)))

        assertEquals(SPOTIFY, pick.select(track(POCKET_CASTS, playing = false), track(SPOTIFY, playing = false)))
        assertNull(pick.select(track(POCKET_CASTS, playing = false)))
    }

    @Test
    fun `a player buffering between tracks stays over a paused one`() {
        val pick = PlayerPick()
        assertEquals(SPOTIFY, pick.select(track(SPOTIFY, playing = true), track(POCKET_CASTS, playing = false)))

        assertEquals(SPOTIFY, pick.select(track(POCKET_CASTS, playing = false), track(SPOTIFY, playing = false)))
    }

    @Test
    fun `a player without a title between tracks does not hand the tile to a paused one`() {
        val pick = PlayerPick()
        assertEquals(SPOTIFY, pick.select(track(SPOTIFY, playing = true), track(POCKET_CASTS, playing = false)))

        assertNull(pick.select(track(POCKET_CASTS, playing = false)))
        assertEquals(SPOTIFY, pick.select(track(POCKET_CASTS, playing = false), track(SPOTIFY, playing = true)))
    }

    @Test
    fun `of two playing players the one that started last wins and stays until it stops`() {
        val pick = PlayerPick()
        assertEquals(SPOTIFY, pick.select(track(SPOTIFY, playing = true), track(POCKET_CASTS, playing = false)))

        assertEquals(POCKET_CASTS, pick.select(track(SPOTIFY, playing = true), track(POCKET_CASTS, playing = true)))
        assertEquals(POCKET_CASTS, pick.select(track(POCKET_CASTS, playing = true), track(SPOTIFY, playing = true)))
    }
}
