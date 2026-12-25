package app.fresence.service

import android.content.Context
import app.fresence.app
import app.fresence.client.runtime.Logger
import app.fresence.model.AccountEditing
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.SessionState
import fresence.content.v1.Incognito
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

internal enum class IncognitoMode { Hidden, Visible, Unavailable }

private val CORE_WAIT = 8.seconds

internal fun AppModel.incognitoMode(): IncognitoMode {
    val own = me ?: return IncognitoMode.Unavailable
    return when {
        session == SessionState.NoAccount || session is SessionState.Gone || session is SessionState.UpgradeRequired -> IncognitoMode.Unavailable
        own.incognito != null -> IncognitoMode.Hidden
        else -> IncognitoMode.Visible
    }
}

internal suspend fun AccountEditing.toggleIncognito(log: Logger) {
    val settled = withTimeoutOrNull(CORE_WAIT) { model.first { it.session != SessionState.Starting } } ?: return
    val incognito = when (settled.incognitoMode()) {
        IncognitoMode.Hidden -> null
        IncognitoMode.Visible -> Incognito()
        IncognitoMode.Unavailable -> return
    }
    try {
        editAccount(null) { it.copy(incognito = incognito) }
    } catch (e: ClientError) {
        log.warn("incognito_toggle_failed", cause = e)
    }
}

internal suspend fun Context.toggleIncognito() {
    app.running?.core?.toggleIncognito(app.log)
}
