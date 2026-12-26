@file:Suppress("FunctionName")

package app.fresence.desktop.linux

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.client.runtime.catchNonCancel
import app.fresence.desktop.MenuLabels
import app.fresence.desktop.ProcessLog
import app.fresence.desktop.TrayPresence
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.next
import app.fresence.desktop.sessionBus
import app.fresence.ui.platform.AppIcon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Point
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import kotlin.time.Duration.Companion.seconds

private const val WATCHER_NAME = "org.kde.StatusNotifierWatcher"
private const val WATCHER_PATH = "/StatusNotifierWatcher"
private const val ITEM_PATH = "/StatusNotifierItem"
private const val MENU_PATH = "/MenuBar"
private const val ITEM_INTERFACE = "org.kde.StatusNotifierItem"
private const val MENU_INTERFACE = "com.canonical.dbusmenu"
private const val MENU_ROOT = 0
private val REGISTER_RETRY = 1.seconds
private val ICON_SIZES = listOf(16, 22, 24, 32, 48, 64)
private val WREATH_GREEN = Color(0x4E9A63)
private val WREATH_AMBER = Color(0xFFB020)
private val WREATH_BERRY = Color(0xD2413A)
private const val WREATH_BERRY_RADIUS = 1.9
private const val WREATH_BERRY_X = 3.4
private const val WREATH_BERRY_Y = -5.6

// The freedesktop tray: bars on Wayland (waybar, Quickshell, KDE, GNOME with AppIndicator) list
// items registered with the watcher over D-Bus and ignore the XEmbed tray AWT draws into.
class StatusNotifierTray internal constructor(
    private val bus: DBusConnection,
    private val onActivate: (Point?) -> Unit,
    private val onOpen: () -> Unit,
    private val onQuit: () -> Unit,
    private val onRestart: () -> Unit = {},
) : AutoCloseable {
    internal val busName = "org.kde.StatusNotifierItem-${ProcessHandle.current().pid()}-1"
    private val pixmapsByIcon = mutableMapOf<AppIcon, List<Pixmap>>()

    @Volatile private var pixmaps = pixmapsOf(AppIcon.RINGS)
    private val mutablePresence = MutableStateFlow(TrayPresence.MISSING)
    internal val presence: StateFlow<TrayPresence> = mutablePresence
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val barChanges = Channel<Unit>(Channel.CONFLATED)

    @Volatile private var tooltip = ""

    @Volatile private var labels = MenuLabels("", "")

    @Volatile private var menuRevision = 1

    private val item = object : StatusNotifierItem, Properties {
        override fun getObjectPath() = ITEM_PATH
        override fun Activate(x: Int, y: Int) = onActivate(Point(x, y).takeUnless { x == 0 && y == 0 })
        override fun SecondaryActivate(x: Int, y: Int) = onOpen()
        override fun ContextMenu(x: Int, y: Int) = Unit
        override fun Scroll(delta: Int, orientation: String) = Unit

        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            @Suppress("UNCHECKED_CAST")
            return itemProperties().getValue(propertyName) as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) = Unit
        override fun GetAll(interfaceName: String): Map<String, Variant<*>> = itemProperties()
    }

    private val menuObject = object : DBusMenu, Properties {
        override fun getObjectPath() = MENU_PATH

        override fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>) = Reply(UInt32(menuRevision.toLong()), menuLayout())

        override fun GetGroupProperties(ids: List<Int>, propertyNames: List<String>): List<ItemProperties> =
            menuItems().filter { it.id in ids }.map { ItemProperties(it.id, it.properties()) }

        override fun GetProperty(id: Int, name: String): Variant<*> = menuItems().first { it.id == id }.properties().getValue(name)

        override fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32) {
            if (eventId == "clicked") menuItems().firstOrNull { it.id == id }?.action?.invoke()
        }

        override fun EventGroup(events: List<MenuEvent>): List<Int> {
            events.forEach { Event(it.id, it.eventId, it.data, it.timestamp) }
            return emptyList()
        }

        override fun AboutToShow(id: Int) = false
        override fun AboutToShowGroup(ids: List<Int>) = Reply<List<Int>, List<Int>>(emptyList(), emptyList())

        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            @Suppress("UNCHECKED_CAST")
            return menuProperties().getValue(propertyName) as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) = Unit
        override fun GetAll(interfaceName: String): Map<String, Variant<*>> = menuProperties()
    }

    private val watcherChanges = bus.addSigHandler(DBus.NameOwnerChanged::class.java) { signal ->
        if (signal.name == WATCHER_NAME) barChanges.trySend(Unit)
    }

    private val hostChanges = bus.addSigHandler(StatusNotifierWatcher.StatusNotifierHostRegistered::class.java) { barChanges.trySend(Unit) }

    init {
        bus.requestBusName(busName)
        bus.exportObject(ITEM_PATH, item)
        bus.exportObject(MENU_PATH, menuObject)
        barChanges.trySend(Unit)
        scope.launch { for (change in barChanges) registerUntilAnswered() }
    }

    fun setTooltip(text: String) {
        if (text == tooltip) return
        tooltip = text
        bus.sendMessage(StatusNotifierItem.NewToolTip(ITEM_PATH))
    }

    fun setIcon(icon: AppIcon) {
        val next = pixmapsOf(icon)
        if (next === pixmaps) return
        pixmaps = next
        bus.sendMessage(StatusNotifierItem.NewIcon(ITEM_PATH))
    }

    private fun pixmapsOf(icon: AppIcon): List<Pixmap> = synchronized(pixmapsByIcon) {
        pixmapsByIcon.getOrPut(icon) { ICON_SIZES.map { pixmapOf(trayIcon(it, icon)) } }
    }

    internal fun setMenu(labels: MenuLabels) {
        if (labels == this.labels) return
        this.labels = labels
        menuRevision++
        bus.sendMessage(DBusMenu.LayoutUpdated(MENU_PATH, UInt32(menuRevision.toLong()), MENU_ROOT))
    }

    override fun close() {
        scope.cancel()
        mutablePresence.value = TrayPresence.MISSING
        watcherChanges.close()
        hostChanges.close()
        bus.close()
    }

    // A bar owns the watcher name before it finishes loading, and a call to it can time out until then.
    private suspend fun registerUntilAnswered() {
        while (watcherRunning()) {
            mutablePresence.compareAndSet(TrayPresence.MISSING, TrayPresence.LOADING)
            if (register()) {
                mutablePresence.value = if (hostRegistered()) TrayPresence.SHOWN else TrayPresence.MISSING
                return
            }
            delay(REGISTER_RETRY)
        }
        mutablePresence.value = TrayPresence.MISSING
    }

    private suspend fun watcherRunning(): Boolean = catchNonCancel({ false }) {
        bus.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java).NameHasOwner(WATCHER_NAME)
    }

    private suspend fun register(): Boolean = catchNonCancel({ false }) {
        bus.getRemoteObject(WATCHER_NAME, WATCHER_PATH, StatusNotifierWatcher::class.java)
            .RegisterStatusNotifierItem(busName)
        true
    }

    // A watcher without a host (a bar without its tray module) takes the item and shows nothing.
    // Watchers that do not expose the property are trusted to have one.
    private suspend fun hostRegistered(): Boolean = catchNonCancel({ true }) {
        bus.getRemoteObject(WATCHER_NAME, WATCHER_PATH, Properties::class.java)
            .Get<Boolean>(WATCHER_NAME, "IsStatusNotifierHostRegistered")
    }

    private fun itemProperties(): Map<String, Variant<*>> = mapOf(
        "Category" to Variant("Communications"),
        "Id" to Variant("fresence"),
        "Title" to Variant("Fresence"),
        "Status" to Variant("Active"),
        "WindowId" to Variant(0),
        "IconName" to Variant(""),
        "IconThemePath" to Variant(""),
        "IconPixmap" to Variant(pixmaps, "a(iiay)"),
        "OverlayIconName" to Variant(""),
        "AttentionIconName" to Variant(""),
        "ToolTip" to Variant(ToolTip("", pixmaps, tooltip, ""), "(sa(iiay)ss)"),
        "ItemIsMenu" to Variant(false),
        "Menu" to Variant(DBusPath(MENU_PATH)),
    )

    private fun menuProperties(): Map<String, Variant<*>> = mapOf(
        "Version" to Variant(UInt32(3)),
        "TextDirection" to Variant("ltr"),
        "Status" to Variant("normal"),
        "IconThemePath" to Variant(emptyList<String>(), "as"),
    )

    private class Entry(val id: Int, val label: String, val action: () -> Unit) {
        fun properties(): Map<String, Variant<*>> = mapOf("label" to Variant(label))
    }

    private fun menuItems() = listOfNotNull(
        Entry(1, labels.open, onOpen),
        labels.restart?.let { Entry(3, it, onRestart) },
        Entry(2, labels.quit, onQuit),
    )

    private fun menuLayout(): MenuLayout {
        val children = menuItems().map { Variant(MenuLayout(it.id, it.properties(), emptyList()), "(ia{sv}av)") }
        return MenuLayout(MENU_ROOT, mapOf("children-display" to Variant("submenu")), children)
    }

    companion object {
        fun connect(onActivate: (Point?) -> Unit, onOpen: () -> Unit, onQuit: () -> Unit, onRestart: () -> Unit): StatusNotifierTray? = runCatching {
            StatusNotifierTray(sessionBus(shared = true), onActivate, onOpen, onQuit, onRestart)
        }.onFailure { ProcessLog.warn("desktop_tray_unavailable", cause = it) }.getOrNull()
    }
}

// The app icon's rings blur into a gear at bar sizes, so the tray draws a simpler mark at each size.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun trayIcon(size: Int, icon: AppIcon): BufferedImage {
    val wreath = icon == AppIcon.WREATH
    val unit = size / 20.0
    val center = size / 2.0
    fun circle(radius: Double) = Ellipse2D.Double(center - radius * unit, center - radius * unit, 2 * radius * unit, 2 * radius * unit)
    fun shape(polygon: RoundedPolygon, radius: Double): Path2D {
        val scale = 2 * radius * unit
        fun at(value: Float) = center + (value - 0.5) * scale
        val cubics = polygon.normalized().cubics
        return Path2D.Double().apply {
            moveTo(at(cubics.first().anchor0X), at(cubics.first().anchor0Y))
            cubics.forEach { curveTo(at(it.control0X), at(it.control0Y), at(it.control1X), at(it.control1Y), at(it.anchor1X), at(it.anchor1Y)) }
            closePath()
        }
    }
    val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
    image.createGraphics().apply {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        color = Color(0x121212)
        fill(circle(10.0))
        color = if (wreath) WREATH_GREEN else Color(255, 255, 255, 140)
        stroke = BasicStroke((1.8 * unit).toFloat())
        draw(shape(MaterialShapes.Cookie9Sided, 6.6))
        color = if (wreath) WREATH_AMBER else Color.WHITE
        fill(shape(MaterialShapes.Cookie6Sided, 3.6))
        if (wreath) {
            color = WREATH_BERRY
            val berry = circle(WREATH_BERRY_RADIUS)
            berry.x += WREATH_BERRY_X * unit
            berry.y += WREATH_BERRY_Y * unit
            fill(berry)
        }
        dispose()
    }
    return image
}

// ARGB32 in network byte order, as the spec requires for IconPixmap.
private fun pixmapOf(image: BufferedImage): Pixmap {
    val size = image.width
    val bytes = ByteArray(size * size * 4)
    image.getRGB(0, 0, size, size, null, 0, size).forEachIndexed { i, argb ->
        for (shift in 0..3) bytes[i * 4 + shift] = (argb ushr (24 - shift * 8)).toByte()
    }
    return Pixmap(size, size, bytes)
}

@DBusInterfaceName(WATCHER_NAME)
interface StatusNotifierWatcher : DBusInterface {
    fun RegisterStatusNotifierItem(service: String)

    class StatusNotifierHostRegistered(path: String) : DBusSignal(path)
}

@DBusInterfaceName(ITEM_INTERFACE)
interface StatusNotifierItem : DBusInterface {
    fun Activate(x: Int, y: Int)
    fun SecondaryActivate(x: Int, y: Int)
    fun ContextMenu(x: Int, y: Int)
    fun Scroll(delta: Int, orientation: String)

    class NewToolTip(path: String) : DBusSignal(path)

    class NewIcon(path: String) : DBusSignal(path)
}

@DBusInterfaceName(MENU_INTERFACE)
interface DBusMenu : DBusInterface {
    fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): Reply<UInt32, MenuLayout>
    fun GetGroupProperties(ids: List<Int>, propertyNames: List<String>): List<ItemProperties>
    fun GetProperty(id: Int, name: String): Variant<*>
    fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32)
    fun EventGroup(events: List<MenuEvent>): List<Int>
    fun AboutToShow(id: Int): Boolean
    fun AboutToShowGroup(ids: List<Int>): Reply<List<Int>, List<Int>>

    class LayoutUpdated(path: String, revision: UInt32, parent: Int) : DBusSignal(path, revision, parent)
}

@JvmSuppressWildcards
class Pixmap(@field:Position(0) @JvmField val width: Int, @field:Position(1) @JvmField val height: Int, @field:Position(2) @JvmField val data: ByteArray) :
    Struct()

@JvmSuppressWildcards
class ToolTip(
    @field:Position(0) @JvmField val iconName: String,
    @field:Position(1) @JvmField val icon: List<Pixmap>,
    @field:Position(2) @JvmField val title: String,
    @field:Position(3) @JvmField val text: String,
) : Struct()

@JvmSuppressWildcards
class MenuLayout(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val properties: Map<String, Variant<*>>,
    @field:Position(2) @JvmField val children: List<Variant<*>>,
) : Struct()

@JvmSuppressWildcards
class ItemProperties(@field:Position(0) @JvmField val id: Int, @field:Position(1) @JvmField val properties: Map<String, Variant<*>>) : Struct()

@JvmSuppressWildcards
class MenuEvent(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val eventId: String,
    @field:Position(2) @JvmField val data: Variant<*>,
    @field:Position(3) @JvmField val timestamp: UInt32,
) : Struct()

// dbus-java reads tuple member types from the type arguments, not from the fields.
@JvmSuppressWildcards
class Reply<A, B>(@field:Position(0) @JvmField val first: A, @field:Position(1) @JvmField val second: B) : Tuple()
