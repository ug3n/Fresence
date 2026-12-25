package app.fresence.card.geometry

import kotlinx.serialization.Serializable

@Serializable
data class Place(val col: Int, val cols: Int, val row: Int, val rows: Int)
