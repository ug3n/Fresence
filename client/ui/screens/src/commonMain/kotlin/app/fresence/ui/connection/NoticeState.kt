package app.fresence.ui.connection

import app.fresence.model.AccountEditing
import app.fresence.model.NoticeId
import app.fresence.model.ServerNoticeView
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class NoticeState(private val agent: AccountEditing) : UiViewModel() {
    val notice: StateFlow<ServerNoticeView?> =
        agent.model.map { it.serverNotice }.stateIn(work, SharingStarted.Eagerly, agent.model.value.serverNotice)

    fun markRead(id: NoticeId) {
        work.launch { attempt { agent.markNoticeRead(id) } }
    }
}
