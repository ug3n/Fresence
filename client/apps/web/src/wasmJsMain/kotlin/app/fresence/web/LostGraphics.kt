package app.fresence.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.EventInit
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.EventTarget
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val CONTEXT_LOST = "webglcontextlost"
private const val VISIBILITY_CHANGE = "visibilitychange"
private val TooSoon = 20.seconds

internal var graphicsLost = false
    private set

/** Compose cannot draw again after the browser drops its WebGL context (https://youtrack.jetbrains.com/issue/CMP-10898). */
@Composable
internal fun ReloadOnLostGraphics(app: HTMLElement) {
    DisposableEffect(app) {
        val started = TimeSource.Monotonic.markNow()
        val onLost: (Event) -> Unit = {
            graphicsLost = true
            if (started.elapsedNow() < TooSoon) reportBroken() else reloadOnceVisible()
        }
        val root = checkNotNull(composeRoot(app)) { "Compose moved its canvas, a lost WebGL context would go unnoticed" }
        root.addEventListener(CONTEXT_LOST, onLost, true)
        onDispose { root.removeEventListener(CONTEXT_LOST, onLost, true) }
    }
}

private fun composeRoot(app: HTMLElement): EventTarget? = js("[app, ...app.querySelectorAll('*')].find(element => element.shadowRoot)?.shadowRoot")

private fun reloadOnceVisible() {
    if (!documentHidden()) return window.location.reload()
    document.addEventListener(VISIBILITY_CHANGE, { if (!documentHidden()) window.location.reload() })
}

private fun reportBroken() {
    window.dispatchEvent(Event("unhandledrejection", EventInit()))
}

private fun documentHidden(): Boolean = js("document.hidden")
