package app.fresence.desktop

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.client.media.PostArrival
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.stickers.StickerArrival
import app.fresence.client.unmuted
import app.fresence.desktop.linux.imageHint
import app.fresence.desktop.linux.noticePicture
import app.fresence.model.AppModel
import app.fresence.ui.rooms.StickerNotice
import app.fresence.ui.rooms.postNotice
import app.fresence.ui.rooms.stickerNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.interfaces.DBusInterface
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

@DBusInterfaceName(NOTIFICATIONS)
internal interface Notifications : DBusInterface {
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
    return NoticeLook(packaged?.toUri()?.toString() ?: THEME_ICON, mapOf("desktop-entry" to Variant(DESKTOP_ENTRY)))
}

private fun sendNotification(summary: String, body: String, replaces: UInt32, picture: ImageBitmap? = null): UInt32 = sessionBus().use { bus ->
    val look = noticeLook(System.getProperty(LAUNCHER_PROPERTY))
    val hints = look.hints + listOfNotNull(picture?.let { "image-data" to imageHint(it) })
    bus.getRemoteObject(NOTIFICATIONS, NOTIFICATIONS_PATH, Notifications::class.java)
        .Notify(APP_NAME, replaces, look.icon, summary, body, emptyList(), hints, SERVER_DEFAULT_TIMEOUT)
}

internal class NoticeSources(val model: StateFlow<AppModel>, val stickers: Flow<StickerArrival>, val posts: Flow<PostArrival>)

internal class Notifier(private val sources: Flow<NoticeSources>, private val scope: CoroutineScope) {
    private val sink = MutableStateFlow<((StickerNotice) -> Unit)?>(null)

    fun showThrough(show: ((StickerNotice) -> Unit)?) {
        sink.value = show
    }

    fun start() {
        scope.launch {
            combine(sources, sink, ::Pair).collectLatest { (source, show) ->
                if (show == null) return@collectLatest
                coroutineScope {
                    launch { notifyStickers(source.stickers, source.model) { show(it) } }
                    launch { notifyPosts(source.posts, source.model) { show(it) } }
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
