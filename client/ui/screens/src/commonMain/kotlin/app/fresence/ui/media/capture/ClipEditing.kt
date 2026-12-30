package app.fresence.ui.media.capture

import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.clip.ClipEditor

// The post of this clip is held: it is neither sent nor listed until the editor is left.
@Stable
class ClipEditing(val key: ShotKey, video: VideoFile, internal val maker: ClipMaker, cover: ImageBitmap? = null) {
    val editor = ClipEditor(ClipTake(video.file, video.length, cover = cover))
    internal var sendAsked = false
}
