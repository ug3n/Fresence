package app.fresence.desktop.linux

import app.fresence.client.runtime.Logger
import app.fresence.desktop.anyAway
import app.fresence.desktop.polledLock
import app.fresence.desktop.systemBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant
import kotlin.time.Duration.Companion.seconds

private val COMPOSITOR_LOCK_POLL = 5.seconds
private const val LOGIN_NAME = "org.freedesktop.login1"
private const val LOGIN_PATH = "/org/freedesktop/login1"
private const val LOGIN_MANAGER = "org.freedesktop.login1.Manager"
private const val SESSION_INTERFACE = "org.freedesktop.login1.Session"
private const val CALLER_SESSION_PATH = "/org/freedesktop/login1/session/auto"
private const val LOCKED_HINT = "LockedHint"

internal fun linuxAway(log: Logger): Flow<Boolean> {
    val lock = compositor.screenLock ?: return logindAway(log)
    return anyAway(logindAway(log), polledLock(COMPOSITOR_LOCK_POLL, log, lock))
}

@DBusInterfaceName(LOGIN_MANAGER)
internal interface LoginManager : DBusInterface {
    fun GetSession(sessionId: String): DBusPath

    class PrepareForSleep(path: String, val start: Boolean) : DBusSignal(path, start)
}

internal fun lockedHintIn(interfaceName: String, changed: Map<String, Variant<*>>): Boolean? =
    if (interfaceName == SESSION_INTERFACE) changed[LOCKED_HINT]?.value as? Boolean else null

// GNOME, KDE and other logind-aware lockers set LockedHint; a locker that does not is polled through the compositor.
private fun logindAway(log: Logger): Flow<Boolean> = callbackFlow {
    val locked = MutableStateFlow(false)
    val asleep = MutableStateFlow(false)
    val bus = try {
        systemBus()
    } catch (e: Exception) {
        log.info("desktop_away_logind_unavailable", cause = e)
        close()
        return@callbackFlow
    }
    val handlers = try {
        val manager = bus.getRemoteObject(LOGIN_NAME, LOGIN_PATH, LoginManager::class.java)
        val callerSession = bus.getRemoteObject(LOGIN_NAME, CALLER_SESSION_PATH, Properties::class.java)
        val sessionPath = manager.GetSession(callerSession.Get<String>(SESSION_INTERFACE, "Id")).path
        val session = bus.getRemoteObject(LOGIN_NAME, sessionPath, Properties::class.java)
        listOf(
            bus.addSigHandler(Properties.PropertiesChanged::class.java, session) { signal ->
                lockedHintIn(signal.interfaceName, signal.propertiesChanged)?.let { locked.value = it }
            },
            bus.addSigHandler(LoginManager.PrepareForSleep::class.java, manager) { asleep.value = it.start },
        ).also { locked.value = session.Get(SESSION_INTERFACE, LOCKED_HINT) }
    } catch (e: Exception) {
        log.info("desktop_away_logind_unavailable", cause = e)
        bus.close()
        close()
        return@callbackFlow
    }
    launch { combine(locked, asleep, Boolean::or).collect { send(it) } }
    awaitClose {
        handlers.forEach(AutoCloseable::close)
        bus.close()
    }
}.flowOn(Dispatchers.IO)
