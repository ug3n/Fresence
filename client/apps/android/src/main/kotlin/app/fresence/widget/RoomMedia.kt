package app.fresence.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.glance.GlanceId
import androidx.glance.LocalContext
import androidx.glance.LocalGlanceId
import app.fresence.app
import app.fresence.model.AppModel
import app.fresence.model.MediaItem
import app.fresence.model.MediaRef
import app.fresence.model.RoomId
import app.fresence.uikit.time.ShortSpan
import app.fresence.uikit.time.shortSpan
import fresence.media.v1.Kind
import okio.ByteString
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Instant

internal sealed interface RoomMedia {
    val room: RoomId
    val owner: WidgetMember
    val item: MediaItem
    val thumbhash: ByteString?
    val file: String?
    val id: String get() = item.ref.id.key()
    val expiresAt: Instant get() = item.expiresAt

    data class Shot(
        override val room: RoomId,
        override val owner: WidgetMember,
        override val item: MediaItem,
        override val thumbhash: ByteString?,
        override val file: String?,
    ) : RoomMedia

    data class Video(
        override val room: RoomId,
        override val owner: WidgetMember,
        override val item: MediaItem,
        override val thumbhash: ByteString?,
        override val file: String?,
    ) : RoomMedia
}

internal fun WidgetRoom.liveMedia(model: AppModel, now: Instant): List<RoomMedia> =
    others.mapNotNull { member -> member.takeIf { it.presence !is WidgetPresence.Hidden } }.flatMap { member ->
        model.media.items[id].orEmpty().filter { it.owner == member.account && it.expiresAt > now }
            .sortedWith(compareBy<MediaItem> { it.freshness() }.thenBy { it.ref.id.bytes })
            .map { item -> member.media(id, item, model.thumbhashOf(id, member.account, item.ref.id), model.media.files[item.ref.id]) }
    }
        .groupBy { it.owner.account }.values
        .sortedWith(compareByDescending<List<RoomMedia>> { it.last().freshness }.thenBy { it.last().id })
        .flatten()

private fun WidgetMember.media(room: RoomId, item: MediaItem, thumbhash: ByteString?, file: String?): RoomMedia = when (item.ref.kind) {
    Kind.KIND_CLIP -> RoomMedia.Video(room, this, item, thumbhash, file)
    else -> RoomMedia.Shot(room, this, item, thumbhash, file)
}

private val RoomMedia.freshness: Instant get() = item.freshness()

internal fun List<RoomMedia>.shown(id: String?, seen: Set<String>): RoomMedia? {
    val stored = find { it.id == id }
    return stored?.takeIf { it.id !in seen } ?: firstOrNull { it.id !in seen } ?: stored ?: newest()
}

private fun List<RoomMedia>.newest(): RoomMedia? = maxByOrNull { it.freshness }

internal fun List<RoomMedia>.after(id: String?): RoomMedia? {
    if (isEmpty()) return null
    val index = indexOfFirst { it.id == id }.coerceAtLeast(0)
    return get((index + 1) % size)
}

internal fun List<RoomMedia>.unseenAfter(id: String, seen: Set<String>): List<RoomMedia> {
    val index = indexOfFirst { it.id == id }
    return (drop(index + 1) + take(index)).filter { it.id !in seen && it.id != id }
}

internal fun List<RoomMedia>.afterTap(current: RoomMedia, seen: Set<String>): RoomMedia? = when {
    current.id in seen -> after(current.id)
    else -> unseenAfter(current.id, seen).firstOrNull() ?: newest()
}?.takeIf { it.id != current.id }

internal fun AppModel.photoView(roomKey: String?, now: Instant): List<RoomMedia>? = roomView(roomKey, now)?.liveMedia(this, now)

internal fun List<RoomMedia>.expiryTime(now: Instant): List<ShortSpan> = map { shortSpan(it.expiresAt - now) }

@Composable
internal fun rememberMediaFile(ref: MediaRef?, file: String?): String? {
    val context = LocalContext.current
    return remember(ref, file) { file ?: ref?.let { context.app.widgets.cachedFile(it) } }
}

private val shownPictures = ConcurrentHashMap<GlanceId, String>()

@Composable
internal fun rememberShownPicture(file: String?): String? {
    val widget = LocalGlanceId.current
    val previous = shownPictures[widget]
    SideEffect { if (file != null) shownPictures[widget] = file }
    return file ?: previous?.takeIf { File(it).exists() }
}
