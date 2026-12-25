package app.fresence.client.collect

import app.fresence.client.crypto.wireOf
import app.fresence.client.vectorText
import fresence.content.v1.Game
import fresence.content.v1.GameSession
import fresence.content.v1.HideSettings
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.RecentTrack
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val noon = Instant.parse("2026-10-05T12:00:00Z")

private fun song(title: String) = Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = title, artist = "Artist", player = "player")

private fun game(name: String, id: String = "id") = Game(name = name, id = id, started_at = wireOf(noon))

class HistoryTest {
    private val history = History { ZoneOffset.UTC }

    @Test
    fun historyMatchesTheSharedVectors() {
        fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.contentOrNull.orEmpty()
        fun JsonObject.items(key: String) = get(key)?.jsonArray.orEmpty().map { it.jsonObject }
        fun JsonObject.recent(key: String) = items(key).map {
            RecentTrack(title = it.text("title"), artist = it.text("artist"), ended_at = wireOf(Instant.parse(it.text("ended_at"))))
        }
        fun media(value: JsonObject?) = value?.let {
            Media(
                kind = when (it.text("kind")) {
                    "music" -> MediaKind.MEDIA_KIND_MUSIC
                    "video" -> MediaKind.MEDIA_KIND_VIDEO
                    else -> MediaKind.MEDIA_KIND_UNSPECIFIED
                },
                playing = it["playing"]?.jsonPrimitive?.boolean ?: false,
                title = it.text("title"),
                artist = it.text("artist"),
                recent = it.recent("recent"),
            )
        }
        fun game(value: JsonObject?) = value?.let {
            Game(
                name = it.text("name"),
                started_at = wireOf(Instant.parse(it.text("started_at"))),
                today = it.items("today").map { session ->
                    GameSession(
                        name = session.text("name"),
                        started_at = wireOf(Instant.parse(session.text("started_at"))),
                        ended_at = session.text("ended_at").takeIf(String::isNotEmpty)?.let { at -> wireOf(Instant.parse(at)) },
                    )
                },
            )
        }
        for (case in Json.parseToJsonElement(vectorText("collect_history")).jsonArray.map { it.jsonObject }) {
            val history = History { ZoneOffset.ofTotalSeconds(case.getValue("utc_offset_s").jsonPrimitive.int) }
            for (step in case.items("steps")) {
                val at = Instant.parse(step.text("at"))
                assertEquals(media(step["want_media"]?.jsonObject), history.observeMedia(at, media(step["media"]?.jsonObject)), case.text("name"))
                assertEquals(game(step["want_game"]?.jsonObject), history.observeGame(at, game(step["game"]?.jsonObject)), case.text("name"))
                if (step["media"] == null) assertEquals(step.recent("want_recent"), history.recentToday(at), case.text("name"))
            }
        }
    }

    @Test
    fun aFinishedTrackIsRecentAndTheCurrentOneIsNot() {
        history.observeMedia(noon, song("One"))
        val now = history.observeMedia(noon + 5.minutes, song("Two"))

        assertEquals(listOf("One"), now?.recent?.map { it.title })
        assertEquals(listOf("One"), history.recentToday(noon + 6.minutes).map { it.title })
    }

    @Test
    fun recentTracksKeepThreeNewestAndDropHiddenOnes() {
        for ((i, title) in listOf("A", "B", "C", "D", "E").withIndex()) history.observeMedia(noon + i.minutes, song(title))
        val hidden = hideRulesOf(HideSettings(rules = listOf("C")))

        assertEquals(listOf("D", "C", "B"), history.recentToday(noon + 10.minutes).map { it.title })
        assertEquals(listOf("D", "B"), history.recentToday(noon + 10.minutes, hidden).map { it.title })
    }

    @Test
    fun aTrackPausedForAnHourEndsWhenThePauseStarted() {
        val paused = song("One").copy(playing = false)
        history.observeMedia(noon, song("One"))
        history.observeMedia(noon + 5.minutes, paused)

        assertEquals("One", history.observeMedia(noon + 64.minutes, paused)?.title)
        assertEquals(null, history.observeMedia(noon + 65.minutes, paused))
        assertEquals(listOf(wireOf(noon + 5.minutes)), history.recentToday(noon + 66.minutes).map { it.ended_at })
        assertEquals(null, history.observeMedia(noon + 90.minutes, paused))
        assertEquals(1, history.recentToday(noon + 91.minutes).size)
    }

    @Test
    fun playingAgainAfterALongPauseShowsTheTrackAsPlaying() {
        val paused = song("One").copy(playing = false)
        history.observeMedia(noon, paused)
        history.observeMedia(noon + 2.hours, paused)

        val again = history.observeMedia(noon + 3.hours, song("One"))

        assertEquals("One", again?.title)
        assertEquals(emptyList(), again?.recent)
    }

    @Test
    fun aGameLastingUnderTwoMinutesIsNotASession() {
        history.observeGame(noon, game("Short"))
        val played = history.observeGame(noon + 1.minutes, game("Short"))
        assertTrue(played?.today.orEmpty().isEmpty())

        val longer = history.observeGame(noon + 3.minutes, game("Short"))
        assertEquals(listOf("Short"), longer?.today?.map { it.name })
    }

    @Test
    fun aTrackHiddenAfterwardsLeavesTheRecentListAndComesBackOnceUnhidden() {
        val hidden = hideRulesOf(HideSettings(rules = listOf("secret")))

        history.observeMedia(noon, song("Secret Song"))
        history.observeMedia(noon + 1.minutes, null, hidden)

        assertEquals(emptyList(), history.recentToday(noon + 2.minutes, hidden).map { it.title })
        assertEquals(listOf("Secret Song"), history.recentToday(noon + 2.minutes).map { it.title })
    }

    @Test
    fun aHiddenTrackIsDroppedFromTheRecentListOfThePlayingOne() {
        val hidden = hideRulesOf(HideSettings(rules = listOf("secret")))

        history.observeMedia(noon, song("Secret Song"))
        val next = history.observeMedia(noon + 5.minutes, song("Other"), hidden)

        assertEquals(emptyList(), next?.recent)
    }

    @Test
    fun tracksOfAnAppOrAlbumHiddenAfterwardsLeaveTheRecentList() {
        history.observeMedia(noon, song("Song").copy(player = "com.secret.player", album = "Private Album"))
        history.observeMedia(noon + 3.minutes, null)

        assertEquals(emptyList(), history.recentToday(noon + 4.minutes, hideRulesOf(HideSettings(apps = listOf("com.secret.player")))))
        assertEquals(emptyList(), history.recentToday(noon + 4.minutes, hideRulesOf(HideSettings(rules = listOf("private album")))))
        assertEquals(listOf("Song"), history.recentToday(noon + 4.minutes).map { it.title })
    }

    @Test
    fun aGameHiddenAfterwardsLeavesTodaySessionsByNameOrAppId() {
        history.observeGame(noon, game("Secret Game", id = "com.secret.game"))
        val other = game("Other").copy(started_at = wireOf(noon + 10.minutes))

        val byName = history.observeGame(noon + 10.minutes, other, hideRulesOf(HideSettings(rules = listOf("secret game"))))
        val byApp = history.observeGame(noon + 10.minutes, other, hideRulesOf(HideSettings(apps = listOf("com.secret.game"))))

        assertEquals(emptyList(), byName?.today)
        assertEquals(emptyList(), byApp?.today)
    }

    @Test
    fun incognitoClosesTheOpenSessionAndTheNextOneStartsAfterIt() {
        history.observeGame(noon, game("Long"))
        history.endOpen(noon + 10.minutes)

        val after = history.observeGame(noon + 30.minutes, game("Long"))

        assertEquals(1, after?.today?.size)
        assertEquals(wireOf(noon + 30.minutes), history.observeGame(noon + 40.minutes, game("Long"))?.today?.last()?.started_at)
    }

    @Test
    fun aGameThatComesBackAfterANewerOneDoesNotOverlapItsSession() {
        val newer = game("Newer").copy(started_at = wireOf(noon + 10.minutes))
        history.observeGame(noon, game("Older"))
        history.observeGame(noon + 10.minutes, newer)
        history.observeGame(noon + 20.minutes, game("Older"))

        val today = history.observeGame(noon + 30.minutes, game("Older"))?.today.orEmpty()

        assertEquals(listOf(noon, noon + 10.minutes, noon + 20.minutes).map { wireOf(it) }, today.map { it.started_at })
    }
}
