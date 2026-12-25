@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fresence.card.resources.Res
import app.fresence.card.resources.media_loading
import app.fresence.card.resources.media_not_downloaded
import app.fresence.card.resources.media_unavailable
import app.fresence.card.resources.media_waits_network
import app.fresence.card.tile.label
import app.fresence.uikit.Symbol
import org.jetbrains.compose.resources.stringResource

enum class Outage { NETWORK, SERVER }

@Immutable
data class MediaFetch(val outage: Outage? = null, val photoUnavailable: Boolean = false, val clipUnavailable: Boolean = false)

val LocalMediaFetch = compositionLocalOf { MediaFetch() }

private enum class Fetching { WAITING_NETWORK, WAITING_SERVER, LOADING, FAILED }

private fun MediaFetch.fetching(unavailable: Boolean) = when {
    unavailable -> Fetching.FAILED
    outage == Outage.NETWORK -> Fetching.WAITING_NETWORK
    outage == Outage.SERVER -> Fetching.WAITING_SERVER
    else -> Fetching.LOADING
}

private val FetchMarkInset = 10.dp
private val FetchMarkSize = 18.dp

@Composable
internal fun BoxScope.FetchMark(unavailable: (MediaFetch) -> Boolean, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val fetch = LocalMediaFetch.current
    val fetching = fetch.fetching(unavailable(fetch))
    val description = stringResource(
        when (fetching) {
            Fetching.WAITING_NETWORK, Fetching.WAITING_SERVER -> Res.string.media_waits_network
            Fetching.LOADING -> Res.string.media_loading
            Fetching.FAILED -> Res.string.media_unavailable
        },
    )
    val mark = Modifier.align(Alignment.TopEnd).padding(FetchMarkInset).semantics { contentDescription = description }
    when (fetching) {
        Fetching.WAITING_NETWORK -> Symbol("wifi_off", mark, size = FetchMarkSize, tint = tint)
        Fetching.WAITING_SERVER -> Symbol("cloud_off", mark, size = FetchMarkSize, tint = tint)
        Fetching.FAILED -> Symbol("refresh", mark, size = FetchMarkSize, tint = tint)
        Fetching.LOADING -> CircularProgressIndicator(mark.size(FetchMarkSize - 2.dp), color = tint, strokeWidth = 2.dp, trackColor = Color.Transparent)
    }
}

const val NOT_DOWNLOADED_TAG = "viewer_not_downloaded"

@Composable
internal fun NotDownloadedPill(unavailable: Boolean, modifier: Modifier = Modifier) {
    val outage = LocalMediaFetch.current.outage
    Row(
        modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(24.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            unavailable -> Symbol("refresh", size = FetchMarkSize, tint = Color.White)
            outage == Outage.NETWORK -> Symbol("wifi_off", size = FetchMarkSize, tint = Color.White)
            outage == Outage.SERVER -> Symbol("cloud_off", size = FetchMarkSize, tint = Color.White)
            else -> CircularProgressIndicator(Modifier.size(FetchMarkSize - 2.dp), color = Color.White, strokeWidth = 2.dp, trackColor = Color.Transparent)
        }
        val label = if (unavailable) Res.string.media_unavailable else Res.string.media_not_downloaded
        Text(stringResource(label), color = Color.White, style = MaterialTheme.typography.bodyMedium)
    }
}
