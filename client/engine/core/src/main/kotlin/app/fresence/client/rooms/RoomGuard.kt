package app.fresence.client.rooms

import app.fresence.client.identity.LeaveGuard
import app.fresence.client.rpc.provesNotStored
import app.fresence.model.ClientError

// A guarded leave also returns for a room that was left earlier or that others took away.
internal class RoomGuard(private val guard: LeaveGuard) : LeaveGuard by guard {
    var mayBeTaken = false
        private set

    override suspend fun leavingRoom(send: suspend (inDoubt: () -> Unit) -> Unit) = guard.leavingRoom { inDoubt ->
        try {
            send {
                mayBeTaken = true
                inDoubt()
            }
            mayBeTaken = true
        } catch (e: ClientError) {
            if (!e.provesNotStored()) mayBeTaken = true
            throw e
        }
    }
}

internal suspend fun RoomGuard?.dropping(joins: suspend () -> Unit, leave: suspend () -> Unit) = try {
    leave()
} finally {
    if (this?.mayBeTaken == true) joins()
}
