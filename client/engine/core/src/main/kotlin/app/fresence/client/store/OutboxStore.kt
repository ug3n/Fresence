package app.fresence.client.store

import app.fresence.client.runtime.CoreEnv
import app.fresence.model.ClientError
import app.fresence.protocol.decodeUntrusted
import fresence.local.v1.Outbox
import fresence.local.v1.Refusal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okio.ByteString
import java.io.IOException

// outbox.pb: the person's writes the server does not have yet. An edit is on disk before it is published, so the
// state never shows what a kill could lose; a failed write throws and publishes nothing.
class OutboxStore(private val env: CoreEnv, private val file: FileStateStore) {
    private val disk = StoreDisk(env)
    private val mutableState = MutableStateFlow(load())

    val state: StateFlow<Outbox> = mutableState.asStateFlow()

    private val departed = MutableStateFlow(emptyMap<ByteString, Int>())

    val departures: Map<ByteString, Int> get() = departed.value

    suspend fun depart(room: ByteString, transform: (Outbox) -> Outbox): Outbox = edit { box ->
        departed.update { it + (room to it.getOrElse(room) { 0 } + 1) }
        transform(box)
    }

    // The block never suspends on the one disk thread, so edits run one after another on the latest written state.
    suspend fun edit(transform: (Outbox) -> Outbox): Outbox = disk.write {
        val current = mutableState.value
        val next = transform(current)
        if (next != current) {
            try {
                file.save(Outbox.ADAPTER.encode(next))
            } catch (e: IOException) {
                env.log.error("store_outbox_write_failed", cause = e)
                throw ClientError.Failed("outbox_write_failed")
            }
            mutableState.value = next
        }
        next
    }

    suspend fun close() = disk.close()

    private fun load(): Outbox {
        val bytes = file.load() ?: return Outbox()
        return try {
            Outbox.ADAPTER.decodeUntrusted(bytes)
        } catch (e: IOException) {
            env.log.error("store_outbox_unreadable", cause = e)
            file.setAside()
            Outbox()
        }
    }
}

internal fun refusalOf(e: ClientError): Refusal = when (e) {
    is ClientError.NotFound -> Refusal("not_found", e.reason)
    is ClientError.NotAllowed -> Refusal("not_allowed", e.reason)
    is ClientError.InvalidCode -> Refusal("invalid_code", e.reason)
    is ClientError.Limit -> Refusal("limit", e.reason)
    is ClientError.Failed -> Refusal("failed", e.reason)
    else -> Refusal("failed", e::class.simpleName.orEmpty())
}

internal fun errorOf(refusal: Refusal): ClientError = when (refusal.kind) {
    "not_found" -> ClientError.NotFound(refusal.reason)
    "not_allowed" -> ClientError.NotAllowed(refusal.reason)
    "invalid_code" -> ClientError.InvalidCode(refusal.reason)
    "limit" -> ClientError.Limit(refusal.reason, null)
    else -> ClientError.Failed(refusal.reason)
}
