package app.fresence.ui.media

import app.fresence.model.UploadId

class QuickSend(val upload: UploadId)

// A quick send holds its notification while Undo is offered: friends never hear of a clip taken back in time.
class PostQuickSends internal constructor(publish: () -> Unit, private val notify: (UploadId) -> Unit, private val cancel: (UploadId) -> Unit) {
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
        cancel(undone.upload)
    }

    fun finish(ended: QuickSend? = held) {
        if (ended == null || held !== ended) return
        held = null
        notify(ended.upload)
    }
}
