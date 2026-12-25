package app.fresence.desktop.windows

import app.fresence.client.collect.HideRules
import app.fresence.client.collect.PlayerCandidate
import app.fresence.client.collect.PlayerPick
import app.fresence.desktop.Helper
import app.fresence.desktop.HiddenApps
import app.fresence.desktop.MediaSource
import app.fresence.desktop.containsAnyIgnoreCase
import app.fresence.desktop.linux.positionMs
import app.fresence.model.isKnownPlayer
import app.fresence.model.isMusicOnlyPlayer
import app.fresence.model.smtcAppName
import app.fresence.protocol.HelperMediaSession
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.local.v1.Config
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.toJavaDuration
import kotlin.time.toJavaInstant

private const val PACKAGE_APP_SEPARATOR = '!'

internal class SmtcSource(private val helper: Helper) : MediaSource {
    private val pick = PlayerPick()

    override suspend fun media(config: Config, hidden: HideRules, hiddenApps: HiddenApps): Media? {
        val sessions = helper.mediaSessions()
        return smtcMedia(sessions.sessions.orEmpty(), sessions.current, config, pick, { hidden.hides(*it.toTypedArray()) }, hiddenApps::hidesMedia)
    }

    override fun changes(): Flow<Unit> = helper.mediaChanges
}

internal fun smtcMedia(
    sessions: List<HelperMediaSession>,
    current: HelperMediaSession?,
    config: Config,
    pick: PlayerPick,
    hidesFields: (List<String?>) -> Boolean,
    hidesApp: (String) -> Boolean,
): Media? {
    fun HelperMediaSession.picked() = config.players.any { isPlayer(it) }
    fun HelperMediaSession.sharedByDefault() = music == true || !isMusicOnlyPlayer(appId, playerName(appId))
    fun HelperMediaSession.shown() = if (isKnownPlayer(appId, playerName(appId))) {
        !config.players_off.containsAnyIgnoreCase(appId, playerName(appId)) && (sharedByDefault() || picked())
    } else {
        picked()
    }
    fun HelperMediaSession.hidden() = !shown() || hidesApp(appId) || hidesFields(listOf(appId, playerName(appId), title, artist, album))
    val listed = sessions + listOfNotNull(current)
    val visible = listed.filter { !it.title.isNullOrEmpty() && !it.hidden() }.distinctBy { it.appId }
    val candidates = visible.map { session ->
        PlayerCandidate(session.appId, session.playing, config.players.indexOfFirst(session::isPlayer).takeIf { it >= 0 })
    }
    val key = pick.pick(candidates)
    return visible.firstOrNull { it.appId == key }?.media()
}

private fun HelperMediaSession.isPlayer(want: String) = want.equals(appId, ignoreCase = true) || want.equals(playerName(appId), ignoreCase = true)

private fun HelperMediaSession.media(): Media? {
    val title = title?.takeIf { it.isNotEmpty() } ?: return null
    val start = startMs ?: 0
    val timeline = endMs?.let { it - start }?.takeIf { it > 0 }
    val at = updatedAt?.takeIf { timeline != null }
    return Media(
        kind = if (video == true) MediaKind.MEDIA_KIND_VIDEO else MediaKind.MEDIA_KIND_MUSIC,
        playing = playing,
        title = title,
        player = playerName(appId),
        artist = artist.orEmpty(),
        album = album.orEmpty(),
        length = timeline?.milliseconds?.toJavaDuration(),
        position = timeline?.takeIf { at != null }?.let { ((positionMs ?: 0) - start).coerceIn(0, it).milliseconds.toJavaDuration() },
        position_at = at?.toJavaInstant(),
    )
}

// A packaged app is "Publisher.Name_hash!AppId", where AppId is often just "App"; a desktop app without an explicit id reports its exe.
internal fun playerName(appId: String): String {
    smtcAppName(appId)?.let { return it }
    if (PACKAGE_APP_SEPARATOR in appId) {
        val name = appId.substringBefore(PACKAGE_APP_SEPARATOR).substringBefore('_')
        return name.substring(name.lastIndexOf('.') + 1)
    }
    return exeStem(appId)
}
