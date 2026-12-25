package app.fresence.ui.rooms

import app.fresence.model.AppModel
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.ui.model.JoinRowItem

fun joinRows(model: AppModel): List<JoinRowItem> = model.pending
    .filter { it.kind == PendingKind.Join }
    .mapNotNull { write ->
        val target = write.target as? PendingTarget.Join ?: return@mapNotNull null
        JoinRowItem(write, target.roomName.value, (write.state as? PendingState.Failed)?.let { joinProblem(it.error) })
    }
    .sortedBy { it.refusal == null }
