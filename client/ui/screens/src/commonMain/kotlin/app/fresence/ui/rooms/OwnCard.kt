package app.fresence.ui.rooms

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.tile.OwnPostActions
import app.fresence.ui.layer.NameField
import app.fresence.ui.onboarding.FirstAccount
import app.fresence.ui.platform.Platform
import app.fresence.ui.room.NameEdit
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.flow.StateFlow

// pencil: false while the hold menu's handle stands in for the name's own pencil.
typealias OwnNameSlot = @Composable (edit: NameEdit, pencil: Boolean) -> Unit

// What the home puts on the own card: the name field in its header and, on the first home, the sets to try on.
@Immutable
class OwnCard internal constructor(
    val name: OwnNameSlot?,
    val tryOn: CardTryOn?,
    internal val arrival: HomeArrival?,
    internal val posts: OwnCardPosts? = null,
) {
    constructor(name: OwnNameSlot? = null, tryOn: CardTryOn? = null) : this(name, tryOn, null)
}

// The room's posts as the own card's pill viewer needs them: they hold a delete of the last shown post until the viewer has closed.
interface OwnCardPosts {
    val cardActions: StateFlow<OwnPostActions>
    val removed: StateFlow<Set<String>>

    fun viewOnCard(post: String, viewer: CardViewer)

    fun closeViewer()
}

class CardViewer(val shown: () -> Set<String>, val close: () -> Unit)

@Immutable
data class RoomPosts(val own: OwnCardPosts? = null, val layer: @Composable BoxScope.() -> Unit)

@Composable
internal fun rememberOwnCard(
    ui: RoomsUiState,
    actions: RoomsActions,
    start: HomeStart?,
    platform: Platform,
    nameField: NameField,
    arrival: HomeArrival,
    posts: OwnCardPosts?,
): OwnCard {
    val live by rememberUpdatedState(ui)
    LaunchedEffect(actions, nameField) { snapshotFlow { nameField.focused }.collect { actions.naming(it) } }
    val name: OwnNameSlot = remember(actions, start, nameField) {
        { edit, pencil ->
            val source = live.own?.let { NameSource(it.card.name.value, live.renamable, actions::rename) }
                ?: start?.let { firstNameSource(it.account) }
            source?.let { OwnName(it.name, it.renamable, nameField, pencil, edit, it.rename) }
        }
    }
    val tryOn = rememberOwnTryOn(ui, actions, start, platform)
    return remember(name, tryOn, arrival, posts) { OwnCard(name, tryOn, arrival, posts) }
}

private class NameSource(val name: String, val renamable: Boolean, val rename: (String) -> Unit)

@Composable
private fun firstNameSource(account: FirstAccount): NameSource? {
    val first by account.ui.collectAsStateWithLifecycle()
    return if (first.done) null else NameSource(first.name, first.name == account.generated, account::rename)
}
