@file:Suppress(
    "ktlint:compose:compositionlocal-allowlist",
    "ktlint:compose:lambda-param-in-effect",
    "ktlint:compose:multiple-emitters-check",
    "ktlint:standard:max-line-length",
)

package app.fresence.media

sealed interface ViewerPhase {
    val fullScreen: Boolean

    val showing: Boolean get() = fullScreen && this !is Closing

    val settledOnScreen: Boolean get() = this is Open || this is Paging

    val takesPaging: Boolean get() = this !is Opening

    data object Closed : ViewerPhase {
        override val fullScreen = false
    }

    data class Opening(val page: Int) : ViewerPhase {
        override val fullScreen = true
    }

    data class Open(val page: Int) : ViewerPhase {
        override val fullScreen = true
    }

    data class Paging(val from: Int, val to: Int) : ViewerPhase {
        override val fullScreen = true
    }

    data class Closing(val page: Int, val dragged: Boolean) : ViewerPhase {
        override val fullScreen = true
    }
}

sealed interface ViewerEvent {
    data class OpenAsked(val page: Int) : ViewerEvent
    data class PageMoving(val to: Int) : ViewerEvent
    data class PageSettled(val page: Int) : ViewerEvent
    data class CloseAsked(val dragged: Boolean) : ViewerEvent
    data object Landed : ViewerEvent
}

fun ViewerPhase.on(event: ViewerEvent): ViewerPhase = when (event) {
    is ViewerEvent.OpenAsked -> when (this) {
        ViewerPhase.Closed -> ViewerPhase.Opening(event.page)
        is ViewerPhase.Closing -> ViewerPhase.Opening(page)
        else -> this
    }
    is ViewerEvent.PageMoving -> when (this) {
        is ViewerPhase.Opening -> copy(page = event.to)
        is ViewerPhase.Open -> if (event.to == page) this else ViewerPhase.Paging(page, event.to)
        is ViewerPhase.Paging -> if (event.to == from) ViewerPhase.Open(from) else copy(to = event.to)
        else -> this
    }
    is ViewerEvent.PageSettled -> when (this) {
        is ViewerPhase.Open, is ViewerPhase.Paging -> ViewerPhase.Open(event.page)
        is ViewerPhase.Opening -> copy(page = event.page)
        is ViewerPhase.Closing -> copy(page = event.page)
        ViewerPhase.Closed -> this
    }
    is ViewerEvent.CloseAsked -> when (this) {
        is ViewerPhase.Opening -> ViewerPhase.Closing(page, event.dragged)
        is ViewerPhase.Open -> ViewerPhase.Closing(page, event.dragged)
        is ViewerPhase.Paging -> ViewerPhase.Closing(to, event.dragged)
        else -> this
    }
    ViewerEvent.Landed -> when (this) {
        is ViewerPhase.Opening -> ViewerPhase.Open(page)
        is ViewerPhase.Closing -> ViewerPhase.Closed
        else -> this
    }
}
