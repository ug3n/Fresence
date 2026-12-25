package app.fresence.demo.tiles

import app.fresence.model.scene.TileIdea
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.demo_idea_review
import app.fresence.ui.resources.demo_idea_review_ask
import app.fresence.ui.resources.demo_idea_trip
import app.fresence.ui.resources.demo_idea_trip_ask
import app.fresence.ui.resources.demo_idea_water
import app.fresence.ui.resources.demo_idea_water_ask
import app.fresence.ui.resources.factory_idea_lava
import app.fresence.ui.resources.factory_idea_lava_ask
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

private const val STEM = 4

/** The requests a ready program answers, in the user's language. */
internal enum class ReadyIdea(val program: String, val note: String, private val title: StringResource, private val ask: StringResource) {
    Lava("gpu", "A lava lamp of the load", Res.string.factory_idea_lava, Res.string.factory_idea_lava_ask),
    Water("water", "A glass that fills up", Res.string.demo_idea_water, Res.string.demo_idea_water_ask),
    Trip("trip", "A sun that grows", Res.string.demo_idea_trip, Res.string.demo_idea_trip_ask),
    Review("review", "A pile that grows", Res.string.demo_idea_review, Res.string.demo_idea_review_ask),
    ;

    suspend fun words() = TileIdea(getString(title), getString(ask))
}

/** The idea whose name the request mentions, in any word form. */
internal suspend fun ideaIn(request: String): ReadyIdea? {
    val asked = stems(request)
    return ReadyIdea.entries.firstOrNull { idea -> stems(idea.words().name).any { it in asked } }
}

private fun stems(text: String): Set<String> =
    text.lowercase().map { if (it.isLetter()) it else ' ' }.joinToString("").split(' ').filter { it.length >= STEM }.map { it.take(STEM) }.toSet()
