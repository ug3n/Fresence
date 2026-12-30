package app.fresence.desktop.os

import app.fresence.client.Core
import app.fresence.client.collect.NearbyAccessory
import app.fresence.client.runtime.Logger
import app.fresence.desktop.AccentSource
import app.fresence.desktop.ArchiveInstall
import app.fresence.desktop.Autostart
import app.fresence.desktop.GameSource
import app.fresence.desktop.Helper
import app.fresence.desktop.HelperBinary
import app.fresence.desktop.LinuxSystem
import app.fresence.desktop.MachineInfo
import app.fresence.desktop.MediaSource
import app.fresence.desktop.ProcessMemoryProbe
import app.fresence.desktop.ScriptShell
import app.fresence.desktop.SetupInstall
import app.fresence.desktop.SystemMetrics
import app.fresence.desktop.TrayHost
import app.fresence.desktop.UserDirs
import app.fresence.desktop.WheelForwarding
import app.fresence.desktop.WindowSource
import app.fresence.desktop.WindowsSystem
import app.fresence.desktop.ZoneSource
import app.fresence.desktop.api.serveDesktopApi
import app.fresence.desktop.desktopLogPath
import app.fresence.desktop.firstAccent
import app.fresence.desktop.keyring.CredentialManagerKeyring
import app.fresence.desktop.keyring.StateKeyring
import app.fresence.desktop.keyring.unixKeyring
import app.fresence.desktop.linux.LinuxLauncherEntry
import app.fresence.desktop.linux.LinuxMachine
import app.fresence.desktop.linux.LinuxWindowStartup
import app.fresence.desktop.linux.LocaltimeZone
import app.fresence.desktop.linux.MprisSource
import app.fresence.desktop.linux.PosixShell
import app.fresence.desktop.linux.PoweredMice
import app.fresence.desktop.linux.ProcStatusMemory
import app.fresence.desktop.linux.StatusNotifierHost
import app.fresence.desktop.linux.TiltWheel
import app.fresence.desktop.linux.XdgDirs
import app.fresence.desktop.linux.compositor
import app.fresence.desktop.linux.ensureCliLink
import app.fresence.desktop.linux.illogicalImpulseAccent
import app.fresence.desktop.linux.linuxAway
import app.fresence.desktop.linux.portalAccent
import app.fresence.desktop.linux.sessionWindows
import app.fresence.desktop.linux.xwaylandDisplayScale
import app.fresence.desktop.sessionBus
import app.fresence.desktop.steam.LinuxSteam
import app.fresence.desktop.steam.WindowsSteam
import app.fresence.desktop.steam.steamGames
import app.fresence.desktop.userConfigDir
import app.fresence.desktop.windows.AwtTrayHost
import app.fresence.desktop.windows.CmdShell
import app.fresence.desktop.windows.SmtcSource
import app.fresence.desktop.windows.WindowsBadge
import app.fresence.desktop.windows.WindowsDirs
import app.fresence.desktop.windows.WindowsDwm
import app.fresence.desktop.windows.WindowsHelper
import app.fresence.desktop.windows.WindowsLauncherEntry
import app.fresence.desktop.windows.WindowsMachine
import app.fresence.desktop.windows.WindowsProcessMemory
import app.fresence.desktop.windows.WindowsWheel
import app.fresence.desktop.windows.WindowsWindowSource
import app.fresence.desktop.windows.WindowsWindowStartup
import app.fresence.desktop.windows.WindowsZone
import app.fresence.desktop.windows.reportWerCrashes
import app.fresence.desktop.windows.windowsAccent
import app.fresence.desktop.windows.windowsAway
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.nio.file.Path

internal class OsCapabilities(
    val dirs: UserDirs,
    val shell: ScriptShell,
    val machine: MachineInfo,
    val processMemory: ProcessMemoryProbe,
    val zone: ZoneSource,
    val metrics: () -> SystemMetrics,
    val accessories: (() -> List<NearbyAccessory>)?,
    val media: (scope: CoroutineScope, helper: Helper?) -> MediaSource?,
    val window: (scope: CoroutineScope) -> WindowSource?,
    val windowWatch: () -> WindowWatch?,
    val ownWindows: OwnWindows?,
    val screenGeometry: ScreenGeometry?,
    val takesDrops: () -> Boolean,
    val windowBadge: WindowBadge?,
    val away: (log: Logger) -> Flow<Boolean>,
    val keyring: (service: String, user: String, keyFile: Path) -> StateKeyring,
    val gameSources: (http: HttpClient, scope: CoroutineScope, log: Logger, cacheDir: Path) -> List<GameSource>,
    val helper: HelperBinary?,
    val outputFile: (() -> Path)?,
    val windowStartup: WindowStartup,
    val launcherEntry: LauncherEntry,
    val windowDecoration: WindowDecoration?,
    val wheel: WheelForwarding,
    val scaleCorrection: (() -> Float)?,
    val accent: AccentSource,
    val tray: TrayHost,
    val appInstall: AppInstall,
    val autostart: ((launcher: String) -> Autostart)?,
    val revealCommand: (file: Path) -> List<String>,
    val localApi: (suspend (core: Core, version: String, scope: CoroutineScope, log: Logger) -> Unit)?,
    val systemCrashReports: ((crashDir: File) -> Unit)?,
)

internal fun capabilitiesOf(os: HostOs): OsCapabilities = when (os) {
    HostOs.LINUX -> linuxCapabilities()
    HostOs.WINDOWS -> windowsCapabilities()
}

private fun linuxCapabilities() = OsCapabilities(
    dirs = XdgDirs,
    shell = PosixShell,
    machine = LinuxMachine,
    processMemory = ProcStatusMemory,
    zone = LocaltimeZone,
    metrics = { LinuxSystem() },
    accessories = PoweredMice()::read,
    media = { scope, _ -> MprisSource(scope) },
    window = ::sessionWindows,
    windowWatch = { compositor.windowWatch },
    ownWindows = compositor.ownWindows,
    screenGeometry = compositor.screenGeometry,
    takesDrops = { compositor.dropsWork },
    windowBadge = null,
    away = ::linuxAway,
    keyring = { service, user, keyFile -> unixKeyring(::sessionBus, service, user, keyFile) },
    gameSources = { http, scope, log, cacheDir -> listOf(steamGames(LinuxSteam(), http, scope, log, cacheDir)) },
    helper = null,
    outputFile = null,
    windowStartup = LinuxWindowStartup,
    launcherEntry = LinuxLauncherEntry,
    windowDecoration = null,
    wheel = TiltWheel,
    scaleCorrection = ::xwaylandDisplayScale,
    accent = firstAccent(portalAccent(), illogicalImpulseAccent()),
    tray = StatusNotifierHost,
    appInstall = ArchiveInstall,
    autostart = { launcher -> Autostart(userConfigDir(XdgDirs).resolve("autostart"), launcher, compositor::arrangeAutostart) },
    revealCommand = { file -> listOf("xdg-open", file.parent.toString()) },
    localApi = { core, version, scope, log -> serveDesktopApi(core, version, scope, log, onOn = { ensureCliLink() }) },
    systemCrashReports = null,
)

private fun windowsCapabilities() = OsCapabilities(
    dirs = WindowsDirs,
    shell = CmdShell,
    machine = WindowsMachine,
    processMemory = WindowsProcessMemory,
    zone = WindowsZone,
    metrics = { WindowsSystem() },
    accessories = null,
    media = { _, helper -> helper?.let(::SmtcSource) },
    window = { WindowsWindowSource },
    windowWatch = { null },
    ownWindows = null,
    screenGeometry = null,
    takesDrops = { true },
    windowBadge = WindowsBadge,
    away = ::windowsAway,
    keyring = { service, user, _ -> CredentialManagerKeyring(service, user) },
    gameSources = { http, scope, log, cacheDir -> listOf(steamGames(WindowsSteam(), http, scope, log, cacheDir)) },
    helper = WindowsHelper,
    outputFile = { desktopLogPath() },
    windowStartup = WindowsWindowStartup,
    launcherEntry = WindowsLauncherEntry,
    windowDecoration = WindowsDwm,
    wheel = WindowsWheel,
    scaleCorrection = null,
    accent = firstAccent(windowsAccent()),
    tray = AwtTrayHost,
    appInstall = SetupInstall,
    autostart = null,
    revealCommand = { file -> listOf("explorer.exe", "/select,$file") },
    localApi = null,
    systemCrashReports = { reportWerCrashes(it) },
)

internal val osCapabilities: OsCapabilities by lazy { capabilitiesOf(HostOs.current) }
