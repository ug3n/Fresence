package app.fresence.uikit.snapshot

internal actual inline fun <T> locked(lock: Any, block: () -> T): T = synchronized(lock, block)
