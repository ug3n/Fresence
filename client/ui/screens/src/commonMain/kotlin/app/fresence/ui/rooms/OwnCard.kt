package app.fresence.ui.rooms

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.layer.NameField
import app.fresence.ui.onboarding.FirstAccount
import app.fresence.ui.platform.Platform

// pencil: false while the hold menu's handle stands in for the name's own pencil.
typealias OwnNameSlot = @Composable (pencil: Boolean) -> Unit

// What the home puts on the own card: the name field in its header and, on the first home, the sets to try on.
@Immutable
class OwnCard internal constructor(val name: OwnNameSlot?, val tryOn: CardTryOn?, internal val arrival: HomeArrival?) {
    constructor(name: OwnNameSlot? = null, tryOn: CardTryOn? = null) : this(name, tryOn, null)
}

@Composable
internal fun rememberOwnCard(
    ui: RoomsUiState,
    actions: RoomsActions,
    start: HomeStart?,
    platform: Platform,
    nameField: NameField,
    arrival: HomeArrival,
): OwnCard {
    val live by rememberUpdatedState(ui)
    val name: OwnNameSlot = remember(actions, start, nameField) {
        { pencil ->
            live.own?.let { OwnName(it.card.name.value, live.renamable, nameField, pencil, actions::rename) }
                ?: start?.let { FirstName(it.account, nameField, pencil) }
        }
    }
    val tryOn = rememberOwnTryOn(ui, actions, start, platform)
    return remember(name, tryOn, arrival) { OwnCard(name, tryOn, arrival) }
}

@Composable
private fun FirstName(account: FirstAccount, nameField: NameField, pencil: Boolean) {
    val first by account.ui.collectAsStateWithLifecycle()
    if (!first.done) OwnName(first.name, first.name == account.generated, nameField, pencil, account::rename)
}
