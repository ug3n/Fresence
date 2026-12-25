package app.fresence.desktop.windows

import app.fresence.client.runtime.Logger
import app.fresence.desktop.os.DisplayProblem
import app.fresence.desktop.os.LauncherEntry
import app.fresence.desktop.os.WindowStartup

internal object WindowsWindowStartup : WindowStartup {
    override fun displayProblem(): DisplayProblem? = null

    override fun beforeFirstWindow() = claimAppUserModelId()
}

internal object WindowsLauncherEntry : LauncherEntry {
    override suspend fun register(log: Logger) = publishJumpList(log)
}
