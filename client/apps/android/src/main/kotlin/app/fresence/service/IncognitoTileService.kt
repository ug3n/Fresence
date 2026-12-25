package app.fresence.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.fresence.R
import app.fresence.app
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class IncognitoTileService : TileService() {
    private val tasks = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null

    override fun onStartListening() {
        watching = tasks.launch {
            app.runs.flatMapLatest { it.core.model }.map { it.incognitoMode() }.distinctUntilChanged().collect(::render)
        }
    }

    override fun onStopListening() {
        watching?.cancel()
        watching = null
    }

    override fun onClick() {
        app.actions.launch { toggleIncognito() }
    }

    override fun onDestroy() {
        tasks.cancel()
        super.onDestroy()
    }

    private fun render(mode: IncognitoMode) {
        val tile = qsTile ?: return
        tile.state = when (mode) {
            IncognitoMode.Hidden -> Tile.STATE_ACTIVE
            IncognitoMode.Visible -> Tile.STATE_INACTIVE
            IncognitoMode.Unavailable -> Tile.STATE_UNAVAILABLE
        }
        tile.label = getString(R.string.tile_incognito)
        tile.subtitle = getString(
            when (mode) {
                IncognitoMode.Hidden -> R.string.tile_incognito_hidden
                IncognitoMode.Visible -> R.string.tile_incognito_visible
                IncognitoMode.Unavailable -> R.string.tile_incognito_unavailable
            },
        )
        tile.updateTile()
    }
}
