package app.fresence.ui.media

import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal val UNDO_WINDOW: Duration = 5.seconds

class Removal(val media: MediaId, val kind: MediaKind)

class PostRemovals internal constructor(publish: () -> Unit, private val onHidden: (MediaId) -> Unit, private val send: (MediaId) -> Unit) {
    var hidden by Published(emptySet<MediaId>(), publish)
        private set
    private var asked by Published<Removal?>(null, publish)
    private var offersUndo = false

    val undoable: Removal? get() = asked?.takeIf { it.media in hidden }

    internal fun start(media: MediaId, kind: MediaKind) {
        finish()
        hide(media)
        if (offersUndo) asked = Removal(media, kind) else send(media)
    }

    internal fun again(media: MediaId) {
        if (media in hidden) return
        hide(media)
        send(media)
    }

    fun offerUndo(offered: Boolean) {
        offersUndo = offered
        if (!offered) finish()
    }

    fun undo(undone: Removal) {
        if (asked !== undone) return
        asked = null
        hidden -= undone.media
    }

    fun finish(ended: Removal? = asked) {
        if (ended == null || asked !== ended) return
        asked = null
        if (ended.media in hidden) send(ended.media)
    }

    internal fun refused(media: MediaId) {
        hidden -= media
    }

    internal fun keepOnly(posts: Set<MediaId>) {
        hidden = hidden.intersect(posts)
    }

    private fun hide(media: MediaId) {
        hidden += media
        onHidden(media)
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
