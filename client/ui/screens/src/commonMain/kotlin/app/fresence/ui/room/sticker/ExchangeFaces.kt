package app.fresence.ui.room.sticker

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.sticker.ExchangeFace
import app.fresence.model.AppModel
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.MediaPosting
import app.fresence.model.MediaRef
import app.fresence.model.stickerStacks
import app.fresence.ui.onboarding.sample.DecodeDispatchers
import app.fresence.uikit.attempt
import fresence.content.v1.Photo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okio.ByteString
import okio.buffer
import okio.use
import org.jetbrains.compose.resources.decodeToImageBitmap

private data class WantedPhoto(val ref: MediaRef, val onDevice: Boolean)

private data class WantedPhotos(val mine: Boolean, val sender: WantedPhoto?, val friend: WantedPhoto?)

private class Decoded(val id: MediaId, val image: ImageBitmap)

private class Held(val sender: Decoded?, val friend: Decoded?) {
    fun face(mine: Boolean): ExchangeFace {
        val shown = mine || (sender != null && friend != null)
        return ExchangeFace(sender?.image.takeIf { shown }, friend?.image.takeIf { shown }, mine)
    }
}

private fun AppModel.wantedExchangePhotos(): Map<ByteString, WantedPhotos> {
    val viewer = me?.account ?: return emptyMap()
    fun Photo.wanted() = MediaRef(MediaId(media_id), MediaKind.KIND_PHOTO, key).let { WantedPhoto(it, it.id in media.files) }
    return rooms.filter { room -> feed[room.id].orEmpty().any { it.content.note?.exchange != null } }
        .flatMap { stickerStacks(it.id).values }
        .flatMap { it.shown + it.waiting }
        .mapNotNull { stuck ->
            val exchange = stuck.exchange ?: return@mapNotNull null
            val mine = stuck.author == viewer
            val sender = exchange.senderPhoto.takeIf { mine || exchange.opened }
            val friend = exchange.answer?.photo?.takeIf { exchange.opened }
            stuck.sticker.id to WantedPhotos(mine, sender?.wanted(), friend?.wanted())
        }
        .toMap()
}

/** The photos of the standing exchanges by sticker id, as far as this viewer may see them and the device holds them. */
internal fun exchangeFaces(model: Flow<AppModel>, decode: suspend (MediaRef) -> ImageBitmap?): Flow<Map<ByteString, ExchangeFace>> = flow {
    var held = emptyMap<ByteString, Held>()

    // A photo takes a new id when it is sent: the picture drawn until then stays for as long as its successor is on the way.
    suspend fun next(wanted: WantedPhoto?, old: Decoded?): Decoded? = when {
        wanted == null -> null
        !wanted.onDevice || old?.id == wanted.ref.id -> old
        else -> decode(wanted.ref)?.let { Decoded(wanted.ref.id, it) } ?: old
    }

    model.map { it.wantedExchangePhotos() }.distinctUntilChanged().collect { wanted ->
        held = wanted.mapValues { (id, photos) -> Held(next(photos.sender, held[id]?.sender), next(photos.friend, held[id]?.friend)) }
        emit(held.mapValues { (id, photos) -> photos.face(wanted.getValue(id).mine) })
    }
}

internal suspend fun MediaPosting.decodedPhoto(ref: MediaRef): ImageBitmap? = attempt {
    withContext(DecodeDispatchers.decode) { openMedia(ref).source.use { it.buffer().readByteArray() }.decodeToImageBitmap() }
}.getOrNull()
