package app.fresence.desktop.linux

import app.fresence.desktop.MenuLabels
import app.fresence.desktop.TrayPresence
import app.fresence.desktop.tempDir
import app.fresence.ui.platform.AppIcon
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.junit.Assume.assumeTrue
import java.awt.Point
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StatusNotifierTrayTest {
    private val daemon = startBus()
    private val address = daemon.inputStream.bufferedReader().readLine().trim()
    private val host = DBusConnectionBuilder.forAddress(address).build()
    private val registrations = LinkedBlockingQueue<String>()
    private val clicks = LinkedBlockingQueue<Point>()
    private val actions = LinkedBlockingQueue<String>()
    private val watcher = object : StatusNotifierWatcher {
        override fun getObjectPath() = "/StatusNotifierWatcher"
        override fun RegisterStatusNotifierItem(service: String) = registrations.put(service)
    }

    @AfterTest
    fun stopBus() {
        host.close()
        daemon.destroy()
    }

    @Test
    fun registersWithTheWatcherUnderItsBusName() {
        startWatcher()
        tray().use { tray ->
            val service = registrations.poll(5, TimeUnit.SECONDS)
            assertEquals("org.kde.StatusNotifierItem-${ProcessHandle.current().pid()}-1", service)
            awaitTrue { tray.presence.value == TrayPresence.SHOWN }
        }
    }

    @Test
    fun registersAgainWhenTheBarRestarts() {
        startWatcher()
        tray().use { tray ->
            registrations.poll(5, TimeUnit.SECONDS)
            awaitTrue { tray.presence.value == TrayPresence.SHOWN }
            host.releaseBusName("org.kde.StatusNotifierWatcher")
            awaitTrue { tray.presence.value == TrayPresence.MISSING }
            host.requestBusName("org.kde.StatusNotifierWatcher")
            assertEquals(tray.busName, registrations.poll(5, TimeUnit.SECONDS))
            awaitTrue { tray.presence.value == TrayPresence.SHOWN }
        }
    }

    @Test
    fun theIconCountsAsShownAfterABarTooBusyToAnswerTheFirstCall() {
        val busy = object : StatusNotifierWatcher {
            override fun getObjectPath() = "/StatusNotifierWatcher"
            override fun RegisterStatusNotifierItem(service: String) {
                registrations.put(service)
                if (registrations.size == 1) throw DBusExecutionException("still loading")
            }
        }
        host.requestBusName("org.kde.StatusNotifierWatcher")
        host.exportObject(busy)
        tray().use { tray -> awaitTrue { tray.presence.value == TrayPresence.SHOWN } }
    }

    @Test
    fun aBarThatHasNotAnsweredYetIsNotAMissingTray() {
        val loading = object : StatusNotifierWatcher {
            override fun getObjectPath() = "/StatusNotifierWatcher"
            override fun RegisterStatusNotifierItem(service: String): Unit = throw DBusExecutionException("still loading")
        }
        host.requestBusName("org.kde.StatusNotifierWatcher")
        host.exportObject(loading)
        tray().use { tray -> awaitTrue { tray.presence.value == TrayPresence.LOADING } }
    }

    @Test
    fun staysUnregisteredWithoutAWatcher() {
        tray().use { tray -> assertEquals(TrayPresence.MISSING, tray.presence.value) }
    }

    @Test
    fun countsAsShownOnlyOnceABarHostsTheItem() {
        val hostless = object : StatusNotifierWatcher, Properties {
            @Volatile var host = false
            override fun getObjectPath() = "/StatusNotifierWatcher"
            override fun RegisterStatusNotifierItem(service: String) = registrations.put(service)

            @Suppress("UNCHECKED_CAST")
            override fun <A : Any?> Get(interfaceName: String, propertyName: String): A = host as A
            override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) = Unit
            override fun GetAll(interfaceName: String): Map<String, Variant<*>> = mapOf("IsStatusNotifierHostRegistered" to Variant(host))
        }
        host.requestBusName("org.kde.StatusNotifierWatcher")
        host.exportObject(hostless)
        tray().use { tray ->
            assertEquals(tray.busName, registrations.poll(5, TimeUnit.SECONDS))
            awaitTrue { tray.presence.value == TrayPresence.MISSING }
            hostless.host = true
            host.sendMessage(StatusNotifierWatcher.StatusNotifierHostRegistered("/StatusNotifierWatcher"))
            awaitTrue { tray.presence.value == TrayPresence.SHOWN }
        }
    }

    @Test
    fun clickPassesThePointOrNothingWhenTheBarSendsZeros() {
        startWatcher()
        tray().use { tray ->
            val item = host.getRemoteObject(tray.busName, "/StatusNotifierItem", StatusNotifierItem::class.java)
            item.Activate(1800, 12)
            assertEquals(Point(1800, 12), clicks.poll(5, TimeUnit.SECONDS))
            item.Activate(0, 0)
            assertEquals(NO_POINT, clicks.poll(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun exposesIconAndTooltip() {
        startWatcher()
        tray().use { tray ->
            tray.setTooltip("2 online")
            val properties = host.getRemoteObject(tray.busName, "/StatusNotifierItem", Properties::class.java)
                .GetAll("org.kde.StatusNotifierItem")
            assertEquals("Active", properties.getValue("Status").value)
            assertEquals("a(iiay)", properties.getValue("IconPixmap").sig)
            assertTrue((properties.getValue("IconPixmap").value as List<*>).isNotEmpty())
            assertEquals("2 online", (properties.getValue("ToolTip").value as Array<*>)[2])
        }
    }

    @Test
    fun theTrayIconTurnsIntoTheWreathWithAnAmberCentre() {
        startWatcher()
        tray().use { tray ->
            val properties = host.getRemoteObject(tray.busName, "/StatusNotifierItem", Properties::class.java)
            fun centre(): Int {
                val pixmap = (properties.Get<List<*>>("org.kde.StatusNotifierItem", "IconPixmap")).last() as Array<*>
                val size = pixmap[0] as Int
                val bytes = pixmap[2] as List<*>
                val at = (size / 2 * size + size / 2) * 4
                return (1..3).fold(0) { rgb, i -> rgb shl 8 or ((bytes[at + i] as Byte).toInt() and 0xFF) }
            }
            assertEquals(0xFFFFFF, centre(), "the rings have a white centre")
            tray.setIcon(AppIcon.WREATH)
            assertEquals(0xFFB020, centre(), "the wreath has an amber centre")
            tray.setIcon(AppIcon.RINGS)
            assertEquals(0xFFFFFF, centre())
        }
    }

    @Test
    fun menuShowsLabelsAndRunsTheirActions() {
        startWatcher()
        tray().use { tray ->
            tray.setMenu(MenuLabels(open = "Open", quit = "Quit"))
            val menu = host.getRemoteObject(tray.busName, "/MenuBar", DBusMenu::class.java)
            val layout = menu.GetLayout(0, -1, emptyList()).second
            val items = layout.children.map { it.value as Array<*> }
            assertEquals(listOf("Open", "Quit"), items.map { (it[1] as Map<*, *>)["label"].let { label -> (label as Variant<*>).value } })
            menu.Event(items[1][0] as Int, "clicked", Variant(""), UInt32(0))
            assertEquals("quit", actions.poll(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun menuOffersARestartOnlyWhileAnUpdateWaits() {
        startWatcher()
        tray().use { tray ->
            val menu = host.getRemoteObject(tray.busName, "/MenuBar", DBusMenu::class.java)
            fun items() = menu.GetLayout(0, -1, emptyList()).second.children.map { it.value as Array<*> }
            fun labels() = items().map { (it[1] as Map<*, *>)["label"].let { label -> (label as Variant<*>).value } }
            tray.setMenu(MenuLabels(open = "Open", quit = "Quit", restart = "Restart to update"))
            assertEquals(listOf("Open", "Restart to update", "Quit"), labels())
            menu.Event(items()[1][0] as Int, "clicked", Variant(""), UInt32(0))
            assertEquals("restart", actions.poll(5, TimeUnit.SECONDS))
            tray.setMenu(MenuLabels(open = "Open", quit = "Quit"))
            assertEquals(listOf("Open", "Quit"), labels())
        }
    }

    private fun startWatcher() {
        host.requestBusName("org.kde.StatusNotifierWatcher")
        host.exportObject(watcher)
    }

    private fun tray(): StatusNotifierTray = StatusNotifierTray(
        DBusConnectionBuilder.forAddress(address).build(),
        onActivate = { clicks.put(it ?: NO_POINT) },
        onOpen = { actions.put("open") },
        onQuit = { actions.put("quit") },
        onRestart = { actions.put("restart") },
    )

    private fun awaitTrue(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "condition not met in 5s" }
            Thread.sleep(20)
        }
    }

    private companion object {
        val NO_POINT = Point(-1, -1)

        fun startBus(): Process {
            assumeTrue(File("/usr/bin/dbus-daemon").canExecute())
            val socket = tempDir("fresence-bus").resolve("bus")
            return ProcessBuilder("dbus-daemon", "--session", "--nofork", "--print-address", "--address=unix:path=$socket").start()
        }
    }
}
