package app.fresence.ui.rooms

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.fresence.card.tile.DrawnRims
import app.fresence.card.tile.ShareAction
import app.fresence.card.tile.ShareReply
import app.fresence.card.tile.mimeType
import app.fresence.model.MediaId
import app.fresence.model.MediaPosting
import app.fresence.model.MediaState
import app.fresence.ui.platform.MediaShare
import app.fresence.ui.platform.MediaShared
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberAnswer
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

// Paths of the posts live in the model, by post id in hex, as the agent keeps them on disk. RoomsState holds it, so a recomposition or a room switch reads nothing twice.
class MediaFiles(private val agent: MediaPosting, private val scope: CoroutineScope, private val local: LocalMedia? = null) {
    private val paths = mutableStateMapOf<String, String>()
    private val gone = mutableStateMapOf<String, Unit>()
    private val lent = mutableStateMapOf<String, String>()
    private val onScreen = mutableMapOf<String, Set<MediaId>>()
    private val askedLocal = HashSet<String>()
    val drawnRims = DrawnRims()
    var share: MediaShare? by mutableStateOf(null)

    init {
        follow(agent.model.value.media)
        scope.launch { agent.model.map { it.media }.distinctUntilChanged().collect(::follow) }
    }

    fun file(post: String): String? = paths[post] ?: lent[post]

    fun unavailable(post: String): Boolean = post in gone

    // Posts that exist only on this device, the sample friends' ones: the agent never hears of them.
    internal fun lend(post: String, path: String) {
        lent[post] = path
    }

    fun returnLent() {
        lent.clear()
        askedLocal.clear()
    }

    // The posts a card shows now: the agent fetches them first, the device-only ones come from the local source.
    fun show(card: String, posts: Set<MediaId>) {
        if (posts.isEmpty()) onScreen.remove(card) else onScreen[card] = posts
        val shown = onScreen.values.flatMapTo(HashSet()) { it }
        val (mine, theirs) = shown.partition { local?.kindOf(it) != null }
        for (post in mine) fetchLocal(post)
        agent.mediaOnScreen(theirs.filterTo(HashSet()) { it.bytes.hex() !in lent })
    }

    private fun fetchLocal(post: MediaId) {
        val source = local ?: return
        val key = post.bytes.hex()
        val kind = source.kindOf(post) ?: return
        if (key in lent || !askedLocal.add(key)) return
        scope.launch { source.file(post, kind)?.let { lend(key, it) } }
    }

    fun hide(card: String) = show(card, emptySet())

    private fun follow(media: MediaState) {
        val files = media.files.mapKeys { it.key.bytes.hex() }
        paths.keys.retainAll(files.keys)
        for ((post, path) in files) if (paths[post] != path) paths[post] = path
        val missing = media.unavailable.mapTo(HashSet()) { it.bytes.hex() }
        gone.keys.retainAll(missing)
        for (post in missing) if (post !in gone) gone[post] = Unit
    }
}

interface LocalMedia {
    fun kindOf(post: MediaId): Kind?

    suspend fun file(post: MediaId, kind: Kind): String?
}

private const val SHARE_KEY = "share_media"
private val REPLY_HOLD = 2.seconds

@Composable
fun rememberMediaShare(share: MediaShare?): ShareAction? {
    if (share == null) return null
    val runner = LocalRunner.current
    val reply = rememberAnswer<ShareReply> { REPLY_HOLD }
    return remember(share, runner, reply) {
        val send = { file: String, mime: String ->
            runner.runOnce(SHARE_KEY, { share.share(file, mime) }) { shared ->
                when (shared) {
                    MediaShared.COPIED -> reply.show(ShareReply.COPIED)
                    MediaShared.SAVED -> reply.show(ShareReply.SAVED)
                    MediaShared.SENT, MediaShared.CANCELLED -> reply.clear()
                }
            }
            Unit
        }
        ShareAction(reply, share.copies, send) { item -> item.file?.let { send(it, item.mimeType) } }
    }
}
