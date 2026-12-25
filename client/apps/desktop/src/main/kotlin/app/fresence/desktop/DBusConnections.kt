package app.fresence.desktop

import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder

internal fun sessionBus(shared: Boolean = false): DBusConnection = DBusConnectionBuilder.forSessionBus().withShared(shared).build()

internal fun systemBus(): DBusConnection = DBusConnectionBuilder.forSystemBus().withShared(false).build()
