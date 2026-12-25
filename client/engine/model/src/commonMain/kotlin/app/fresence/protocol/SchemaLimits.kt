package app.fresence.protocol

object SchemaLimits {
    const val UTC_OFFSET_S = 64_800
    const val VALUE_PARTS = 256
    const val PLACE_START = 3
    const val PLACE_SPAN = 4

    val placeStarts: IntRange get() = 0..PLACE_START
    val placeSpans: IntRange get() = 1..PLACE_SPAN
    val utcOffsets: IntRange get() = -UTC_OFFSET_S..UTC_OFFSET_S
}
