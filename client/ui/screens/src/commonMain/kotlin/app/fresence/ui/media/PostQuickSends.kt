package app.fresence.ui.media

import app.fresence.model.ClientError
import app.fresence.model.MediaPosting
import app.fresence.model.UploadId
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class QuickSend(val upload: UploadId)

// A quick send holds its notification while Undo is offered: friends never hear of a clip taken back in time.
class PostQuickSends internal constructor(
    publish: () -> Unit,
    private val work: CoroutineScope,
    private val agent: MediaPosting,
    private val failed: (ClientError) -> Unit,
) {
    private var held by Published<QuickSend?>(null, publish)
    private var offersUndo = false

    val undoable: QuickSend? get() = held

    internal fun start(upload: UploadId) {
        finish()
        if (offersUndo) held = QuickSend(upload) else notify(upload)
    }

    fun offerUndo(offered: Boolean) {
        offersUndo = offered
        if (!offered) finish()
    }

    fun undo(undone: QuickSend) {
        if (held !== undone) return
        held = null
        settle { attempt { agent.takeBackUpload(undone.upload) }.onFailure { failed(it.asClientError()) } }
    }

    fun finish(ended: QuickSend? = held) {
        if (ended == null || held !== ended) return
        held = null
        notify(ended.upload)
    }

    private fun notify(upload: UploadId) = settle { attempt { agent.notifyUpload(upload) } }

    // Both answers outlive the screen that offered Undo, so a closing scope must not drop them.
    private fun settle(answer: suspend () -> Unit) {
        work.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { answer() } }
    }
}
