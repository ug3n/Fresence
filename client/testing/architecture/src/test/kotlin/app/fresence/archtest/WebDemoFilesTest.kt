package app.fresence.archtest

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val webDemo get() = moduleDir("webDemo")
private val moduleOfPackage = mapOf("uikit" to "design", "card" to "card", "ui" to "screens")
private val PRELOADED = Regex(""""(${moduleOfPackage.keys.joinToString("|")})/([\w/.-]+)"""")
private val PRELOADED_STRINGS = Regex(""""(values[\w-]*/strings)\.commonMain\.cvr"""")
private val PACKS_PATH = Regex("""PACKS = ROOT / "(.+)"""")
private val LOADER_SIZE = Regex("""(\w+): (\d+)""")
private val LOADER_CARD = Regex("""name: "(\w+)", tiles: (\[\[.*?]])""")
private val LOADER_TILE = Regex("""(\d), (\d)]""")
private val SAMPLE_ROW_TILE = Regex("""place\((\d), 0, (\d), 1\)""")

private fun Regex.pairs(text: String): List<Pair<String, String>> = findAll(text).map { it.groupValues[1] to it.groupValues[2] }.toList()

class WebDemoFilesTest {
    @Test
    fun theLoaderDrawsTheCardsWhereTheAppPutsThem() {
        val page = File(webDemo, "src/wasmJsMain/resources/index.html").readText()
        val sources = listOf("webDemo", "screens", "card").flatMap { module ->
            File(moduleDir(module), "src").walk().filter { it.extension == "kt" && "Test" !in it.path }.map { it.readText() }
        }
        val sizes = LOADER_SIZE.pairs(page.substringAfter("const size = {").substringBefore("};"))
        assertTrue(sizes.isNotEmpty(), "no sizes in index.html")
        assertEquals(emptyList(), sizes.filterNot { (name, value) -> Regex("""val $name = $value(\.dp)?\n""").let { size -> sources.any { size in it } } })

        val samples = File(moduleDir("screens"), "src/commonMain/kotlin/app/fresence/ui/onboarding/sample").listFiles().orEmpty()
        val written = samples.joinToString("\n") { it.readText() }
        val ownName = written.substringAfter("const val ME_NAME = ").substringBefore("\n")
        val cast = written.replace("name = Sample.ME_NAME", "name = $ownName")
        val cards = LOADER_CARD.pairs(page)
        assertTrue(cards.isNotEmpty(), "no cards in index.html")
        cards.forEach { (name, tiles) ->
            val drawn = LOADER_TILE.pairs(tiles)
            val row = cast.substringAfter("name = \"$name\"").substringAfter("row = ").substringBefore("detail = ")
            assertEquals(drawn, SAMPLE_ROW_TILE.pairs(row).takeLast(drawn.size), name)
        }
    }

    @Test
    fun thePageOfTheDemoPreloadsOnlyFilesThatExist() {
        val page = File(webDemo, "src/wasmJsMain/resources/index.html").readText()
        val named = PRELOADED.findAll(page).map { it.groupValues[1] to it.groupValues[2].replace(".commonMain.cvr", ".xml") }.toList()
        val strings = PRELOADED_STRINGS.findAll(page).map { it.groupValues[1] + ".xml" }.toList()
        assertTrue(named.any { it.second.startsWith("font/") } && strings.isNotEmpty(), "no preloaded fonts or strings found in index.html")
        val paths = named + moduleOfPackage.keys.flatMap { module -> strings.map { module to it } }
        assertEquals(
            emptyList(),
            paths.map { (module, path) ->
                File(moduleDir(moduleOfPackage.getValue(module)), "src/commonMain/composeResources/$path")
            }.filterNot { it.exists() },
        )
    }

    @Test
    fun theDemoFetchesTheImagesOfTheBuiltInPacksFromTheirSourceFile() {
        val script = File(webDemo, "fetch-art.py").readText()
        val packs = File(webDemo, checkNotNull(PACKS_PATH.find(script)).groupValues[1])
        assertTrue(packs.exists() && "const val ART_" in packs.readText(), "no ART_ constants in ${packs.path}")
    }
}
