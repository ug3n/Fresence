package app.fresence.card.media.unfold

internal const val CARD = 392f

internal val Sizes =
    UnfoldSizes(cell = 72f, cellHeight = 56f, cellGap = 8f, gap = 12f, inset = 12f, arrow = 28f, edge = 16f, minPhoto = 160f, controls = 56f)

internal fun posts(vararg aspects: Float) = aspects.map { UnfoldPost(it) }
