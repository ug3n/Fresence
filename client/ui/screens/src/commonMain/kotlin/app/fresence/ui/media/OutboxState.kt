package app.fresence.ui.media

import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.MediaKind
import app.fresence.model.ModelSource
import app.fresence.model.SessionState
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.ui.connection.OWN_STORAGE_REASON
import app.fresence.ui.room.UploadRing
import app.fresence.ui.viewmodel.UiViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

sealed interface OutboxPhase {
    data object Waiting : OutboxPhase
    data class Sending(val progress: Float) : OutboxPhase
    data class Failed(val error: ClientError) : OutboxPhase
}

data class OutboxRow(val id: UploadId, val kind: MediaKind, val rooms: List<String>, val phase: OutboxPhase)

data class OutboxUiState(val rows: List<OutboxRow> = emptyList(), val online: Boolean = true) {
    val failed: List<OutboxRow> get() = rows.filter { it.phase is OutboxPhase.Failed }
    val overOwnQuota: Boolean
        get() = rows.any { ((it.phase as? OutboxPhase.Failed)?.error as? ClientError.Limit)?.reason == OWN_STORAGE_REASON }
    val sending: List<OutboxRow> get() = rows.filter { it.phase is OutboxPhase.Sending }
    val waiting: Boolean get() = rows.any { it.phase is OutboxPhase.Waiting }
    val underWay: Boolean get() = sending.isNotEmpty() || online && waiting
    val held: Boolean get() = !online && waiting
    val ringUpload: UploadId? get() = (sending.firstOrNull() ?: rows.firstOrNull { it.phase is OutboxPhase.Waiting })?.id
    val sendingProgress: Float
        get() = sending.map { (it.phase as OutboxPhase.Sending).progress }.takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: 0f
}

// Uploads of the account that the server does not have yet, for the post button's mark and the posts tile badge. Retry
// and cancel are in the connection panel.
class OutboxState(agent: ModelSource) : UiViewModel() {
    private val flow = MutableStateFlow(project(agent.model.value))
    val uiState: StateFlow<OutboxUiState> = flow.asStateFlow()

    internal val ring = UploadRing()

    val ui: OutboxUiState get() = flow.value

    init {
        work.launch { agent.model.map(::project).distinctUntilChanged().collect { flow.value = it } }
    }

    private fun project(model: AppModel): OutboxUiState {
        val rows = model.media.uploads.map { upload ->
            val phase = when (val status = upload.status) {
                UploadStatus.Queued -> OutboxPhase.Waiting
                is UploadStatus.Uploading -> OutboxPhase.Sending(if (status.total > 0) (status.sent.toFloat() / status.total).coerceIn(0f, 1f) else 0f)
                is UploadStatus.Failed -> OutboxPhase.Failed(status.error)
            }
            OutboxRow(upload.id, upload.kind, model.rooms.filter { it.id in upload.rooms }.map { it.name.value }, phase)
        }
        return OutboxUiState(rows, online = model.session is SessionState.Online)
    }
}
