package app.fresence.ui.media

import app.fresence.model.MediaId
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal val UNDO_WINDOW: Duration = 5.seconds

class PostRemovals internal constructor(publish: () -> Unit, private val onHidden: (MediaId) -> Unit, private val send: (MediaId) -> Unit) {
    var hidden by Published(emptySet<MediaId>(), publish)
        private set

    internal fun start(media: MediaId) {
        if (media in hidden) return
        hidden += media
        onHidden(media)
        send(media)
    }

    internal fun refused(media: MediaId) {
        hidden -= media
    }

    internal fun keepOnly(posts: Set<MediaId>) {
        hidden = hidden.intersect(posts)
    }
}

internal class Published<T>(private var value: T, private val publish: () -> Unit) : ReadWriteProperty<Any?, T> {
    override fun getValue(thisRef: Any?, property: KProperty<*>): T = value

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        if (this.value == value) return
        this.value = value
        publish()
    }
}
