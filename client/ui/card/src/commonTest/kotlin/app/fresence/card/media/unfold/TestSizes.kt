package app.fresence.card.media.unfold

import app.fresence.card.media.pagesAt

internal const val CARD = 392f

internal val Sizes =
    UnfoldSizes(cell = 72f, cellHeight = 56f, cellGap = 8f, gap = 12f, inset = 12f, arrow = 28f, edge = 16f, minPhoto = 160f, actions = 56f)

internal fun posts(vararg aspects: Float) = aspects.map { UnfoldPost(it) }

private fun at(position: Float) = pagesAt(position, Int.MAX_VALUE)

internal fun Unfold.photo(position: Float) = photo(at(position))

internal fun Unfold.covering(post: Int, position: Float) = covering(post, at(position))

internal fun Unfold.actions(position: Float) = actions(at(position))

internal fun Unfold.bottom(position: Float) = bottom(at(position))
