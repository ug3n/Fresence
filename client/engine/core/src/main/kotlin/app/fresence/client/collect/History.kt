package app.fresence.client.collect

import app.fresence.client.crypto.wireOf
import fresence.content.v1.Element
import fresence.content.v1.Game
import fresence.content.v1.GameSession
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.RecentTrack
import java.time.ZoneId
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

private const val MAX_RECENT_TRACKS = 3
private const val MAX_TODAY_SESSIONS = 12
private val MinGameSession = 2.minutes
private val PauseEndsTrack = 1.hours

private val NoHideRules = HideRules(emptyList())

private fun Media.sameSong(other: Media) = other.title == title && other.artist == artist

private data class EndedTrack(val track: Media, val endedAt: Instant) {
    fun recent() = RecentTrack(title = track.title, artist = track.artist, art_url = track.art_url, ended_at = wireOf(endedAt))
}

private fun List<EndedTrack>.visible(hidden: HideRules) = filterNot { hidden.hidesMedia(it.track) }.map { it.recent() }

private data class PlayedSession(val name: String, val id: String, val startedAt: Instant, val endedAt: Instant? = null) {
    fun lasted(now: Instant) = (endedAt ?: now) - startedAt

    fun session() = GameSession(name = name, started_at = wireOf(startedAt), ended_at = endedAt?.let(::wireOf))
}

// Confined to the collect loop: one pass at a time reads and writes it.
class History(private val zone: () -> ZoneId = ZoneId::systemDefault) {
    private var track: Media? = null
    private var pause: EndedTrack? = null
    private var recent = emptyList<EndedTrack>()
    private var session: PlayedSession? = null
    private var sessions = emptyList<PlayedSession>()
    private var interrupted = false

    fun endOpen(at: Instant) {
        track?.let { recent = (listOf(EndedTrack(it, at)) + recent).take(MAX_RECENT_TRACKS) }
        track = null
        session?.let { sessions = sessions + it.copy(endedAt = at) }
        session = null
        interrupted = true
    }

    fun observeMedia(now: Instant, media: Media?, hidden: HideRules = NoHideRules): Media? {
        val music = media?.takeIf { it.kind == MediaKind.MEDIA_KIND_MUSIC }
        pause = music?.takeUnless { it.playing }?.let { paused -> pause?.takeIf { paused.sameSong(it.track) } ?: EndedTrack(paused, now) }
        val stale = pause?.takeIf { now - it.endedAt >= PauseEndsTrack }
        val next = music.takeIf { stale == null }
        val current = track
        if (current != null && (next == null || !next.sameSong(current))) recent = listOf(EndedTrack(current, stale?.endedAt ?: now)) + recent
        track = next
        if (next != null) recent = recent.filterNot { next.sameSong(it.track) }
        recent = recent.take(MAX_RECENT_TRACKS)
        return when {
            stale != null -> null
            next == null -> media
            else -> next.copy(recent = recent.visible(hidden))
        }
    }

    fun recentToday(now: Instant, hidden: HideRules = NoHideRules): List<RecentTrack> {
        val dayStart = dayStart(now)
        return recent.visible(hidden).filter { it.ended_at?.toKotlinInstant()?.let { at -> at >= dayStart } == true }
    }

    fun observeGame(now: Instant, game: Game?, hidden: HideRules = NoHideRules): Game? {
        val current = session
        if (current != null && (game == null || game.name != current.name)) {
            sessions = sessions + current.copy(endedAt = now)
            session = null
        }
        if (game != null && session == null) session = PlayedSession(game.name, game.id, sessionStart(game, now))
        interrupted = false

        val dayStart = dayStart(now)
        sessions = sessions.filter { (it.endedAt ?: now) >= dayStart }
        val today = (sessions + listOfNotNull(session)).filter { it.lasted(now) >= MinGameSession }
            .filterNot { hidden.hidesGame(it.name, it.id) }.map { it.session() }
        return game?.copy(today = today.takeLast(MAX_TODAY_SESSIONS))
    }

    private fun sessionStart(game: Game, now: Instant): Instant {
        val reported = game.started_at?.toKotlinInstant()
        if (interrupted || reported == null) return now
        val newer = sessions.lastOrNull()?.takeIf { it.startedAt > reported }
        return newer?.endedAt ?: reported
    }

    private fun dayStart(now: Instant): Instant = now.toJavaInstant().atZone(zone()).toLocalDate().atStartOfDay(zone()).toInstant().toKotlinInstant()
}

private class MediaAnswer(val media: Media?)

// No element only for a failed read: a card waits for an element, so "nothing plays" sends one too, with the tracks finished today.
suspend fun History.mediaElement(guard: SourceGuard, now: Instant, hidden: HideRules, read: suspend () -> Media?): Element? {
    val answer = guard.read("media") { MediaAnswer(read()) } ?: return null
    return Element(id = "media", media = observeMedia(now, answer.media, hidden) ?: Media(recent = recentToday(now, hidden)))
}

fun History.gameElement(now: Instant, game: Game?, hidden: HideRules): Element? = observeGame(now, game, hidden)?.let { Element(id = "game", game = it) }
