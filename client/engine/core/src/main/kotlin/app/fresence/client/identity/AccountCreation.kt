package app.fresence.client.identity

import app.fresence.model.DeviceId
import fresence.content.v1.Layout
import kotlinx.coroutines.flow.MutableStateFlow

// Creating an account is several server and disk steps and a kill can end it after any of them, so keys.pb calls the
// account unfinished until the last one, and a connection goes through what is left.
internal class AccountCreation(
    private val identity: Identity,
    private val accountData: AccountData,
    private val starterLayout: suspend (DeviceId) -> Layout?,
    private val listDevice: suspend () -> Unit,
) {
    private val running = MutableStateFlow(false)

    suspend fun create(name: String) {
        running.value = true
        try {
            identity.createAccount(name)
            complete()
        } finally {
            running.value = false
        }
    }

    // True when something was left to do. It stays out while create runs: the account is Ready before create is done.
    suspend fun resume(): Boolean {
        if (identity.unfinishedSetup == null || identity.state.value !is IdentityState.Ready) return false
        if (!running.compareAndSet(expect = false, update = true)) return false
        try {
            identity.finishSetup()
            identity.connect()
            complete()
        } finally {
            running.value = false
        }
        return true
    }

    private suspend fun complete() {
        val setup = identity.unfinishedSetup ?: return
        accountData.nameAccount(setup.name, starterLayout(identity.state.value.requireReady().device))
        listDevice()
        identity.setupDone()
    }
}
