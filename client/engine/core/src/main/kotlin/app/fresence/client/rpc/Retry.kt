package app.fresence.client.rpc

import app.fresence.model.ClientError

const val CONFLICT_TRIES = 5

// Runs block again while the server answers ABORTED (mapped to Failed("conflict")), up to CONFLICT_TRIES times.
// block gets the number of the attempt, 0 for the first, and rebuilds its write on the new head when it is not 0.
suspend fun <T> retryConflicts(block: suspend (attempt: Int) -> T): T {
    var attempt = 0
    while (true) {
        try {
            return block(attempt)
        } catch (e: ClientError.Failed) {
            attempt++
            if (e.reason != REASON_CONFLICT || attempt >= CONFLICT_TRIES) throw e
        }
    }
}
