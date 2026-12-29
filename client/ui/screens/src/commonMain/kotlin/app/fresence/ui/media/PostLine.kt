package app.fresence.ui.media

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf

@Stable
class PostLine {
    private val waiting = mutableStateListOf<PostRequest>()
    val head: PostRequest? get() = waiting.firstOrNull()
    val newest: PostRequest? get() = waiting.lastOrNull()

    fun add(request: PostRequest) {
        waiting.removeAll { it !is PostRequest.Share }
        val last = newest as? PostRequest.Share
        val behind = if (request is PostRequest.Share && last != null) request.behind(last) else request
        waiting.add(behind)
    }

    private fun PostRequest.Share.behind(last: PostRequest.Share): PostRequest {
        val sharedAgain = !inTurn && media == last.media
        if (sharedAgain) waiting.remove(last)
        return PostRequest.Share(media, inTurn = !sharedAgain || last.inTurn)
    }

    fun handled(request: PostRequest) {
        waiting.remove(request)
    }

    fun menuClosed(ui: PostUiState) {
        if (ui.full || ui.blocked && head !is PostRequest.Share) giveUp()
    }

    fun giveUp() = waiting.clear()
}
