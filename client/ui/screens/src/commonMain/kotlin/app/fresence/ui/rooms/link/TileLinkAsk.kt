package app.fresence.ui.rooms.link

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.card.scene.TileSpot
import app.fresence.model.scene.linkHost
import app.fresence.model.scene.opensUnasked
import app.fresence.model.scene.withOpenedHost
import app.fresence.uikit.attempt
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** [name] is the friend whose tile holds the link. */
internal class LinkQuestion(val address: String, val name: String, val spot: TileSpot, val open: (String) -> Unit) {
    val host: String = linkHost(address)
}

/** The links of friends' tiles: the first opening of a host is asked about. */
@Stable
internal class TileLinkAsk(private val config: () -> Config, private val editConfig: suspend ((Config) -> Config) -> Unit, private val scope: CoroutineScope) {
    var question: LinkQuestion? by mutableStateOf(null)
        private set

    fun tapped(address: String, name: String, spot: TileSpot, open: (String) -> Unit) {
        if (config().opensUnasked(address)) open(address) else question = LinkQuestion(address, name, spot, open)
    }

    fun open() {
        val asked = question ?: return
        question = null
        asked.open(asked.address)
        scope.launch { attempt { editConfig { it.withOpenedHost(asked.address) } } }
    }

    fun cancel() {
        question = null
    }
}
