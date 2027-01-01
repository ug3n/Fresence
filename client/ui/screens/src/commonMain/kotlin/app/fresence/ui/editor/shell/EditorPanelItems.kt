package app.fresence.ui.editor.shell

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import app.fresence.card.geometry.cellSize
import app.fresence.card.tile.BATTERY_SOURCE
import app.fresence.card.tile.kind
import app.fresence.card.tile.source
import app.fresence.card.tile.sourceName
import app.fresence.ui.editor.CardEditing
import app.fresence.ui.editor.Gallery
import app.fresence.ui.editor.GallerySection
import app.fresence.ui.editor.SampleElements
import app.fresence.ui.editor.SheetContent
import app.fresence.ui.editor.ShownGallery
import app.fresence.ui.editor.ThumbnailQueue
import app.fresence.ui.editor.commandOf
import app.fresence.ui.editor.editorSheetContent
import app.fresence.ui.editor.gallery
import app.fresence.ui.editor.galleryLabel
import app.fresence.ui.editor.rememberShownGallery
import app.fresence.ui.editor.valueName
import app.fresence.ui.editor.widgets
import app.fresence.ui.editor.withPushed
import app.fresence.ui.factory.madeName
import app.fresence.ui.season.Season
import app.fresence.uikit.rememberHaptics
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource

/** The gallery and the settings of a tile as list items, for the sheet and for the panes. */
internal class EditorPanelItems(
    private val work: EditorWork,
    private val editing: CardEditing,
    private val content: SheetContent,
    val index: Int?,
    val title: String?,
    val gallery: ShownGallery?,
    private val cardCell: Dp?,
) {
    val samples: SampleElements get() = gallery?.samples?.elements ?: work.samples.sampled

    fun LazyListScope.sheet(room: Dp) = items(gallery, index, room, null)

    fun LazyListScope.tile() = items(null, index, null, cardCell)

    fun LazyListScope.gallery(section: GallerySection?) = items(gallery?.narrowed(section), null, null, null)

    private fun LazyListScope.items(gallery: ShownGallery?, index: Int?, room: Dp?, cell: Dp?) {
        val clock = work.moment.clock
        editorSheetContent(
            editing, work.env, { clock.value }, work.moment.zone, work.selection, gallery, content.kind, index, work.card.problems, work.card.refusal,
            { work.samples.drawn.view(it, work.env.kept(), clock.value) }, room, cell,
        )
    }
}

@Composable
internal fun rememberPanelItems(
    work: EditorWork,
    content: SheetContent,
    editing: CardEditing,
    galleryShown: Boolean,
    queue: ThumbnailQueue?,
    pane: Boolean = false,
): EditorPanelItems {
    val widgets = editing.shown.widgets(content.kind)
    val index = content.index?.takeIf { widgets.getOrNull(it) == content.widget }
    val haptics = rememberHaptics()
    val lift = remember(work.drag) { work.drag.lift(haptics) }
    val cardCell = work.place.gridWidth?.let { with(LocalDensity.current) { cellSize(it.toDp()) } }
    val gallery = if (galleryShown) {
        val offers = offered(work, content, ownValues = pane || index != null)
        rememberShownGallery(offers, work.env.tiles, editing::placeOwn, work.moment.openedAt, lift, cardCell, queue, work.frame.ask?.state?.waits?.slots)
    } else {
        null
    }
    SideEffect { gallery?.yours?.let { work.canvases.offered = it.made } }
    val title = index?.takeUnless { content.gallery }?.let { tileTitle(work, editing, content, it) }
    return EditorPanelItems(work, editing, content, index, title, gallery, cardCell)
}

@Composable
private fun offered(work: EditorWork, content: SheetContent, ownValues: Boolean): Gallery {
    val (platform, keys) = work.env
    val card = work.card
    val builtin = platform.builtinSources.let { sources ->
        if (platform.accessories != null && BATTERY_SOURCE !in sources) sources + BATTERY_SOURCE else sources
    }
    val moment = work.moment
    return remember(card.commands, card.pushed, card.device, builtin, content.kind, ownValues, keys != null) {
        gallery(
            builtin,
            card.commands,
            content.kind,
            platform.commandShell,
            integrations = keys != null,
            season = Season.NEW_YEAR.covers(platform.seasonDate ?: moment.openedAt.toLocalDateTime(moment.zone).date),
        ).withPushed(card.pushed, card.device, content.kind)
            .let { it.copy(values = it.values.takeIf { ownValues }.orEmpty()) }
    }
}

@Composable
private fun tileTitle(work: EditorWork, editing: CardEditing, content: SheetContent, index: Int): String {
    val widget = editing.shown.widgets(content.kind)[index]
    return widget.label.takeIf { it.isNotEmpty() }
        ?: work.env.tiles?.madeName(widget)
        ?: widget.source?.let { commandOf(it) ?: it }?.let { editing.shown.valueName(it) ?: sourceName(it) }
        ?: stringResource(widget.kind.galleryLabel)
}
