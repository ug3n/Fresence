package app.fresence.ui.editor

import kotlin.test.Test
import kotlin.test.assertEquals

class IconCatalogTest {
    private val catalog = parseIconCatalog(
        """
        home	house domicile
        headphones	cups stereo
        sports_esports	gamepad games
        videogame_asset	console
        bad name	skipped
        """.trimIndent(),
    )

    private fun names(query: String) = searchIcons(catalog, query).map { it.name }

    @Test
    fun parseSkipsInvalidNames() {
        assertEquals(listOf("home", "headphones", "sports_esports", "videogame_asset"), catalog.map { it.name })
    }

    @Test
    fun blankQueryKeepsCatalogOrder() {
        assertEquals(catalog.map { it.name }, names("  "))
    }

    @Test
    fun nameMatchesComeBeforeTagMatches() {
        assertEquals(listOf("videogame_asset", "sports_esports"), names("game"))
    }

    @Test
    fun everyTermMustMatch() {
        assertEquals(listOf("sports_esports"), names("sports game"))
        assertEquals(emptyList(), names("sports console"))
    }

    @Test
    fun underscoreNameIsSearchableAsWords() {
        assertEquals(listOf("sports_esports"), names("sports esports"))
    }
}
