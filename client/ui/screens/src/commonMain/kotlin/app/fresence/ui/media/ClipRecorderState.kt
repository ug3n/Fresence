package app.fresence.ui.media

import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.viewmodel.UiViewModel
import fresence.local.v1.ViewfinderShape
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

class ClipRecorderState(val recorder: ClipRecorder, viewfinder: Flow<ViewfinderShape> = emptyFlow()) : UiViewModel() {
    val control = ClipControl(recorder.camera, recorder.hints, work)

    // The recorder outlives this state: a take left by an earlier one must not start the next clip.
    init {
        recorder.release()
        work.launch { viewfinder.collect { control.viewfinder = it } }
    }

    override fun onClose() = recorder.release()
}
