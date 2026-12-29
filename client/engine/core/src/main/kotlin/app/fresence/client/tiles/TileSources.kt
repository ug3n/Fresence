package app.fresence.client.tiles

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration

const val MAX_PRINTED_BYTES = 256 * 1024

/** Runs a line the user approved on this device and gives what it printed, at most [MAX_PRINTED_BYTES] of it. */
fun interface TileShell {
    suspend fun run(line: String, timeout: Duration): String
}

/** The data of a named input whose last read failed: what it gave before that, marked. */
internal fun failedInput(last: JsonObject = JsonObject(emptyMap())) = JsonObject(last + ("failed" to JsonPrimitive(true)))

/** `message` is for the agent and may quote the output of the source, so it is never logged. */
class TileSourceFailure(message: String) : Exception(message)
