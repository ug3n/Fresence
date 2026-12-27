package app.fresence.card.tile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.media.FriendPosts
import app.fresence.uikit.theme.SettleValue

@Stable
class PostRingEntry(val name: () -> String, val presence: () -> String? = { null }, val avatar: @Composable (Dp) -> Unit) {
    var origin by mutableStateOf(Rect.Zero)
        internal set
    var hosted by mutableStateOf(false)
        internal set
    internal var request by mutableIntStateOf(0)
        private set
    internal var move: SettleValue? = null
    internal var onClosed: () -> Unit = {}
    var posts by mutableStateOf<FriendPosts?>(null)
        internal set
    val progress get() = move?.value ?: 0f
    val target get() = move?.target ?: 0f
    val running get() = move?.running == true
    var drawn = Rect.Zero
        internal set
    val coversSource get() = hosted && (target != 0f || progress != 0f)
    val dim get() = progress.coerceIn(0f, 1f).let { it * it * it }

    fun open(from: Rect? = null) {
        if (from != null) origin = from
        request++
    }
}

const val POST_RING_NAME = "post_ring_name"
const val POST_RING_AGE = "post_ring_age"
internal val RingAvatar = 40.dp
