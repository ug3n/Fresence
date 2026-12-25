package app.fresence.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.model.PersonCardView
import app.fresence.ui.BuiltinPack
import app.fresence.ui.Packs
import app.fresence.ui.PageArrow
import app.fresence.ui.PageLoading
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.input.pagedByArrowKeys
import app.fresence.ui.layout
import app.fresence.ui.layoutFor
import app.fresence.ui.media
import app.fresence.ui.model.Presence
import app.fresence.ui.platform.Platform
import app.fresence.ui.rememberSpreadState
import app.fresence.ui.resources
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.packs_all
import app.fresence.ui.resources.packs_next
import app.fresence.ui.resources.packs_own
import app.fresence.ui.resources.packs_preview
import app.fresence.ui.resources.packs_previous
import app.fresence.ui.resources.packs_take
import app.fresence.ui.resources.packs_title
import app.fresence.uikit.Button
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.IconButton
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.PageScrubber
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.Tooltip
import app.fresence.uikit.now
import app.fresence.uikit.pageBarColors
import app.fresence.uikit.position
import app.fresence.uikit.scroll.horizontalWheel
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.pageSurface
import app.fresence.uikit.theme.sheetSurface
import fresence.content.v1.Element
import kotlinx.coroutines.launch
import okio.ByteString
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

private val PickerPadding = 16.dp
private val SurfaceCorner = 24.dp
private val SurfacePadding = 14.dp
private val PreviewWidth = 420.dp
private val PickerMaxHeight = 800.dp
private val NeighbourPeek = 14.dp
private val PageSpacing = 10.dp
private val ArrowGap = 24.dp
private val WideThreshold = 640.dp
private const val PREVIEW_GRIDS = 2
private const val PAGES_IN_SIGHT = 2

internal class PackPreview(val card: PersonCardView)

@Composable
internal fun BuiltinPack.preview(sources: List<String>): PackPreview {
    val layout = layoutFor(sources)
    val strings = layout.resources.associateWith { stringResource(it) }
    val now = now()
    return remember(layout, strings, now, sources) {
        val samples = sampleElements(now).let { s -> track?.let { s.withElement(Element(id = MEDIA_ELEMENT, media = it.media(now)), now) } ?: s }
        PackPreview(previewCard(layout.layout(ByteString.EMPTY, strings::getValue), OwnReadings(), samples, now).card)
    }
}

class PackActions(val onTake: (BuiltinPack) -> Unit, val onOwn: () -> Unit)

@Composable
@Suppress("ktlint:standard:max-line-length")
fun PackPicker(
    accountName: String?,
    sources: List<String>,
    pages: List<BuiltinPack>,
    actions: PackActions,
    modifier: Modifier = Modifier,
    pager: PagerState = rememberPagerState { pages.size },
) {
    if (pages.isEmpty()) return
    val shown = pager.currentPage.coerceAtMost(pages.lastIndex)
    val page = pages[shown]
    val scope = rememberCoroutineScope()
    fun show(page: Int) = scope.launch { pager.animateScrollToPage(page, animationSpec = Motion.page()) }
    Box(modifier.fillMaxSize().pagedByArrowKeys(pager), Alignment.Center) {
        Column(
            Modifier.heightIn(max = PickerMaxHeight).fillMaxSize().padding(vertical = PickerPadding),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                if (maxWidth >= WideThreshold) {
                    Row(Modifier.fillMaxHeight(), Arrangement.spacedBy(ArrowGap), Alignment.CenterVertically) {
                        PageArrow("chevron_left", stringResource(Res.string.packs_previous), pager.currentPage > 0) { show(pager.currentPage - 1) }
                        PackPager(pager, pages, sources, accountName, Modifier.width(PreviewWidth), PaddingValues())
                        PageArrow("chevron_right", stringResource(Res.string.packs_next), pager.currentPage < pages.size - 1) { show(pager.currentPage + 1) }
                    }
                } else {
                    val side = maxOf(PickerPadding + NeighbourPeek, (maxWidth - PreviewWidth) / 2)
                    PackPager(pager, pages, sources, accountName, Modifier.fillMaxWidth(), PaddingValues(horizontal = side))
                }
            }
            val titles = pages.map { stringResource(it.name) }
            PageScrubber(pages.size, { pager.position }, { titles[it] }, onSelect = { show(it) }, onScrub = { scope.launch { pager.scrollToPage(it) } })
            val buttons = Modifier.widthIn(max = PreviewWidth + PickerPadding * 2).padding(horizontal = PickerPadding)
            TakeButtons(page, actions, buttons)
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun PackPager(pager: PagerState, pages: List<BuiltinPack>, sources: List<String>, accountName: String?, modifier: Modifier, padding: PaddingValues) {
    val grids = rememberGridSpread(pager, pages.size)
    HorizontalPager(
        pager,
        modifier.fillMaxHeight().horizontalWheel(pager),
        contentPadding = padding,
        pageSpacing = PageSpacing,
    ) { page ->
        CenteredScroll { PackPage(pages[page], sources, accountName, grids(page)) }
    }
}

@Composable
private fun rememberGridSpread(pager: PagerState, pages: Int): (page: Int) -> Int {
    val total = PREVIEW_GRIDS * minOf(pages, PAGES_IN_SIGHT)
    val spread = rememberSpreadState(total)
    PageLoading(spread.value < total)
    return { page ->
        if (spread.value >= total) PREVIEW_GRIDS else (spread.value - PREVIEW_GRIDS * abs(page - pager.currentPage)).coerceIn(0, PREVIEW_GRIDS)
    }
}

@Composable
private fun CenteredScroll(content: @Composable () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    Box(Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().heightIn(min = maxHeight), Alignment.Center) { content() }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun PackPage(page: BuiltinPack, sources: List<String>, accountName: String?, grids: Int, modifier: Modifier = Modifier) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().padding(start = 4.dp), Arrangement.spacedBy(2.dp)) {
            Text(stringResource(page.name), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(page.about), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FriendView(page.preview(sources), accountName, grids, Modifier.fillMaxWidth())
    }

@Composable
private fun Plate(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(SurfaceCorner)
    Column(
        modifier
            .clip(shape)
            .background(colors.sheetSurface)
            .padding(SurfacePadding),
        Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
@Suppress("ktlint:compose:content-slot-reused", "ktlint:standard:max-line-length")
private fun FriendView(preview: PackPreview, name: String?, grids: Int, modifier: Modifier = Modifier) = Plate(modifier) {
    FlowRow(
        Modifier.padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (name != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(name, Presence.Online, 24.dp)
                Text(name, style = MaterialTheme.typography.titleSmall)
            }
        }
        Text(stringResource(Res.string.packs_preview), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (grids > 0) CardGrid(preview.card.row, GridKind.ROW, null, null)
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    if (grids == PREVIEW_GRIDS) CardGrid(preview.card.detail, GridKind.DETAIL, null, null)
}

@Composable
private fun TakeButtons(page: BuiltinPack, actions: PackActions, modifier: Modifier = Modifier) = NoticeAnchor(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        TextButton(onClick = actions.onOwn, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.packs_own)) }
        Button(onClick = { actions.onTake(page) }, modifier = Modifier.weight(1f), shapes = ButtonDefaults.shapes()) {
            Text(stringResource(Res.string.packs_take))
        }
    }
}

@Composable
fun PacksPage(state: EditorState, platform: Platform, onTop: Boolean, onBack: () -> Unit) {
    val onTopNow by rememberUpdatedState(onTop)
    PacksScreen(state, platform, onDone = { if (onTopNow) onBack() })
}

@Composable
internal fun PacksScreen(state: EditorState, platform: Platform, onDone: () -> Unit, modifier: Modifier = Modifier, initial: Int = 0) {
    val sources = platform.builtinSources
    val available = state.sets.map { it.id }.toSet()
    val pages = remember(available) { Packs.filter { it.id in available } }
    val pager = rememberPagerState(initialPage = initial) { pages.size }
    var overview by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun take(page: BuiltinPack) {
        state.applySet(page.id)
        onDone()
    }
    val actions = PackActions(onTake = { take(it) }, onOwn = onDone)
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.pageSurface).pointerInput(Unit) {}) {
        FresenceTopBar(onDone, maxWidth = Dp.Unspecified, colors = pageBarColors(), actions = {
            if (pages.size >= PACK_OVERVIEW_MIN) {
                val all = stringResource(Res.string.packs_all)
                Tooltip(all) {
                    IconButton(onClick = { overview = true }, shapes = IconButtonDefaults.shapes()) { Symbol("grid_view", contentDescription = all) }
                }
            }
        }) { Text(stringResource(Res.string.packs_title)) }
        PackPicker(state.ui.accountName, sources, pages, actions, Modifier.weight(1f).navigationBarsPadding(), pager)
    }
    if (overview) {
        PackOverview(pages, pager.currentPage, sources, onPick = {
            overview = false
            scope.launch { pager.scrollToPage(it) }
        }) { overview = false }
    }
}
