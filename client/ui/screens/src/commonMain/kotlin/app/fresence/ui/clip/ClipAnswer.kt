package app.fresence.ui.clip

import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clip_denied
import app.fresence.ui.resources.clip_failed
import app.fresence.ui.resources.clip_open_failed
import app.fresence.ui.resources.media_pick_failed
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// What the media button says for a moment: a failed recording, a missing permission or a photo or file it could not take.
data class ClipAnswer(val text: StringResource, val hold: Duration, val locked: Boolean = false) {
    companion object {
        val FAILED = ClipAnswer(Res.string.clip_failed, 4.seconds)
        val DENIED = ClipAnswer(Res.string.clip_denied, 6.seconds)
        val PICK_FAILED = ClipAnswer(Res.string.media_pick_failed, 4.seconds)
        val VIDEO_UNREADABLE = ClipAnswer(Res.string.clip_open_failed, 6.seconds)

        fun refused(text: StringResource) = ClipAnswer(text, 6.seconds)

        fun locked(text: StringResource) = ClipAnswer(text, 4.seconds, locked = true)
    }
}
