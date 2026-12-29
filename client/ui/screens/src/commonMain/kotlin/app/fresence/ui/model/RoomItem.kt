package app.fresence.ui.model

import androidx.compose.runtime.Composable
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.home_default_room
import org.jetbrains.compose.resources.stringResource

data class RoomItem(
    val id: RoomId,
    val name: String,
    val joining: Boolean,
    val updateNeeded: Boolean,
    val canInvite: Boolean = false,
    val alone: Boolean = false,
    val muted: Boolean = false,
    val broken: Boolean = false,
)

enum class JoinProblem { InvalidLink, Gone, Banned, OtherServer, UpdateNeeded, InviteFull, Offline, Failed }

// A join asked for offline. refusal is set once the server turned the invite down; the row stays until it is cancelled.
data class JoinRowItem(val write: PendingWrite, val roomName: String, val refusal: JoinProblem?)

// ready: the room takes a post, false while it waits for its keys or for an update.
data class RoomChoice(val id: RoomId, val name: String, val ready: Boolean)

// With one room there is nothing to choose between and no name to tell.
val List<RoomChoice>.offersChoice: Boolean get() = size > 1

@Composable
fun roomLabel(name: String): String = name.ifBlank { stringResource(Res.string.home_default_room) }
