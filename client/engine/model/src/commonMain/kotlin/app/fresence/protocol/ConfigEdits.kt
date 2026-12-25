package app.fresence.protocol

import fresence.content.v1.Layout
import fresence.content.v1.Widget
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

enum class GridKind(val rows: Int) { ROW(1), DETAIL(4) }

const val ROOM_NAME_MAX_LENGTH = 64
const val NAME_MAX_LENGTH = 64

val DefaultAnimationLimit: Duration = 15.seconds

fun Layout.widgets(kind: GridKind): List<Widget> = when (kind) {
    GridKind.ROW -> row
    GridKind.DETAIL -> detail
}

fun Layout.withWidgets(kind: GridKind, widgets: List<Widget>): Layout = when (kind) {
    GridKind.ROW -> copy(row = widgets)
    GridKind.DETAIL -> copy(detail = widgets)
}

fun latestSeen(a: Map<String, Instant>, b: Map<String, Instant>): Map<String, Instant> = a + b.filter { (code, at) -> a[code].let { it == null || at > it } }
