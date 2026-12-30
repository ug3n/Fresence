@file:Suppress("ktlint:compose:mutable-state-autoboxing")

package app.fresence.web

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.scene.LivingTiles
import app.fresence.card.scene.LocalLivingTiles
import app.fresence.card.tile.WidgetTile
import app.fresence.model.DeviceId
import app.fresence.model.MemberCard
import app.fresence.model.PersonCardView
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.ui.editor.unbound
import app.fresence.ui.offer.ticketTint
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.demo_pack_about
import app.fresence.ui.resources.demo_pack_broken
import app.fresence.ui.resources.demo_pack_landing
import app.fresence.ui.resources.demo_pack_title
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalSymbolFamily
import app.fresence.uikit.OutlinedButton
import app.fresence.uikit.rememberTicker
import app.fresence.uikit.theme.FresenceTheme
import app.fresence.uikit.theme.bundledFontsLoaded
import app.fresence.uikit.theme.preloadedSymbols
import fresence.content.v1.Pack
import kotlinx.browser.window
import kotlinx.coroutines.await
import org.jetbrains.compose.resources.stringResource
import kotlin.io.encoding.Base64
import kotlin.js.Promise
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant

private const val PACK_HASH = "#pack="
private const val CARD_ONLY_QUERY = "?card"
private const val PACK_CODE_LENGTH = 22
private const val LANDING = "/"
private const val OWNER_NAME = "Theo"

// Must match the HKDF labels in client/engine/core/src/main/kotlin/app/fresence/client/crypto/Pack.kt.
private const val PACK_ID_LABEL = "fresence/pack/id/v1"
private const val PACK_ENC_LABEL = "fresence/pack/enc/v1"

private val WideLayout = 720.dp
private val StoryWidth = 340.dp
private val CardMaxWidth = 420.dp
private val TileGap = 8.dp

private fun downloadPackJs(code: String, idLabel: String, encLabel: String): Promise<JsString> = js(
    """(async () => {
  const bytes = (s) => { const b = s.replace(/-/g, '+').replace(/_/g, '/'); return Uint8Array.from(atob(b + '='.repeat((4 - b.length % 4) % 4)), (c) => c.charCodeAt(0)); };
  const base = await crypto.subtle.importKey('raw', bytes(code), 'HKDF', false, ['deriveBits', 'deriveKey']);
  const hkdf = (info) => ({ name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(0), info: new TextEncoder().encode(info) });
  const id = new Uint8Array(await crypto.subtle.deriveBits(hkdf(idLabel), base, 256));
  const key = await crypto.subtle.deriveKey(hkdf(encLabel), base, { name: 'AES-GCM', length: 256 }, false, ['decrypt']);
  const response = await fetch('/fresence.catalog.v1.PackService/GetPack', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ packId: btoa(String.fromCharCode(...id)) }),
  });
  if (!response.ok) throw new Error('pack_download_failed ' + response.status);
  const blob = bytes((await response.json()).ciphertext.replace(/\+/g, '-').replace(/\//g, '_'));
  const plain = new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: blob.subarray(0, 12) }, key, blob.subarray(12)));
  return btoa(String.fromCharCode(...plain));
})()""",
)

// join.html listens for this message to size its iframe and paint the ticket around the card.
@Suppress("ktlint:standard:max-line-length")
private fun postCard(height: Int, fill: String, content: String, detail: String, perforation: String): Unit = js(
    "window.parent.postMessage({ type: 'fresence_card', height: height, fill: fill, content: content, detail: detail, perforation: perforation }, window.location.origin)",
)

private fun Color.css(): String = "rgba(${(red * 255).roundToInt()}, ${(green * 255).roundToInt()}, ${(blue * 255).roundToInt()}, $alpha)"

internal fun isPackHash(hash: String): Boolean = hash.startsWith(PACK_HASH)

internal fun packCodeInHash(hash: String): String? = hash.takeIf { it.startsWith(PACK_HASH) }?.removePrefix(PACK_HASH)?.takeIf { it.length == PACK_CODE_LENGTH }

internal fun openPackPlaintext(plaintext: ByteArray): Pack? = try {
    Pack.ADAPTER.decode(plaintext).takeIf { pack -> pack.layout?.let { it.row.isNotEmpty() || it.detail.isNotEmpty() } == true }
} catch (e: Exception) {
    println("pack_preview_decode_failed error=${e.message}")
    null
}

internal suspend fun openSharedPack(code: String): Pack? = try {
    val plain = Base64.decode(downloadPackJs(code, PACK_ID_LABEL, PACK_ENC_LABEL).await<JsString>().toString())
    openPackPlaintext(plain)
} catch (e: Throwable) {
    println("pack_preview_open_failed error=${e.message}")
    null
}

// The pack on the demo person with the richest sample elements, so every tile shows a value.
internal fun Pack.previewCard(now: Instant): PersonCardView {
    val sample: MemberCard = sampleModel(now).cards.values.flatMap { it.values }.maxBy { member -> member.elements.values.sumOf { it.size } }
    val batteryDevice = sample.elements.entries.firstOrNull { (_, elements) -> elements.values.any { it.battery != null } }?.key?.bytes
    val layout = layout?.unbound(batteryDevice ?: okio.ByteString.EMPTY)
    val card = sample.card.copy(name = OWNER_NAME, layout = layout, incognito = null)
    return resolveCard(card, card.devices.map { DeviceId(it.device_id) }.toSet(), sample.elements, now, behind = emptySet())
}

@Composable
internal fun PackPreviewApp(pack: Pack?) {
    val platform = remember { WebPlatform() }
    val fontsLoaded by rememberUpdatedState(bundledFontsLoaded())
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        hideLoading { fontsLoaded && ImageLoads.idle }
        loaded = true
    }
    CompositionLocalProvider(LocalSymbolFamily provides preloadedSymbols(), LocalAnimationLimit provides null, LocalNow provides rememberTicker()) {
        FresenceTheme(platform.dynamicColors) {
            val card = remember(pack) { pack?.previewCard(Clock.System.now()) }
            if (window.location.search == CARD_ONLY_QUERY) {
                CardOnly(card, platform, loaded)
            } else {
                PackPreviewScreen(pack?.name, card, onLanding = { window.location.href = LANDING })
            }
        }
    }
}

@Composable
private fun PackPreviewScreen(name: String?, card: PersonCardView?, onLanding: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        if (maxWidth >= WideLayout) {
            Row(Modifier.fillMaxSize()) {
                Surface(Modifier.width(StoryWidth).fillMaxHeight(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Story(name, 32.dp, MaterialTheme.typography.headlineMedium, onLanding)
                }
                Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp), Alignment.Center) {
                    card?.let { OwnerCard(it) }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Story(name, 20.dp, MaterialTheme.typography.headlineSmall, onLanding)
                }
                card?.let { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { OwnerCard(it) } }
            }
        }
    }
}

@Composable
private fun CardOnly(card: PersonCardView?, platform: WebPlatform, loaded: Boolean) {
    val tint = ticketTint(platform)
    val density = LocalDensity.current.density
    var heightPx by remember { mutableStateOf(0) }
    LaunchedEffect(loaded, heightPx) {
        if (loaded) postCard(ceil(heightPx / density).toInt(), tint.fill.css(), tint.content.css(), tint.detail.css(), tint.perforation.css())
    }
    Box(Modifier.fillMaxSize().background(tint.fill).wrapContentHeight(Alignment.Top, unbounded = true)) {
        card?.let { Tiles(it, Modifier.fillMaxWidth().onSizeChanged { size -> heightPx = size.height }) }
    }
}

@Composable
private fun OwnerCard(card: PersonCardView) {
    Surface(Modifier.widthIn(max = CardMaxWidth).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(card.name.value, style = MaterialTheme.typography.titleLarge)
            Tiles(card, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Tiles(card: PersonCardView, modifier: Modifier = Modifier) {
    val living = remember(card) { LivingTiles() }
    CompositionLocalProvider(LocalLivingTiles provides living) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(TileGap)) {
            TileGrid(card.row)
            TileGrid(card.detail)
        }
    }
}

@Composable
private fun TileGrid(views: List<WidgetView>) {
    val rows = views.maxOfOrNull { (it.widget.place?.row ?: 0) + (it.widget.place?.rows ?: 0) } ?: 0
    if (rows == 0) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = (maxWidth - TileGap * (GRID_COLUMNS - 1)) / GRID_COLUMNS
        fun span(count: Int): Dp = cell * count + TileGap * (count - 1)
        Box(Modifier.fillMaxWidth().height(span(rows))) {
            views.forEach { view ->
                val place = view.widget.place ?: return@forEach
                val size = DpSize(span(place.cols), span(place.rows))
                WidgetTile(
                    view,
                    photoFile = null,
                    clipFile = null,
                    dimmed = false,
                    modifier = Modifier.offset(cell * place.col + TileGap * place.col, cell * place.row + TileGap * place.row).size(size),
                    knownSize = size,
                )
            }
        }
    }
}

@Composable
private fun Story(name: String?, padding: Dp, headline: TextStyle, onLanding: () -> Unit) {
    Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Fresence", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (name != null) Text(stringResource(Res.string.demo_pack_title, name), style = headline)
        Text(
            stringResource(if (name != null) Res.string.demo_pack_about else Res.string.demo_pack_broken),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onLanding) { Text(stringResource(Res.string.demo_pack_landing)) }
    }
}
