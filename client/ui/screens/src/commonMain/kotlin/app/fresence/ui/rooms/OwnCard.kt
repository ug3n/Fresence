package app.fresence.ui.rooms

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.tile.OwnPostActions
import app.fresence.ui.layer.NameField
import app.fresence.ui.onboarding.FirstAccount
import app.fresence.ui.platform.Platform
import kotlinx.coroutines.flow.StateFlow

// pencil: false while the hold menu's handle stands in for the name's own pencil.
typealias OwnNameSlot = @Composable (pencil: Boolean) -> Unit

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

// The room's posts as the own card's pill viewer needs them: they hold a delete of the shown post until [close] has run.
interface OwnCardPosts {
    val cardActions: StateFlow<OwnPostActions>

    fun viewOnCard(post: String, close: () -> Unit)

    fun closeViewer()
}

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
    val name: OwnNameSlot = remember(actions, start, nameField) {
        { pencil ->
            live.own?.let { OwnName(it.card.name.value, live.renamable, nameField, pencil, actions::rename) }
                ?: start?.let { FirstName(it.account, nameField, pencil) }
        }
    }
    val tryOn = rememberOwnTryOn(ui, actions, start, platform)
    return remember(name, tryOn, arrival, posts) { OwnCard(name, tryOn, arrival, posts) }
}

@Composable
private fun FirstName(account: FirstAccount, nameField: NameField, pencil: Boolean) {
    val first by account.ui.collectAsStateWithLifecycle()
    if (!first.done) OwnName(first.name, first.name == account.generated, nameField, pencil, account::rename)
}
