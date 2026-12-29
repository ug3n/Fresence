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

private data class WantedPhotos(val mine: Boolean, val asked: Boolean, val sender: WantedPhoto?, val friend: WantedPhoto?)

private class Decoded(val id: MediaId, val image: ImageBitmap)

private class Held(val sender: Decoded?, val friend: Decoded?) {
    fun face(mine: Boolean, asked: Boolean): ExchangeFace {
        val both = sender != null && friend != null
        return ExchangeFace(sender?.image.takeIf { mine || both }, friend?.image.takeIf { mine || asked || both }, mine, asked)
    }
}

private fun AppModel.wantedExchangePhotos(): Map<ByteString, WantedPhotos> {
    val viewer = me?.account ?: return emptyMap()
    fun Photo.wanted() = MediaRef(MediaId(media_id), MediaKind.KIND_PHOTO, key).let { WantedPhoto(it, it.id in media.files) }
    return rooms.filter { room -> feed[room.id].orEmpty().any { it.content.note?.exchange != null } }
        .flatMap { stickerStacks(it.id).entries }
        .flatMap { (owner, stack) -> (stack.shown + stack.waiting).map { (owner == viewer) to it } }
        .mapNotNull { (asked, stuck) ->
            val exchange = stuck.exchange ?: return@mapNotNull null
            val mine = stuck.author == viewer
            val sender = exchange.senderPhoto.takeIf { mine || exchange.opened }
            val friend = exchange.answer?.photo?.takeIf { asked || exchange.opened }
            stuck.sticker.id to WantedPhotos(mine, asked, sender?.wanted(), friend?.wanted())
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
        emit(held.mapValues { (id, photos) -> wanted.getValue(id).let { photos.face(it.mine, it.asked) } })
    }
}

internal suspend fun MediaPosting.decodedPhoto(ref: MediaRef, decode: ((ByteArray) -> ImageBitmap?)?): ImageBitmap? = attempt {
    withContext(DecodeDispatchers.decode) {
        val bytes = openMedia(ref).source.use { it.buffer().readByteArray() }
        if (decode != null) decode(bytes) else bytes.decodeToImageBitmap()
    }
}.getOrNull()
