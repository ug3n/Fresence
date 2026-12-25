@file:Suppress(
    "ktlint:compose:compositionlocal-allowlist",
    "ktlint:compose:lambda-param-in-effect",
    "ktlint:compose:multiple-emitters-check",
    "ktlint:standard:max-line-length",
)

package app.fresence.media

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class NeighbourClip {
    var id: String? = null
        private set
    var player by mutableStateOf<ClipPlayer?>(null)
        private set

    fun prepare(id: String, file: String) {
        if (this.id == id && player?.file == file) return
        release()
        this.id = id
        player = Leases.player(file)
    }

    fun take(id: String, file: String): ClipPlayer? {
        if (this.id != id) return null
        val held = player?.takeIf { it.file == file }
        if (held == null) release() else forget()
        return held
    }

    fun release() {
        player?.release()
        forget()
    }

    private fun forget() {
        id = null
        player = null
    }
}
