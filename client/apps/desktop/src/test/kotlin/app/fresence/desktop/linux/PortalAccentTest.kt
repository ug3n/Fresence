package app.fresence.desktop.linux

import androidx.compose.ui.graphics.Color
import app.fresence.desktop.keyring.startPrivateBus
import app.fresence.desktop.tempDir
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.types.Variant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

private fun rgb(r: Double, g: Double, b: Double) = Variant<Any>(arrayOf<Any>(r, g, b), "(ddd)")

private class FakePortal(private val accent: Variant<*>) : PortalSettings {
    override fun readOne(namespace: String, key: String): Variant<*> {
        require(namespace == APPEARANCE && key == ACCENT_KEY)
        return accent
    }

    override fun getObjectPath() = PORTAL_PATH
}

class PortalAccentTest {
    private val bus = startPrivateBus(tempDir())
    private val service = connect()

    private fun connect() = DBusConnectionBuilder.forAddress(bus.second).withShared(false).build()

    @AfterTest
    fun stop() {
        service.close()
        bus.first.destroy()
    }

    @Test
    fun theAccentOfThePortalIsFollowedUntilItIsUnset() = runBlocking {
        service.requestBusName(PORTAL_NAME)
        service.exportObject(FakePortal(rgb(1.0, 0.0, 0.0)))
        val seen = Channel<Color?>(Channel.UNLIMITED)
        val job = launch { portalAccent(::connect).colors().collect { seen.send(it) } }
        suspend fun next() = withTimeout(10.seconds) { seen.receive() }
        fun announce(value: Variant<*>) = service.sendMessage(PortalSettings.SettingChanged(PORTAL_PATH, APPEARANCE, ACCENT_KEY, value))

        assertEquals(Color.Red, next())
        announce(rgb(0.0, 0.0, 1.0))
        assertEquals(Color.Blue, next())
        announce(rgb(-1.0, -1.0, -1.0))
        assertEquals(null, next())
        job.cancel()
    }
}
