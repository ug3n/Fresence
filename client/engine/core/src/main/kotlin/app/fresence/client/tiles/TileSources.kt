package app.fresence.client.tiles

import kotlin.time.Duration

const val MAX_PRINTED_BYTES = 256 * 1024

/** Runs a line the user approved on this device and gives what it printed, at most [MAX_PRINTED_BYTES] of it. */
fun interface TileShell {
    suspend fun run(line: String, timeout: Duration): String
}

/** `message` is for the agent and may quote the output of the source, so it is never logged. */
class TileSourceFailure(message: String) : Exception(message)
