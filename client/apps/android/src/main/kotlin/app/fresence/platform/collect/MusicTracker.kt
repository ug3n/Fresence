package app.fresence.platform.collect

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import app.fresence.client.collect.HideRules
import app.fresence.client.collect.PlayerCandidate
import app.fresence.client.collect.PlayerPick
import app.fresence.client.collect.SteadyPosition
import app.fresence.model.isKnownPlayer
import app.fresence.model.sharesPlayer
import app.fresence.platform.settings.hasNotificationAccess
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.local.v1.Config
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.time.toJavaDuration
import kotlin.time.toJavaInstant

class MusicTracker(private val context: Context) {
    private val positionClock = PositionClock()
    private val steadyPosition = SteadyPosition()
    private val pick = PlayerPick()

    fun read(config: Config, hidden: HideRules): Media? {
        if (!hasNotificationAccess(context)) return null
        val manager = context.getSystemService(MediaSessionManager::class.java)
        val controllers = manager.getActiveSessions(ComponentName(context, MediaNotificationListenerService::class.java))
        val session = selectSession(controllers.mapNotNull { it.toSession() }, config, hidden, pick) ?: return null
        val media = session.media.copy(position_at = session.positionUpdatedAt?.let(positionClock::wallTimeOf)?.toJavaInstant())
        return steadyPosition.settle(media, session.speed)
    }
}

internal data class PlayerSession(val media: Media, val positionUpdatedAt: Long? = null, val speed: Float = 1f)

internal fun selectSession(sessions: List<PlayerSession>, config: Config, hidden: HideRules, pick: PlayerPick = PlayerPick()): PlayerSession? {
    val visible = sessions.filter { config.sharesPlayer(it.media.player, isKnownPlayer(it.media.player)) && !hidden.hidesMedia(it.media) }
    val candidates = visible.map {
        PlayerCandidate(it.media.player, it.media.playing, config.players.indexOf(it.media.player).takeIf { rank -> rank >= 0 })
    }
    val key = pick.pick(candidates) ?: return null
    return visible.first { it.media.player == key }
}

private val VIDEO_PACKAGES = setOf(
    "com.google.android.youtube",
    "com.vanced.android.youtube",
    "app.revanced.android.youtube",
    "app.rvx.android.youtube",
    "tv.twitch.android.app",
    "com.kick.mobile",
)

private const val SPOTIFY_ART_HTTPS_URI = "com.spotify.music.extra.ART_HTTPS_URI"

private val ART_URI_KEYS = listOf(
    SPOTIFY_ART_HTTPS_URI,
    MediaMetadata.METADATA_KEY_ART_URI,
    MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
    MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
)

private fun MediaMetadata.publicArtUrl(): String? = ART_URI_KEYS
    .mapNotNull { getString(it) }
    .firstOrNull { it.startsWith("https://") }

private const val SPOTIFY_TRACK_URI = "spotify:track:"

private fun MediaMetadata.spotifyTrackUrl(): String? = getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
    ?.takeIf { it.startsWith(SPOTIFY_TRACK_URI) }
    ?.let { "https://open.spotify.com/track/" + it.removePrefix(SPOTIFY_TRACK_URI) }

private fun MediaController.toSession(): PlayerSession? = sessionOf(packageName, metadata, playbackState)

internal fun sessionOf(packageName: String, metadata: MediaMetadata?, state: PlaybackState?): PlayerSession? {
    metadata ?: return null
    val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotEmpty() } ?: return null
    val length = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).takeIf { it > 0 }
    val position = state?.position?.takeIf { it >= 0 }
    val media = Media(
        kind = if (packageName in VIDEO_PACKAGES) MediaKind.MEDIA_KIND_VIDEO else MediaKind.MEDIA_KIND_MUSIC,
        playing = state?.state == PlaybackState.STATE_PLAYING,
        title = title,
        artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
        album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
        art_url = metadata.publicArtUrl().orEmpty(),
        url = metadata.spotifyTrackUrl().orEmpty(),
        player = packageName,
        length = length?.milliseconds?.toJavaDuration(),
        position = position?.milliseconds?.toJavaDuration(),
    )
    return PlayerSession(media, positionUpdatedAt = position?.let { state.lastPositionUpdateTime }, speed = state?.playbackSpeed ?: 1f)
}

// Wall and elapsed clocks tick independently, so converting the same elapsed moment twice can differ
// by a millisecond and defeat the publisher's byte-equal dedup.
internal class PositionClock(private val wallNow: () -> Instant = { Clock.System.now() }, private val elapsedNow: () -> Long = SystemClock::elapsedRealtime) {
    private var lastElapsedMs = -1L
    private var lastWall = Instant.DISTANT_PAST

    @Synchronized
    fun wallTimeOf(elapsedMs: Long): Instant {
        if (elapsedMs != lastElapsedMs) {
            lastElapsedMs = elapsedMs
            lastWall = wallNow() - (elapsedNow() - elapsedMs).milliseconds
        }
        return lastWall
    }
}
