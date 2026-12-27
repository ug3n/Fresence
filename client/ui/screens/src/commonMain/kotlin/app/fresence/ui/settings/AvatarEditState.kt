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

data class AvatarEditUiState(
    val open: Boolean = false,
    val preview: AvatarPreview? = null,
    val working: Boolean = false,
    val failures: List<ClientError> = emptyList(),
    val saveFailure: AvatarSaveFailure? = null,
    val pickFailure: AvatarPickFailure? = null,
    val removed: ByteString? = null,
)

class AvatarEditState(private val agent: AvatarEditing) : UiViewModel() {
    private val flow = MutableStateFlow(AvatarEditUiState())
    val uiState: StateFlow<AvatarEditUiState> = flow.asStateFlow()
    var ui: AvatarEditUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }
    private var room: RoomId? = null
    private var picking: Job? = null

    fun start(room: RoomId? = null) {
        if (ui.working) return
        this.room = room
        ui = ui.copy(open = true)
    }

    fun cancel() {
        if (ui.working && picking == null) return
        picking?.cancel()
        picking = null
        ui = ui.copy(open = false, preview = null, working = false, saveFailure = null, pickFailure = null, removed = null)
    }

    fun back() {
        when {
            picking != null -> {
                picking?.cancel()
                picking = null
                ui = ui.copy(working = false)
            }
            ui.preview != null && !ui.working -> ui = ui.copy(preview = null, saveFailure = null)
            else -> cancel()
        }
    }

    fun pick(sources: PhotoSources, source: PhotoSource) {
        if (ui.working || !ui.open) return
        ui = ui.copy(working = true, pickFailure = null)
        val job = work.launch(start = CoroutineStart.LAZY) {
            val result = attempt {
                sources.pick(source)?.let { previewOf(sources, it) }
            }
            val failure = result.exceptionOrNull()?.asClientError()?.let {
                AvatarPickFailure(source, unreadable = (it as? ClientError.Failed)?.reason == PHOTO_UNREADABLE)
            }
            ui = ui.copy(working = false, preview = result.getOrNull(), saveFailure = null, pickFailure = failure)
            picking = null
        }
        picking = job
        job.start()
    }

    fun save(rect: CropRect) {
        val preview = ui.preview ?: return
        if (!ui.open) return
        if (ui.working) return
        write(saving = true, done = { copy(open = false, preview = null, removed = null) }) {
            val crop = rect.copy(referenceSide = maxOf(preview.image.width, preview.image.height))
            val bytes = agent.avatar(preview.path, crop).toByteString()
            agent.setAvatar(room, bytes)
        }
    }

    fun remove() {
        if (!ui.open || ui.working) return
        val photo = agent.model.value.me?.content?.ownAvatar(room)?.takeIf { it.size > 0 }
        ui = ui.copy(removed = photo)
        write(failed = { copy(removed = null) }) { agent.setAvatar(room, ByteString.EMPTY) }
    }

    fun undoRemove() {
        val photo = ui.removed ?: return
        if (ui.working) return
        write(done = { copy(removed = null) }) { agent.setAvatar(room, photo) }
    }

    fun consumed(error: ClientError) {
        ui = ui.copy(failures = ui.failures - error)
    }

    private suspend fun previewOf(sources: PhotoSources, path: String): AvatarPreview {
        val bytes = agent.avatarPreview(path)
        val image = attempt { sources.decode(Buffer().write(bytes)) }.getOrElse { throw ClientError.Failed(PHOTO_UNREADABLE) }
        return AvatarPreview(path, image)
    }

    private fun write(
        saving: Boolean = false,
        done: AvatarEditUiState.() -> AvatarEditUiState = { this },
        failed: AvatarEditUiState.() -> AvatarEditUiState = { this },
        action: suspend () -> Unit,
    ) {
        ui = ui.copy(working = true, saveFailure = null)
        work.launch {
            val failure = attempt(action).exceptionOrNull()?.asClientError()
            val settled = ui.copy(
                working = false,
                failures = if (saving) ui.failures else ui.failures + listOfNotNull(failure),
                saveFailure = if (saving) failure?.let(::avatarSaveFailure) else null,
            )
            ui = if (failure == null) settled.done() else settled.failed()
        }
    }
}
