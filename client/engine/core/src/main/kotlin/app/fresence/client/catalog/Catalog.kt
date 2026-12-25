package app.fresence.client.catalog

import app.fresence.client.crypto.CryptoException
import app.fresence.client.crypto.PackBox
import app.fresence.client.rpc.isIoOutcome
import app.fresence.client.rpc.mapErrors
import app.fresence.client.rpc.traced
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.CatalogState
import app.fresence.model.ClientError
import app.fresence.model.FeedbackReport
import app.fresence.model.SessionState
import app.fresence.model.Updater
import app.fresence.protocol.decodeUntrusted
import fresence.catalog.v1.GetPackRequest
import fresence.catalog.v1.PackServiceClient
import fresence.content.v1.Pack
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.IOException

// Packs, feedback status and the self-update that follows UpgradeRequired.
// feedbackIds are the report ids kept in the account content; updater is null on Play builds and in the demo.
class Catalog(
    private val env: CoreEnv,
    private val packs: PackServiceClient,
    http: OkHttpClient,
    origin: String,
    private val feedbackIds: FeedbackIds,
    private val updater: Updater?,
    private val automaticUpdates: () -> Boolean = { true },
) {
    private val mutableState = MutableStateFlow(CatalogState())
    private val updating = MutableStateFlow<Job?>(null)
    private val feedbackReports = FeedbackReports(http, origin, env.log)

    val state: StateFlow<CatalogState> = mutableState.asStateFlow()

    fun follow(sessions: Flow<SessionState>) {
        env.scope.launch(env.dispatchers.default) {
            sessions.distinctUntilChanged().collect { session ->
                if (session is SessionState.UpgradeRequired) onUpgradeRequired(session.minVersion)
            }
        }
    }

    suspend fun openPack(code: String): Pack {
        val box = try {
            PackBox.of(code)
        } catch (e: CryptoException) {
            throw ClientError.InvalidCode("pack_code")
        }
        val sealed = traced { mapErrors(env.log) { packs.GetPack().execute(GetPackRequest(pack_id = box.id)).ciphertext } }
        return try {
            Pack.ADAPTER.decodeUntrusted(box.open(sealed.toByteArray()))
        } catch (e: CryptoException) {
            throw ClientError.InvalidCode("pack_undecryptable")
        } catch (e: IOException) {
            throw ClientError.InvalidCode("pack_malformed")
        }
    }

    suspend fun feedback(): List<FeedbackReport> = upgradeAware { mapErrors(env.log) { feedbackReports.fetch(feedbackIds.reported()) } }

    fun onUpgradeRequired(minVersion: String) {
        mutableState.update { it.copy(updateOffer = minVersion) }
        val updater = updater?.takeIf { automaticUpdates() } ?: return
        val mine = env.scope.launch(env.dispatchers.default, start = CoroutineStart.LAZY) { runUpdate(updater) }
        val current = updating.updateAndGet { if (it != null && !it.isCompleted) it else mine }
        if (current === mine) mine.start() else mine.cancel()
    }

    fun close() {
        updating.value?.cancel()
    }

    private suspend fun runUpdate(updater: Updater) {
        catchNonCancel(::updateFailed) {
            env.log.info("catalog_update_started", "version" to updater.update())
        }
    }

    private fun updateFailed(e: Exception) {
        if (e.isIoOutcome()) env.log.warn("catalog_update_failed", cause = e) else env.log.error("catalog_update_failed", cause = e)
    }

    private suspend fun <T> upgradeAware(block: suspend () -> T): T = try {
        block()
    } catch (e: ClientError.UpgradeRequired) {
        onUpgradeRequired(e.minVersion)
        throw e
    }
}
