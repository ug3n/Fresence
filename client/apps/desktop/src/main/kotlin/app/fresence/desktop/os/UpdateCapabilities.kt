package app.fresence.desktop.os

import app.fresence.client.runtime.Logger
import app.fresence.client.selfupdate.ReleaseAsset
import app.fresence.desktop.AppImage
import app.fresence.desktop.StagedAppImage
import app.fresence.desktop.UpdateOwner
import app.fresence.desktop.start.Launchers
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.file.Path

internal interface AppInstall {
    fun appDir(launcher: Path): Path

    fun configDir(appDir: Path): Path

    fun owner(outsideHome: Boolean): UpdateOwner

    // The command that starts the app again once this process is gone, whose single-instance claim would otherwise take it.
    fun restartCommand(launchers: Launchers, tray: Boolean): List<String>

    fun releaseAsset(arch: String): ReleaseAsset

    fun stagedImage(image: AppImage, log: Logger, ready: MutableStateFlow<String?>): StagedAppImage?
}
