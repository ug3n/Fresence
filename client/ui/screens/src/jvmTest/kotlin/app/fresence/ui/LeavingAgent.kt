package app.fresence.ui

import app.fresence.model.AccountLeaving
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.GoneReason
import app.fresence.model.REASON_DELETION_CANCELLED
import app.fresence.model.REASON_DELETION_WAITING
import app.fresence.model.SessionState
import fresence.local.v1.Config
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class LeavingAgent(inner: Agent) : Agent by inner {
    override val model = MutableStateFlow(inner.model.value)
    val asked = mutableListOf<String?>()
    private var answer = CompletableDeferred<Unit>()
    private var sentAheadOfModel = false

    override suspend fun editConfig(edit: (Config) -> Config) = model.update { it.copy(config = edit(it.config)) }

    override suspend fun deleteAccountOnceOnline(code: String?) {
        if (model.value.accountLeaving == null) {
            asked += code
            answer = CompletableDeferred()
            moves(AccountLeaving.CHECKING)
        } else if (code != null) {
            throw ClientError.NotAllowed(REASON_DELETION_WAITING)
        }
        answer.await()
    }

    override fun cancelAccountDeletion(): Boolean {
        val step = model.value.accountLeaving
        if (step == null || step == AccountLeaving.SENT || sentAheadOfModel) return false
        ends(ClientError.NotAllowed(REASON_DELETION_CANCELLED))
        return true
    }

    fun moves(to: AccountLeaving) = model.update { it.copy(accountLeaving = to) }

    fun sendsBeforeTheModelSaysSo() {
        sentAheadOfModel = true
    }

    fun ends(error: ClientError) {
        model.update { it.copy(accountLeaving = null) }
        answer.completeExceptionally(error)
    }

    fun deletes() {
        model.update { AppModel.initial(it.config).copy(session = SessionState.Gone(GoneReason.AccountDeletedHere)) }
        answer.complete(Unit)
    }
}
