package app.fresence.demo.shell

import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.shell.DesktopShell
import app.fresence.model.shell.ShellHost
import app.fresence.model.shell.ShellLink
import app.fresence.model.shell.ShellRemoval
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Clock

/** A shell to connect with nothing on the disk behind it. The run stays on until `finish` or `stop`. */
class SampleShell(
    first: ShellLink,
    private var programs: List<TileAgentProgram>,
    private val clock: Clock = Clock.System,
    private val removal: ShellRemoval = ShellRemoval.Done,
    private var offered: Map<String, TileAgentModels> = emptyMap(),
) : ShellHost {
    override val link = MutableStateFlow(first)
    var asked: String? = null
        private set
    var matched = false
        private set
    var handedOut = 0
        private set
    var listOpened = 0
        private set

    override suspend fun look() = Unit

    override suspend fun agents(): List<TileAgentProgram> = programs

    override suspend fun models(agent: String): TileAgentModels = offered[agent] ?: TileAgentModels()

    override suspend fun pick(agent: String, model: String?, effort: String?) {
        programs = programs.map { it.copy(picked = it.id == agent) }
        offered = offered.mapValues { (id, models) ->
            if (id != agent) models else models.copy(model = model ?: models.model, effort = effort ?: models.effort)
        }
    }

    override suspend fun connect(agent: String, match: Boolean): Boolean {
        val ready = link.value as? ShellLink.Ready ?: return false
        val program = programs.firstOrNull { it.id == agent && it.starts } ?: return false
        asked = agent
        matched = match
        link.value = ShellLink.Connecting(ready.known, program.name, clock.now())
        return true
    }

    fun finish(next: (DesktopShell?) -> ShellLink = { ShellLink.Connected(it, opensList = true, byHand = false) }) {
        link.value = next((link.value as ShellLink.Connecting).known)
    }

    override suspend fun handOut(match: Boolean): String {
        handedOut++
        matched = match
        return "Connect the Fresence widgets to my desktop shell."
    }

    override suspend fun stop() {
        val run = link.value as? ShellLink.Connecting ?: return
        link.value = ShellLink.Ready(run.known, folder = true)
    }

    override suspend fun dismiss() {
        val ready = link.value as? ShellLink.Ready ?: return
        link.value = ready.copy(failed = null)
    }

    override suspend fun remove(): ShellRemoval {
        val connected = link.value as? ShellLink.Connected ?: return ShellRemoval.Failed
        if (removal == ShellRemoval.Done) link.value = ShellLink.Ready(connected.known, folder = true)
        return removal
    }

    override suspend fun openList(): Boolean {
        listOpened++
        return true
    }
}
