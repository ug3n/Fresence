package app.fresence.card.media

import androidx.compose.ui.graphics.Color
import app.fresence.model.appCatalog
import app.fresence.model.toDuration
import app.fresence.uikit.theme.VideoPalette
import fresence.content.v1.Media
import fresence.content.v1.MediaKind

enum class VideoPlatform(val accent: Color, val chip: Color, val onChip: Color) {
    YOUTUBE(VideoPalette.YoutubeAccent, VideoPalette.YoutubeChip, VideoPalette.OnDarkChip),
    TWITCH(VideoPalette.TwitchAccent, VideoPalette.TwitchChip, VideoPalette.OnDarkChip),
    KICK(VideoPalette.KickAccent, VideoPalette.KickAccent, VideoPalette.OnKickChip),
    ;

    internal val app = appCatalog.apps.single { it.id == name.lowercase() }
    val label: String = app.name
}

internal fun videoPlatformOf(player: String, url: String): VideoPlatform? {
    val host = url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore(':').lowercase()
    val platforms = VideoPlatform.entries
    return platforms.firstOrNull { platform -> platform.app.sites.any { host == it || host.endsWith(".$it") } }
        ?: platforms.firstOrNull { player in it.app.android }
        ?: platforms.firstOrNull { platform -> platform.app.playerContains?.let { player.contains(it, ignoreCase = true) } == true }
}

val Media.videoPlatform: VideoPlatform?
    get() = if (kind == MediaKind.MEDIA_KIND_VIDEO) videoPlatformOf(player, url) else null

val Media.fromVideoSite: Boolean get() = videoPlatform != null

val Media.isBareVideo: Boolean get() = fromVideoSite && art == null

val Media.isLive: Boolean
    get() = fromVideoSite && (length?.toDuration()?.isPositive() != true)
