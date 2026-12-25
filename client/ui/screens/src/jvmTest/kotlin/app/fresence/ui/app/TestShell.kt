package app.fresence.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import app.fresence.demo.DemoClock
import app.fresence.model.RoomId
import app.fresence.ui.media.PostRequest
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.platform.Platform
import app.fresence.ui.room.warmEditorStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.time.Clock

@Composable
fun TestShell(
    state: AppState,
    platform: Platform,
    actions: CoroutineScope,
    computer: Boolean,
    modifier: Modifier = Modifier,
    mediaWatches: Flow<MediaTarget> = emptyFlow(),
    roomOpens: Flow<RoomId> = emptyFlow(),
    editCards: Flow<Unit> = emptyFlow(),
    clock: Clock = retain { DemoClock() },
    links: Flow<IncomingLink> = emptyFlow(),
    postRequests: Flow<PostRequest> = emptyFlow(),
    onDemo: (() -> Unit)? = null,
    warmEditor: suspend () -> Unit = ::warmEditorStrings,
) {
    val owner = retain {
        val store = clearingAtEnd(ViewModelStore())
        object : ViewModelStoreOwner {
            override val viewModelStore = store
        }
    }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
        Shell(state, platform, actions, computer, modifier, mediaWatches, roomOpens, editCards, clock, links, postRequests, onDemo, warmEditor)
    }
}
