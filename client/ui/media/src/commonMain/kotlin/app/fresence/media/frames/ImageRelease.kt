package app.fresence.media.frames

// Decides when a decoder image goes back to the decoder. The GPU samples a drawn image until the window frame that
// drew it has rendered, and the decoder rewrites a handed-back buffer at once, so a drawn image is handed back only
// once a window frame that started after its successor was drawn has rendered.
internal class ImageRelease(private val heldLimit: Int) {
    private class Entry(val seq: Int) {
        var drawn = false
        var supersededAt: Long? = null
    }

    private val entries = ArrayList<Entry>()
    private var newestDrawn = -1

    fun acquired(seq: Int) {
        entries += Entry(seq)
    }

    // The decoder has no free image to write into past the limit, so the oldest goes back even though it may still be sampled.
    fun makeRoom(): List<Int> {
        val forced = ArrayList<Int>()
        while (entries.size >= heldLimit) forced += entries.removeAt(0).seq
        return forced
    }

    fun drawn(seq: Int, at: Long): List<Int> {
        if (seq <= newestDrawn) return emptyList()
        val entry = entries.firstOrNull { it.seq == seq } ?: return emptyList()
        entry.drawn = true
        entries.firstOrNull { it.seq == newestDrawn }?.supersededAt = at
        newestDrawn = seq
        val unseen = entries.filter { it.seq < seq && !it.drawn }
        entries.removeAll(unseen)
        return unseen.map { it.seq }
    }

    fun clear() {
        entries.clear()
        newestDrawn = -1
    }

    fun rendered(startedAt: Long): List<Int> {
        val done = entries.filter { entry -> entry.supersededAt?.let { it < startedAt } == true }
        entries.removeAll(done)
        return done.map { it.seq }
    }
}
