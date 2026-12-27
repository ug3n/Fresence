package app.fresence.model.shell

import app.fresence.model.scene.TileAgentProgram
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Instant

/** A desktop shell the app has ready files for. */
data class DesktopShell(val name: String, val author: String?, val find: List<ShellPlace> = emptyList())

/** One step to the widgets of a connected shell: `text` by language, `picture` a file on this computer. */
data class ShellPlace(val text: Map<String, String>, val picture: String?)

/** `known` is null for a shell with no ready files. */
sealed interface ShellLink {
    data object Looking : ShellLink

    /** `folder` is false when the app cannot tell where the shell lives: then only the prompt is offered. */
    data class Ready(val known: DesktopShell?, val folder: Boolean, val failed: ShellFailure? = null) : ShellLink

    /** `agent` is the name of the program. */
    data class Connecting(val known: DesktopShell?, val agent: String, val startedAt: Instant) : ShellLink

    /** `byHand` is a shell connected by an agent the app did not start, so there is no saved difference to take out. */
    data class Connected(val known: DesktopShell?, val opensList: Boolean, val byHand: Boolean) : ShellLink
}

/** `NOT_RESTORED` is a run whose files could not all be put back. */
enum class ShellFailure { AGENT_LEFT, OUT_OF_TIME, NOT_RESTORED }

sealed interface ShellRemoval {
    data object Done : ShellRemoval

    /**
     * Only an agent can take it out, with `prompt`: the user edited the same lines of `files` since, or the shell was
     * connected by hand and `files` is empty. Nothing was removed, half of it would break the shell.
     */
    data class NeedsAgent(val files: List<String>, val prompt: String) : ShellRemoval

    data object Failed : ShellRemoval
}

/** Connects the tiles to the desktop shell of this computer through an agent that writes only the shell's folder. */
interface ShellHost {
    val link: StateFlow<ShellLink>

    /** Looks on the disk each time and runs nothing. */
    suspend fun look()

    suspend fun agents(): List<TileAgentProgram>

    /** Only for a tap that names the agent. `match` asks for tiles in the style of the desktop. False when nothing started. */
    suspend fun connect(agent: String, match: Boolean): Boolean

    /** Turns the Local API on and answers the prompt for an agent the user starts. */
    suspend fun handOut(match: Boolean): String

    /** Puts every file of the shell back. */
    suspend fun stop()

    suspend fun remove(): ShellRemoval

    /** False where the shell has no command for it or the command failed. */
    suspend fun openList(): Boolean

    /** The last words the agent of the current or the failed run printed. */
    fun said(): String
}
