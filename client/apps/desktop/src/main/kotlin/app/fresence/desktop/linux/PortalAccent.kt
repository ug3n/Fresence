package app.fresence.desktop.linux

import androidx.compose.ui.graphics.Color
import app.fresence.client.runtime.Logger
import app.fresence.desktop.ProcessLog
import app.fresence.desktop.os.AccentSource
import app.fresence.desktop.sessionBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusMemberName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant

internal const val PORTAL_NAME = "org.freedesktop.portal.Desktop"
internal const val PORTAL_PATH = "/org/freedesktop/portal/desktop"
internal const val APPEARANCE = "org.freedesktop.appearance"
internal const val ACCENT_KEY = "accent-color"

@DBusInterfaceName("org.freedesktop.portal.Settings")
internal interface PortalSettings : DBusInterface {
    @DBusMemberName("ReadOne")
    fun readOne(namespace: String, key: String): Variant<*>

    class SettingChanged(path: String, val namespace: String, val key: String, val value: Variant<*>) : DBusSignal(path, namespace, key, value)
}

// The portal spec: sRGB doubles (ddd), and anything out of 0..1 means no accent is set.
internal fun portalColor(value: Any?): Color? {
    val parts = (value as? Array<*>)?.asList() ?: value as? List<*> ?: return null
    val rgb = parts.filterIsInstance<Double>().filter { it in 0.0..1.0 }
    if (rgb.size != 3) return null
    return Color(rgb[0].toFloat(), rgb[1].toFloat(), rgb[2].toFloat())
}

internal fun portalAccent(connect: () -> DBusConnection = { sessionBus() }, log: Logger = ProcessLog) = AccentSource {
    callbackFlow {
        connect().use { bus ->
            val changes = bus.addSigHandler(PortalSettings.SettingChanged::class.java) {
                if (it.namespace == APPEARANCE && it.key == ACCENT_KEY) trySend(portalColor(it.value.value))
            }
            changes.use {
                try {
                    val portal = bus.getRemoteObject(PORTAL_NAME, PORTAL_PATH, PortalSettings::class.java)
                    send(portalColor(portal.readOne(APPEARANCE, ACCENT_KEY).value))
                } catch (e: DBusExecutionException) {
                    log.info("desktop_accent_portal_silent", cause = e)
                }
                awaitClose()
            }
        }
    }.flowOn(Dispatchers.IO)
}
