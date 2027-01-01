package app.fresence.desktop

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.client.media.PostArrival
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.stickers.StickerArrival
import app.fresence.client.unmuted
import app.fresence.desktop.linux.imageHint
import app.fresence.desktop.linux.noticePicture
import app.fresence.desktop.start.Launchers
import app.fresence.model.AppModel
import app.fresence.model.scene.TileLineAsk
import app.fresence.model.scene.TileLineLeft
import app.fresence.model.scene.TileRun
import app.fresence.ui.rooms.NoticeOpens
import app.fresence.ui.rooms.RunEnding
import app.fresence.ui.rooms.StickerNotice
import app.fresence.ui.rooms.lineNotice
import app.fresence.ui.rooms.postNotice
import app.fresence.ui.rooms.runNotice
import app.fresence.ui.rooms.stickerNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

private const val NOTIFICATIONS = "org.freedesktop.Notifications"
private const val NOTIFICATIONS_PATH = "/org/freedesktop/Notifications"
private const val APP_NAME = "Fresence"
private const val THEME_ICON = "fresence"
private const val PACKAGED_ICON = "lib/Fresence.png"
private const val DESKTOP_ENTRY = "fresence"
private const val SERVER_DEFAULT_TIMEOUT = -1

private const val ACTIONS_CAPABILITY = "actions"
private const val DEFAULT_ACTION = "default"

@DBusInterfaceName(NOTIFICATIONS)
internal interface Notifications : DBusInterface {
    class ActionInvoked(path: String, val id: UInt32, val actionKey: String) : DBusSignal(path, id, actionKey)

    fun GetCapabilities(): List<String>

    fun Notify(
        appName: String,
        replacesId: UInt32,
        appIcon: String,
        summary: String,
        body: String,
        actions: List<String>,
        hints: Map<String, Variant<*>>,
        expireTimeout: Int,
    ): UInt32
}

private val dbusIds = ConcurrentHashMap<String, UInt32>()

internal fun notifyOverDbus(notice: StickerNotice) {
    val id = sendNotification(notice.title, notice.text, notice.collapseKey?.let { dbusIds[it] } ?: UInt32(0), notice.picture)
    notice.collapseKey?.let { dbusIds[it] = id }
}

internal fun notifyOverDbus(summary: String, body: String) {
    sendNotification(summary, body, UInt32(0))
}

internal class NoticeLook(val icon: String, val hints: Map<String, Variant<*>>)

internal fun noticeLook(launcher: String?): NoticeLook {
    val packaged = launcher?.let { Path.of(it).parent?.resolveSibling(PACKAGED_ICON) }?.takeIf(Files::isRegularFile)
    return NoticeLook(packaged?.toString() ?: THEME_ICON, mapOf("desktop-entry" to Variant(DESKTOP_ENTRY)))
}

private fun sendNotification(summary: String, body: String, replaces: UInt32, picture: ImageBitmap? = null): UInt32 =
    sessionBus().use { it.send(summary, body, replaces, picture) }

private fun DBusConnection.notifications() = getRemoteObject(NOTIFICATIONS, NOTIFICATIONS_PATH, Notifications::class.java)

private fun DBusConnection.send(summary: String, body: String, replaces: UInt32, picture: ImageBitmap?, actions: List<String> = emptyList()): UInt32 {
    val look = noticeLook(Launchers.running()?.window?.toString())
    val hints = look.hints + listOfNotNull(picture?.let { "image-data" to imageHint(it) })
    return notifications().Notify(APP_NAME, replaces, look.icon, summary, body, actions, hints, SERVER_DEFAULT_TIMEOUT)
}

internal interface NoticeBus : AutoCloseable {
    fun capabilities(): List<String>

    fun onAction(invoked: (id: UInt32, action: String) -> Unit)

    fun send(notice: StickerNotice, actions: List<String>): UInt32
}

private class SessionNoticeBus : NoticeBus {
    private val bus = sessionBus()

    override fun capabilities(): List<String> = bus.notifications().GetCapabilities()

    override fun onAction(invoked: (id: UInt32, action: String) -> Unit) {
        bus.addSigHandler(Notifications.ActionInvoked::class.java) { invoked(it.id, it.actionKey) }
    }

    override fun send(notice: StickerNotice, actions: List<String>): UInt32 = bus.send(notice.title, notice.text, UInt32(0), notice.picture, actions)

    override fun close() = bus.close()
}

internal class ClickableNotices(
    private val clicked: (NoticeOpens) -> Unit,
    private val plain: (StickerNotice) -> Unit = ::notifyOverDbus,
    private val connect: () -> NoticeBus = ::SessionNoticeBus,
) : AutoCloseable {
    private val waiting = ConcurrentHashMap<UInt32, NoticeOpens>()
    private var bus: NoticeBus? = null
    private var closed = false

    fun show(notice: StickerNotice) = when (notice.opens) {
        NoticeOpens.NOTHING -> plain(notice)
        NoticeOpens.CARD_EDITOR -> showClickable(notice)
    }

    @Synchronized
    private fun showClickable(notice: StickerNotice) {
        if (closed) return
        val live = bus ?: connect().also {
            it.onAction(::invoked)
            bus = it
        }
        val actions = if (ACTIONS_CAPABILITY in live.capabilities()) listOf(DEFAULT_ACTION, APP_NAME) else emptyList()
        waiting[live.send(notice, actions)] = notice.opens
    }

    private fun invoked(id: UInt32, action: String) {
        if (action == DEFAULT_ACTION) waiting.remove(id)?.let(clicked)
    }

    @Synchronized
    override fun close() {
        closed = true
        waiting.clear()
        bus?.close()
        bus = null
    }
}

internal class NoticeSources(
    val model: StateFlow<AppModel>,
    val stickers: Flow<StickerArrival>,
    val posts: Flow<PostArrival>,
    val runs: Flow<TileRun?> = emptyFlow(),
    val asks: Flow<TileLineAsk?> = emptyFlow(),
)

internal class Notifier(
    private val sources: Flow<NoticeSources>,
    private val scope: CoroutineScope,
    private val editorInFront: () -> Boolean = { false },
    private val openEditor: () -> Unit = {},
) {
    private val sink = MutableStateFlow<((StickerNotice) -> Unit)?>(null)

    fun showThrough(show: ((StickerNotice) -> Unit)?) {
        sink.value = show
    }

    fun clicked(opens: NoticeOpens) = when (opens) {
        NoticeOpens.CARD_EDITOR -> openEditor()
        NoticeOpens.NOTHING -> Unit
    }

    fun start() {
        scope.launch {
            combine(sources, sink, ::Pair).collectLatest { (source, show) ->
                if (show == null) return@collectLatest
                coroutineScope {
                    launch { notifyStickers(source.stickers, source.model) { show(it) } }
                    launch { notifyPosts(source.posts, source.model) { show(it) } }
                    launch { notifyRuns(source.runs, editorInFront) { show(it) } }
                    launch { notifyAsks(source.asks, editorInFront) { show(it) } }
                }
            }
        }
    }
}

internal suspend fun notifyStickers(arrivals: Flow<StickerArrival>, model: StateFlow<AppModel>, show: suspend (StickerNotice) -> Unit) {
    arrivals.unmuted(model) { it.room }.collect { (snapshot, arrival) ->
        val notice = stickerNotice(snapshot, arrival.room, arrival.author)
        catchNonCancel({ ProcessLog.warn("sticker_notify_failed", cause = it) }) {
            withContext(Dispatchers.IO) { show(notice.copy(picture = noticePicture(arrival.sticker))) }
        }
    }
}

internal fun runNews(before: TileRun?, now: TileRun?, editorInFront: Boolean): RunEnding? {
    if (before !is TileRun.Drawing || editorInFront) return null
    return when (now) {
        is TileRun.Made -> when {
            now.line == TileLineLeft.UNALLOWED -> RunEnding.TILE_UNALLOWED
            now.line == TileLineLeft.BROKEN -> RunEnding.TILE_BROKEN
            now.card -> RunEnding.CARD_READY
            else -> RunEnding.TILE_READY
        }

        is TileRun.Failed -> RunEnding.FAILED
        is TileRun.Drawing, is TileRun.Waits, null -> null
    }
}

internal suspend fun notifyRuns(runs: Flow<TileRun?>, editorInFront: () -> Boolean, show: suspend (StickerNotice) -> Unit) {
    var before: TileRun? = null
    runs.collect { now ->
        val ending = runNews(before, now, editorInFront())
        before = now
        if (ending == null || now == null) return@collect
        catchNonCancel({ ProcessLog.warn("run_notify_failed", cause = it) }) {
            withContext(Dispatchers.IO) { show(runNotice(ending, now.agent)) }
        }
    }
}

internal suspend fun notifyAsks(asks: Flow<TileLineAsk?>, editorInFront: () -> Boolean, show: suspend (StickerNotice) -> Unit) {
    asks.collect { ask ->
        if (ask == null || editorInFront()) return@collect
        catchNonCancel({ ProcessLog.warn("run_notify_failed", cause = it) }) {
            withContext(Dispatchers.IO) { show(lineNotice()) }
        }
    }
}

internal suspend fun notifyPosts(arrivals: Flow<PostArrival>, model: StateFlow<AppModel>, show: suspend (StickerNotice) -> Unit) {
    arrivals.unmuted(model) { it.room }.collect { (snapshot, arrival) ->
        val notice = postNotice(snapshot, arrival.room, arrival.item)
        catchNonCancel({ ProcessLog.warn("post_notify_failed", cause = it) }) {
            withContext(Dispatchers.IO) {
                show(StickerNotice(arrival.room, notice.title, notice.text.orEmpty(), arrival.item.ref.id.bytes.hex()))
            }
        }
    }
}
