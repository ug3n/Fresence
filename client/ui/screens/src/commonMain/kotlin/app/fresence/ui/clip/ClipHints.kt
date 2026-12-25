package app.fresence.ui.clip

data class ClipHints(val tried: Int = 0) {
    companion object {
        val Learned = ClipHints(tried = 1)
    }
}
