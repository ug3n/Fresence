package app.fresence.desktop.linux

import androidx.compose.runtime.getValue
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.catchNonCancel
import app.fresence.desktop.ForegroundWindow
import app.fresence.desktop.OwnWindow
import app.fresence.desktop.ProcessLog
import app.fresence.desktop.WindowSource
import app.fresence.desktop.next
import app.fresence.desktop.os.OwnWindows
import app.fresence.desktop.os.ScreenGeometry
import app.fresence.desktop.os.WindowWatch
import app.fresence.desktop.runCommand
import app.fresence.desktop.shellWord
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.settings_autostart_hint
import app.fresence.ui.resources.settings_autostart_hint_lua
import app.fresence.ui.resources.settings_autostart_hyprland
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.awt.Point
import java.awt.Rectangle
import java.io.BufferedReader
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val SIGNATURE = "HYPRLAND_INSTANCE_SIGNATURE"
private const val REQUEST_SOCKET = ".socket.sock"
private const val EVENT_SOCKET = ".socket2.sock"
private const val AUTOSTART_TARGET = "xdg-desktop-autostart.target"
private const val SESSION_TARGET = "graphical-session.target"
private const val LOCATE_ATTEMPTS = 10
private val LOCATE_PAUSE = 300.milliseconds

// XWayland reports neither the cursor outside X windows nor the area the bars reserve, and Hyprland
// tiles a utility window unless a rule floats it, so the flyout asks the compositor directly.
internal class Hyprland(
    private val env: (String) -> String? = System::getenv,
    private val exec: (args: List<String>) -> String? = ::runHyprctl,
    private val unitActive: (String) -> Boolean = ::systemdUnitActive,
    private val pid: Long = ProcessHandle.current().pid(),
) : Compositor,
    OwnWindows,
    ScreenGeometry {
    override val windows = WindowConnection {
        object : WindowSource {
            override val label = "Hyprland"

            override suspend fun window() = parseActiveWindow(runInterruptible(Dispatchers.IO) { activeWindow(socketPath(REQUEST_SOCKET)) })
        }
    }

    override val ownWindows = this

    override val screenGeometry = this

    override val windowWatch = WindowWatch { own, onScreen ->
        workspaceShown(events(), onScreen, own, ::visibleWorkspaces, { locate(own) }, ProcessLog)
    }

    // hyprlock does not set LockedHint in logind.
    override val screenLock: () -> Boolean? = { locked(socketPath(REQUEST_SOCKET)) }

    // Hyprland hands an XWayland window the clipboard instead of the dragged data (hyprwm/Hyprland#9637).
    override val dropsWork = false

    private val unscaledXwayland: Boolean by lazy { zeroScaling(hyprctl("-j", "getoption", "xwayland:force_zero_scaling")) }

    @Suppress("ktlint:standard:max-line-length")
    override fun floatOwnWindow(title: String) {
        val match = "^($title)$"
        val lua = "hl.window_rule({match = {title = \"$match\"}, float = true, pin = true, " +
            "no_anim = true, no_shadow = true, no_blur = true, border_size = 0, rounding = 0, opacity = \"1.0 override\"})"
        if (hyprctl("eval", lua) == "ok") return
        if (hyprctl(
                "keyword",
                "windowrule",
                "match:title $match, float on, pin on, no_anim on, no_shadow on, border_size 0, rounding 0, opacity 1.0 override",
            ) ==
            "ok"
        ) {
            return
        }
        listOf("float", "pin", "noanim", "noshadow", "noborder", "rounding 0", "opaque").forEach { effect ->
            hyprctl("keyword", "windowrulev2", "$effect, title:$match")
        }
    }

    override suspend fun focusOwnWindow(title: String) = withContext(Dispatchers.IO) { focus(title) }

    // An XWayland toFront() neither switches the workspace nor takes focus from a Wayland window.
    private fun focus(title: String) {
        val address = runCatching {
            ownWindow(clients() ?: return, title, pid)?.getValue("address")?.jsonPrimitive?.content
        }.getOrNull() ?: return
        if (hyprctl("dispatch", "hl.dsp.focus({window = \"address:$address\"})") == "ok") return
        hyprctl("dispatch", "focuswindow", "address:$address")
    }

    override val unscaledXwaylandScale: () -> Float? = ::focusedUnscaledScale

    private fun focusedUnscaledScale(): Float? = runCatching {
        if (!unscaledXwayland) return null
        (monitors() ?: return null).map { it.jsonObject }.firstOrNull { it["focused"]?.jsonPrimitive?.boolean == true }
            ?.getValue("scale")?.jsonPrimitive?.double?.toFloat()
    }.getOrNull()

    override fun cursor(): Point? = runCatching {
        val json = Json.parseToJsonElement(hyprctl("-j", "cursorpos") ?: return null).jsonObject
        val at = Point(json.getValue("x").jsonPrimitive.int, json.getValue("y").jsonPrimitive.int)
        if (unscaledXwayland) xwaylandPoint(at, (monitors() ?: return at).map { it.jsonObject }) else at
    }.getOrNull()

    override fun workArea(at: Point?): Rectangle? = runCatching {
        val monitors = (monitors() ?: return null).map { it.jsonObject }
        val areas = monitors.associateWith { usableArea(it, unscaledXwayland) }
        areas.entries.firstOrNull { (_, area) -> at != null && area.contains(at) }?.value
            ?: areas.entries.firstOrNull { (monitor, _) -> monitor["focused"]?.jsonPrimitive?.boolean == true }?.value
    }.getOrNull()

    override fun arrangeAutostart(entry: Path, launcher: String, argument: String, enabled: Boolean): AutostartHint? {
        if (!hyprlandWithoutUwsm(env) { unitActive(AUTOSTART_TARGET) }) return null
        if (unitActive(SESSION_TARGET) && followFromSession(entry, enabled)) return null
        return manualAutostart(entry, "${shellWord(launcher)} $argument")
    }

    // A window on a hidden workspace stays mapped, so AWT still counts it as showing.
    private suspend fun visibleWorkspaces(): Set<String>? = withContext(Dispatchers.IO) {
        catchNonCancel({ null }) { monitors()?.let { shownWorkspaceNames(it) } }
    }

    private suspend fun findOwn(title: String): Spot? = withContext(Dispatchers.IO) {
        catchNonCancel({ null }) { clients()?.let { ownSpot(it, title, pid) } }
    }

    private suspend fun locate(own: OwnWindow): Spot? {
        repeat(LOCATE_ATTEMPTS) { attempt ->
            findOwn(own.title)?.let { return it }
            if (attempt < LOCATE_ATTEMPTS - 1) delay(LOCATE_PAUSE)
        }
        return null
    }

    private fun events(): Flow<String> =
        reconnecting(::openEvents, Backoff(EVENTS_RETRY_FIRST, EVENTS_RETRY_CAP, jitter = false), ProcessLog).flowOn(Dispatchers.IO)

    private fun openEvents(): BufferedReader =
        Channels.newReader(SocketChannel.open(UnixDomainSocketAddress.of(socketPath(EVENT_SOCKET))), Charsets.UTF_8).buffered()

    private fun socketPath(name: String): Path = Path.of(
        checkNotNull(env("XDG_RUNTIME_DIR")) { "XDG_RUNTIME_DIR unset" },
        "hypr",
        checkNotNull(env(SIGNATURE)) { "$SIGNATURE unset" },
        name,
    )

    private fun clients() = hyprctl("-j", "clients")?.let { Json.parseToJsonElement(it).jsonArray }

    private fun monitors() = hyprctl("-j", "monitors")?.let { Json.parseToJsonElement(it).jsonArray }

    private fun hyprctl(vararg args: String): String? = exec(args.toList())

    companion object {
        fun detect(env: (String) -> String?): Hyprland? = if (env(SIGNATURE) != null) Hyprland(env) else null

        internal fun shownWorkspaceNames(monitors: JsonArray): Set<String> = monitors.map { it.jsonObject }
            .flatMap { listOf(it.workspaceName("activeWorkspace"), it.workspaceName("specialWorkspace")) }
            .filter { it.isNotEmpty() }
            .toSet()

        fun activeWindow(socket: Path): String = request("j/activewindow", socket)

        fun locked(socket: Path): Boolean? = lockedReply(request("j/locked", socket))

        internal fun lockedReply(reply: String): Boolean? = runCatching {
            Json.parseToJsonElement(reply).jsonObject["locked"]?.jsonPrimitive?.boolean
        }.getOrNull()

        private fun request(command: String, socket: Path): String = SocketChannel.open(UnixDomainSocketAddress.of(socket)).use { channel ->
            channel.write(ByteBuffer.wrap(command.toByteArray()))
            Channels.newInputStream(channel).readBytes().toString(Charsets.UTF_8)
        }

        fun movesWorkspaces(event: String): Boolean = event.substringBefore(">>").removeSuffix("v2") in WORKSPACE_EVENTS

        @Suppress("ktlint:standard:max-line-length")
        private val WORKSPACE_EVENTS =
            setOf("workspace", "focusedmon", "activespecial", "movewindow", "moveworkspace", "monitoradded", "monitorremoved", "openwindow", "pin")

        internal fun ownSpot(clients: JsonArray, title: String, pid: Long): Spot? = ownWindow(clients, title, pid)?.let {
            Spot(it.getValue("address").jsonPrimitive.content, it.workspaceName("workspace"), it["pinned"]?.jsonPrimitive?.boolean == true)
        }

        private fun ownWindow(clients: JsonArray, title: String, pid: Long): JsonObject? = clients.map { it.jsonObject }.firstOrNull {
            it.getValue("pid").jsonPrimitive.long == pid && it.getValue("title").jsonPrimitive.content == title
        }

        private fun JsonObject.workspaceName(key: String): String = get(key)?.jsonObject?.get("name")?.jsonPrimitive?.content.orEmpty()

        internal fun zeroScaling(reply: String?): Boolean = runCatching {
            val option = Json.parseToJsonElement(reply ?: return false).jsonObject
            option["bool"]?.jsonPrimitive?.boolean ?: (option["int"]?.jsonPrimitive?.int == 1)
        }.getOrDefault(false)

        internal fun xwaylandPoint(at: Point, monitors: List<JsonObject>): Point {
            val monitor = monitors.firstOrNull { logicalArea(it).contains(at) } ?: return at
            val scale = monitor.getValue("scale").jsonPrimitive.double
            val x = monitor.getValue("x").jsonPrimitive.int
            val y = monitor.getValue("y").jsonPrimitive.int
            return Point(x + ((at.x - x) * scale).toInt(), y + ((at.y - y) * scale).toInt())
        }

        private fun logicalArea(monitor: JsonObject): Rectangle {
            val scale = monitor.getValue("scale").jsonPrimitive.double
            return Rectangle(
                monitor.getValue("x").jsonPrimitive.int,
                monitor.getValue("y").jsonPrimitive.int,
                (monitor.getValue("width").jsonPrimitive.int / scale).toInt(),
                (monitor.getValue("height").jsonPrimitive.int / scale).toInt(),
            )
        }

        internal fun usableArea(monitor: JsonObject, unscaled: Boolean): Rectangle {
            val scale = monitor.getValue("scale").jsonPrimitive.double
            val physical = if (unscaled) scale else 1.0
            val (left, top, right, bottom) = monitor.getValue("reserved").jsonArray.map { (it.jsonPrimitive.int * physical).toInt() }
            val x = monitor.getValue("x").jsonPrimitive.int
            val y = monitor.getValue("y").jsonPrimitive.int
            val width = (monitor.getValue("width").jsonPrimitive.int / scale * physical).toInt()
            val height = (monitor.getValue("height").jsonPrimitive.int / scale * physical).toInt()
            return Rectangle(x + left, y + top, width - left - right, height - top - bottom)
        }
    }
}

private fun runHyprctl(args: List<String>): String? = runCommand("hyprctl", *args.toTypedArray())?.takeIf { it.succeeded }?.output?.trim()

private fun systemdUnitActive(unit: String): Boolean = runCommand("systemctl", "--user", "is-active", "--quiet", unit)?.succeeded == true

private fun manualAutostart(entry: Path, command: String): AutostartHint {
    val lua = Files.exists(entry.parent.resolveSibling("hypr").resolve("hyprland.lua"))
    return if (lua) {
        val quoted = command.replace("\\", "\\\\").replace("\"", "\\\"")
        val line = "hl.on(\"hyprland.start\", function() hl.exec_cmd(\"$quoted\") end)"
        AutostartHint(line, Res.string.settings_autostart_hyprland, Res.string.settings_autostart_hint_lua)
    } else {
        AutostartHint("exec-once = $command", Res.string.settings_autostart_hyprland, Res.string.settings_autostart_hint)
    }
}

internal fun hyprlandWithoutUwsm(env: (String) -> String?, autostartTargetActive: () -> Boolean): Boolean = env(SIGNATURE) != null && !autostartTargetActive()

internal fun parseActiveWindow(reply: String): ForegroundWindow {
    val window = Json.parseToJsonElement(reply).jsonObject
    val appClass = window.string("class")
    return ForegroundWindow(title = window.string("title"), app = if (appClass.isEmpty()) "" else appName(appClass), windowClass = appClass)
}

private fun JsonObject.string(key: String): String = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

internal data class Spot(val address: String, val workspace: String, val pinned: Boolean = false)

private data class WindowTrack(val spot: Spot? = null, val moves: Int = 0) {
    fun after(event: String, own: OwnWindow) = WindowTrack(spot.after(event, own), moves + if (Hyprland.movesWorkspaces(event)) 1 else 0)
}

private const val OPEN_FIELDS = 4
private const val MOVE_FIELDS = 3

internal fun Spot?.after(event: String, own: OwnWindow): Spot? {
    val data = event.substringAfter(">>", "")
    return when (event.substringBefore(">>").removeSuffix("v2")) {
        "eventsended" -> null
        "openwindow" -> opened(data, own) ?: this
        "closewindow" -> takeUnless { it?.address == data }
        "movewindow" -> moved(data) ?: this
        "pin" -> repinned(data) ?: this
        else -> this
    }
}

private fun opened(data: String, own: OwnWindow): Spot? = data.split(",", limit = OPEN_FIELDS).takeIf { it.size == OPEN_FIELDS }
    ?.let { (address, workspace, wmClass, title) -> Spot(address, workspace).takeIf { wmClass == own.wmClass && title == own.title } }

private fun Spot?.moved(data: String): Spot? = data.split(",", limit = MOVE_FIELDS).takeIf { it.size == MOVE_FIELDS && it[0] == this?.address }
    ?.let { this?.copy(workspace = it[2]) }

private fun Spot?.repinned(data: String): Spot? = data.split(",").takeIf { it.size == 2 && it[0] == this?.address }
    ?.let { this?.copy(pinned = it[1] == "1") }

// The own window is known from its openwindow event; when that was missed, it is looked up once per unknown stretch.
@OptIn(ExperimentalCoroutinesApi::class)
internal fun workspaceShown(
    events: Flow<String>,
    onScreen: Flow<Boolean>,
    own: OwnWindow,
    visible: suspend () -> Set<String>?,
    locate: suspend () -> Spot?,
    log: Logger,
): Flow<Boolean> = channelFlow {
    val track = MutableStateFlow(WindowTrack())
    launch { events.collect { event -> track.update { it.after(event, own) } } }
    launch {
        combine(track.map { it.spot == null }, onScreen) { unknown, screen -> unknown && screen }.distinctUntilChanged().collectLatest { lost ->
            if (!lost) return@collectLatest
            val spot = locate()
            if (spot == null) log.warn("desktop_window_presence_unmatched", "wm_class" to own.wmClass, "title" to own.title)
            track.update { if (it.spot == null && spot != null) it.copy(spot = spot) else it }
        }
    }
    combine(track, onScreen) { current, screen -> current.takeIf { screen } }
        .filterNotNull()
        .mapLatest { current -> current.spot?.let { spot -> spot.pinned || visible()?.contains(spot.workspace) != false } ?: true }
        .collect { send(it) }
}

internal const val EVENTS_ENDED = "eventsended>>"
private val EVENTS_RETRY_FIRST = 500.milliseconds
private val EVENTS_RETRY_CAP = 30.seconds

// Each end of a connection, failed or not, is announced with EVENTS_ENDED so a reader drops what it learned from the lost events.
internal fun reconnecting(open: () -> BufferedReader, backoff: Backoff, log: Logger): Flow<String> = flow {
    while (true) {
        val startedAt = TimeSource.Monotonic.markNow()
        val opened = catchNonCancel({
            log.warn("desktop_hyprland_events_failed", cause = it)
            null
        }) { open() }
        opened?.use { lines ->
            var failure: Exception? = null
            while (true) {
                val line = catchNonCancel({
                    failure = it
                    null
                }) { runInterruptible { lines.readLine() } }
                emit(line ?: break)
            }
            currentCoroutineContext().ensureActive()
            log.warn("desktop_hyprland_events_ended", cause = failure)
            if (startedAt.elapsedNow() > EVENTS_RETRY_CAP) backoff.reset()
        }
        emit(EVENTS_ENDED)
        delay(backoff.next())
    }
}
