package app.fresence.ui.settings

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.model.AvatarEditing
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.RoomId
import app.fresence.model.ownAvatar
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString

private const val PHOTO_UNREADABLE = "photo_unreadable"

enum class AvatarSaveFailure { RETRY, TOO_LARGE }

internal fun avatarSaveFailure(error: ClientError): AvatarSaveFailure = when ((error as? ClientError.Limit)?.reason) {
    "avatar_too_large" -> AvatarSaveFailure.TOO_LARGE
    else -> AvatarSaveFailure.RETRY
}

data class AvatarPickFailure(val source: PhotoSource, val unreadable: Boolean)

data class AvatarPreview(val path: String, val image: ImageBitmap)

sealed interface AvatarPhase {
    data object Closed : AvatarPhase

    data class Page(val room: RoomId? = null, val removed: ByteString? = null, val pickFailure: AvatarPickFailure? = null, val writing: Boolean = false) :
        AvatarPhase

    data class Choosing(val from: AvatarOrigin, val job: Job) : AvatarPhase

    data class Crop(val from: AvatarOrigin, val preview: AvatarPreview, val saving: Boolean = false, val failure: AvatarSaveFailure? = null) : AvatarPhase
}

sealed interface AvatarOrigin {
    val room: RoomId?
    val phase: AvatarPhase

    data class Card(override val room: RoomId?) : AvatarOrigin {
        override val phase get() = AvatarPhase.Closed
    }

    data class SourcePage(override val phase: AvatarPhase.Page) : AvatarOrigin {
        override val room get() = phase.room
    }
}

data class AvatarEditUiState(val phase: AvatarPhase = AvatarPhase.Closed, val failures: List<ClientError> = emptyList()) {
    private val page: AvatarPhase.Page? get() = when (phase) {
        AvatarPhase.Closed -> null
        is AvatarPhase.Page -> phase
        is AvatarPhase.Choosing -> phase.from.phase as? AvatarPhase.Page
        is AvatarPhase.Crop -> phase.from.phase as? AvatarPhase.Page
    }
    val open: Boolean get() = phase != AvatarPhase.Closed
    val preview: AvatarPreview? get() = (phase as? AvatarPhase.Crop)?.preview
    val saveFailure: AvatarSaveFailure? get() = (phase as? AvatarPhase.Crop)?.failure
    val pickFailure: AvatarPickFailure? get() = page?.pickFailure
    val removed: ByteString? get() = page?.removed
    val working: Boolean get() = when (phase) {
        AvatarPhase.Closed -> false
        is AvatarPhase.Page -> phase.writing
        is AvatarPhase.Choosing -> true
        is AvatarPhase.Crop -> phase.saving
    }
}

class AvatarEditState(private val agent: AvatarEditing) : UiViewModel() {
    private val flow = MutableStateFlow(AvatarEditUiState())
    val uiState: StateFlow<AvatarEditUiState> = flow.asStateFlow()
    var ui: AvatarEditUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    fun start(room: RoomId? = null) {
        if (!ui.open) enter(AvatarPhase.Page(room))
    }

    fun cancel() {
        val choosing = ui.phase as? AvatarPhase.Choosing
        if (ui.working && choosing == null) return
        choosing?.job?.cancel()
        enter(AvatarPhase.Closed)
    }

    fun back() {
        when (val phase = ui.phase) {
            is AvatarPhase.Choosing -> {
                phase.job.cancel()
                enter(phase.from.phase)
            }
            is AvatarPhase.Crop -> if (!phase.saving) enter(phase.from.phase)
            is AvatarPhase.Page, AvatarPhase.Closed -> cancel()
        }
    }

    fun pick(sources: PhotoSources, source: PhotoSource) {
        val page = idlePage()?.copy(pickFailure = null) ?: return
        choose(sources, source, AvatarOrigin.SourcePage(page))
    }

    /** Opens the picker for the photo the own card shows in [room]: that room's own one, or the account's when it has none. */
    fun replace(room: RoomId?, sources: PhotoSources) {
        val library = sources.sources.firstOrNull { it != PhotoSource.CAMERA } ?: return
        if (!ui.open) choose(sources, library, AvatarOrigin.Card(room?.takeIf { photoOf(it) != null }))
    }

    private fun choose(sources: PhotoSources, source: PhotoSource, from: AvatarOrigin) {
        val job = work.launch(start = CoroutineStart.LAZY) {
            val result = attempt {
                sources.pick(source)?.let { previewOf(sources, it) }
            }
            val failure = result.exceptionOrNull()?.asClientError()
            val preview = result.getOrNull()
            ui = when {
                preview != null -> ui.copy(phase = AvatarPhase.Crop(from, preview))
                failure == null -> ui.copy(phase = from.phase)
                else -> ui.refused(from, source, failure)
            }
        }
        enter(AvatarPhase.Choosing(from, job))
        job.start()
    }

    private fun AvatarEditUiState.refused(from: AvatarOrigin, source: PhotoSource, failure: ClientError) = when (from) {
        is AvatarOrigin.Card -> copy(phase = from.phase, failures = failures + failure)

        is AvatarOrigin.SourcePage -> {
            val unreadable = (failure as? ClientError.Failed)?.reason == PHOTO_UNREADABLE
            copy(phase = from.phase.copy(pickFailure = AvatarPickFailure(source, unreadable)))
        }
    }

    fun save(rect: CropRect) {
        val crop = (ui.phase as? AvatarPhase.Crop)?.takeIf { !it.saving } ?: return
        enter(crop.copy(saving = true, failure = null))
        work.launch {
            val failure = attempt {
                val image = crop.preview.image
                val bytes = agent.avatar(crop.preview.path, rect.copy(referenceSide = maxOf(image.width, image.height))).toByteString()
                agent.setAvatar(crop.from.room, bytes)
            }.exceptionOrNull()?.asClientError()
            enter(if (failure == null) AvatarPhase.Closed else crop.copy(failure = avatarSaveFailure(failure)))
        }
    }

    fun remove() {
        val page = idlePage() ?: return
        val photo = photoOf(page.room)
        write(ByteString.EMPTY, done = page.copy(removed = photo), failed = page.copy(removed = null), shown = page.copy(removed = photo))
    }

    fun undoRemove() {
        val page = idlePage() ?: return
        val photo = page.removed ?: return
        write(photo, done = page.copy(removed = null), failed = page, shown = page)
    }

    fun consumed(error: ClientError) {
        ui = ui.copy(failures = ui.failures - error)
    }

    private suspend fun previewOf(sources: PhotoSources, path: String): AvatarPreview {
        val bytes = agent.avatarPreview(path)
        val image = attempt { sources.decode(Buffer().write(bytes)) }.getOrElse { throw ClientError.Failed(PHOTO_UNREADABLE) }
        return AvatarPreview(path, image)
    }

    private fun enter(phase: AvatarPhase) {
        ui = ui.copy(phase = phase)
    }

    private fun photoOf(room: RoomId?): ByteString? = agent.model.value.me?.content?.ownAvatar(room)?.takeIf { it.size > 0 }

    private fun idlePage() = (ui.phase as? AvatarPhase.Page)?.takeIf { !it.writing }

    private fun write(image: ByteString, done: AvatarPhase.Page, failed: AvatarPhase.Page, shown: AvatarPhase.Page) {
        enter(shown.copy(writing = true))
        work.launch {
            val failure = attempt { agent.setAvatar(shown.room, image) }.exceptionOrNull()?.asClientError()
            ui = if (failure == null) ui.copy(phase = done) else ui.copy(phase = failed, failures = ui.failures + failure)
        }
    }
}
