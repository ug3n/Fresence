package app.fresence.model.scene

import fresence.content.v1.Scene
import kotlinx.coroutines.flow.Flow

/** The built-in tiles that show what a program can do. */
enum class TourTile { Coffee, Lunch, Steps, Review, Trip, Music, Walk, Heart, Watering }

/** Draws the built-in tiles on this device; what they remember is kept only in memory. */
interface TileTour {
    /** The scene while collected, drawn again after every act that changes what the tile remembers. */
    fun draw(tile: TourTile, size: TileSize, words: Map<String, String>, knobs: Map<String, KnobValue> = emptyMap()): Flow<Scene>

    suspend fun act(tile: TourTile, act: String, value: KnobValue? = null)
}
