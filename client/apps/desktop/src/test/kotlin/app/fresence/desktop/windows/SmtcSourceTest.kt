package app.fresence.desktop.windows

import app.fresence.client.collect.PlayerPick
import app.fresence.client.readVectors
import app.fresence.desktop.MediaVector
import app.fresence.desktop.forVector
import app.fresence.desktop.linux.playerNames
import app.fresence.protocol.HelperMediaSession
import fresence.local.v1.Config
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals

@Serializable
private class SmtcVectors(val selection: List<SmtcSelectionVector>, @SerialName("player_names") val playerNames: List<SmtcPlayerNameVector>)

@Serializable
private class SmtcSelectionVector(
    val name: String,
    val players: List<String> = emptyList(),
    @SerialName("hidden_fields") val hiddenFields: List<String> = emptyList(),
    @SerialName("hidden_apps") val hiddenApps: List<String> = emptyList(),
    val sessions: List<HelperMediaSession> = emptyList(),
    val current: HelperMediaSession? = null,
    val media: MediaVector? = null,
)

@Serializable
private class SmtcPlayerNameVector(@SerialName("app_id") val appId: String, val name: String)

class SmtcSourceTest {
    private val vectors = readVectors<SmtcVectors>("collect_smtc")

    @Test
    fun `selection matches the go vectors`() {
        val differing = vectors.selection.filter { v ->
            val hidesFields = { fields: List<String?> -> fields.any { it in v.hiddenFields } }
            smtcMedia(v.sessions, v.current, Config(players = v.players), PlayerPick(), hidesFields, { it in v.hiddenApps }) != v.media?.forVector()
        }

        assertEquals(emptyList(), differing.map { it.name }, "vectors where the Kotlin port disagrees with Go")
    }

    private fun collect(
        pick: PlayerPick,
        sessions: List<HelperMediaSession>,
        current: HelperMediaSession? = null,
        players: List<String> = emptyList(),
        playersOff: List<String> = emptyList(),
    ) = smtcMedia(sessions, current, Config(players = players, players_off = playersOff), pick, { false }, { false })

    @Test
    fun `a known player turned off in players_off is not shown`() {
        val spotify = HelperMediaSession(appId = "Spotify.exe", playing = true, title = "Song")
        val aimp = HelperMediaSession(appId = "AIMP.exe", playing = true, title = "Stream")

        assertEquals("Spotify", collect(PlayerPick(), listOf(spotify, aimp), players = listOf("spotify"))?.player)
        assertEquals("AIMP", collect(PlayerPick(), listOf(spotify, aimp), players = listOf("spotify"), playersOff = listOf("spotify.exe"))?.player)
        assertEquals(null, collect(PlayerPick(), listOf(spotify), playersOff = listOf("Spotify")))
    }

    @Test
    fun `a telegram voice message gives way to music unless asked for in players`() {
        val voice = HelperMediaSession(appId = "Telegram.TelegramDesktop", playing = true, title = "А мира", artist = "Video message")
        val spotify = HelperMediaSession(appId = "Spotify.exe", playing = true, title = "Song")

        fun pick(players: List<String>) = collect(PlayerPick(), listOf(voice, spotify), players = players)?.player

        assertEquals("Spotify", pick(emptyList()))
        assertEquals(null, collect(PlayerPick(), listOf(voice), voice, emptyList()))
        assertEquals("Telegram.TelegramDesktop", pick(listOf("Telegram.TelegramDesktop")))
    }

    @Test
    fun `two playing sessions keep the first choice across collects`() {
        val pick = PlayerPick()
        val spotify = HelperMediaSession(appId = "Spotify.exe", playing = true, title = "Song")
        val aimp = HelperMediaSession(appId = "AIMP.exe", playing = true, title = "Stream")

        val chosen = listOf(listOf(spotify, aimp), listOf(aimp, spotify), listOf(spotify, aimp)).map { collect(pick, it)?.player }

        assertEquals(listOf("AIMP", "AIMP", "AIMP"), chosen)
    }

    @Test
    fun `a session that started last wins over one that played before`() {
        val pick = PlayerPick()
        val spotify = HelperMediaSession(appId = "Spotify.exe", playing = true, title = "Song")
        val aimp = HelperMediaSession(appId = "AIMP.exe", playing = true, title = "Stream")
        collect(pick, listOf(aimp))

        assertEquals("Spotify", collect(pick, listOf(aimp, spotify))?.player)
        assertEquals("Spotify", collect(pick, listOf(spotify, aimp))?.player)
    }

    @Test
    fun `a playing session beats a paused preferred one`() {
        val spotify = HelperMediaSession(appId = "Spotify.exe", playing = false, title = "Song")
        val aimp = HelperMediaSession(appId = "AIMP.exe", playing = true, title = "Stream")

        assertEquals("AIMP", collect(PlayerPick(), listOf(aimp), spotify, listOf("spotify"))?.player)
    }

    @Test
    fun `a paused session stays shown until its player closes`() {
        val pick = PlayerPick()
        val playing = HelperMediaSession(appId = "Spotify.exe", playing = true, title = "Song")
        val paused = playing.copy(playing = false)

        assertEquals(true, collect(pick, listOf(playing))?.playing)
        assertEquals(false, collect(pick, emptyList(), paused)?.playing)
        assertEquals("Song", collect(pick, emptyList(), paused)?.title)
        assertEquals(null, collect(pick, emptyList(), null))
        assertEquals(null, collect(pick, emptyList(), paused))
    }

    @Test
    fun `a paused player that is not the os-current session stays shown`() {
        val pick = PlayerPick()
        val spotify = HelperMediaSession(appId = "Spotify.exe", playing = true, title = "Song")
        val aimp = HelperMediaSession(appId = "AIMP.exe", playing = false, title = "Stream")

        assertEquals("Spotify", collect(pick, listOf(spotify, aimp), spotify)?.player)
        assertEquals("Spotify", collect(pick, listOf(spotify.copy(playing = false), aimp), aimp)?.player)
    }

    @Test
    fun `nothing is shown for a paused session when nothing was shown before`() {
        val paused = HelperMediaSession(appId = "Spotify.exe", playing = false, title = "Song")

        assertEquals(null, collect(PlayerPick(), emptyList(), paused))
    }

    private val mediaPlayer = "Microsoft.ZuneMusic_8wekyb3d8bbwe!Microsoft.ZuneMusic"

    @Test
    fun `a track in media player is shared without picking the player`() {
        val track = HelperMediaSession(appId = mediaPlayer, playing = true, title = "Song", music = true)

        assertEquals("Song", collect(PlayerPick(), listOf(track), track)?.title)
    }

    @Test
    fun `a media player session that does not report music keeps its file name private`() {
        val video = HelperMediaSession(appId = mediaPlayer, playing = true, title = "holiday.mp4", video = true)
        val untyped = HelperMediaSession(appId = mediaPlayer, playing = true, title = "scan.png")

        assertEquals(null, collect(PlayerPick(), listOf(video), video))
        assertEquals(null, collect(PlayerPick(), listOf(untyped), untyped))
    }

    @Test
    fun `a switch from music to video in media player takes the track off`() {
        val pick = PlayerPick()
        val track = HelperMediaSession(appId = mediaPlayer, playing = true, title = "Song", music = true)
        val video = HelperMediaSession(appId = mediaPlayer, playing = true, title = "holiday.mp4", video = true)

        assertEquals("Song", collect(pick, listOf(track), track)?.title)
        assertEquals(null, collect(pick, listOf(video), video))
        assertEquals(null, collect(pick, listOf(video.copy(playing = false)), video.copy(playing = false)))
    }

    @Test
    fun `media player picked in players shares its video`() {
        val video = HelperMediaSession(appId = mediaPlayer, playing = true, title = "holiday.mp4", video = true)

        for (picked in listOf(mediaPlayer, "Media Player")) {
            assertEquals("holiday.mp4", collect(PlayerPick(), listOf(video), video, listOf(picked))?.title)
        }
    }

    @Test
    fun `player names match the go vectors`() {
        val differing = vectors.playerNames.filter { playerName(it.appId) != it.name }

        assertEquals(emptyList(), differing.map { it.appId })
    }
}
