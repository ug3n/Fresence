package app.fresence.ui.media

import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import fresence.local.v1.ViewfinderShape
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

sealed interface ClipEvent {
    data object PermissionDenied : ClipEvent
    data class Failed(val error: app.fresence.model.ClientError) : ClipEvent
}

data class ClipRecorderUiState(val events: List<ClipEvent> = emptyList())

class ClipRecorderState(val recorder: ClipRecorder, viewfinder: Flow<ViewfinderShape> = emptyFlow()) : UiViewModel() {
    val control = ClipControl(recorder.camera, recorder.hints, work)

    private val flow = MutableStateFlow(ClipRecorderUiState())
    val uiState: StateFlow<ClipRecorderUiState> = flow.asStateFlow()

    val events: List<ClipEvent> get() = flow.value.events

    // The recorder outlives this state: a take left by an earlier one must not start the next clip.
    init {
        recorder.release()
        work.launch { viewfinder.collect { control.viewfinder = it } }
    }

    override fun onClose() = recorder.release()

    fun start() {
        work.launch {
            val allowed = recorder.permitted || attempt { recorder.requestPermissions() }.getOrDefault(false)
            if (allowed) control.startLocked() else flow.value = ClipRecorderUiState(events + ClipEvent.PermissionDenied)
        }
    }

    fun consumed(event: ClipEvent) {
        flow.value = ClipRecorderUiState(events - event)
    }
}
