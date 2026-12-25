package app.fresence.ui.app

import org.w3c.dom.Element
import java.awt.Font
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals

private const val ANDROID = "../../apps/android/src/main/res"
private const val KIT = "../../ui/design/src/commonMain/composeResources"
private val ComposeModules = listOf("src/commonMain/composeResources", KIT, "../../ui/card/src/commonMain/composeResources")
private val Modules = ComposeModules + ANDROID
private val Untranslated = setOf("app_name", "not_running_command", "tile_missing")

// Categories of whole numbers from https://www.unicode.org/cldr/charts/latest/supplemental/language_plural_rules.html
private val Germanic = setOf("one", "other")
private val Romance = setOf("one", "many", "other")
private val Slavic = setOf("one", "few", "many", "other")
private val PluralForms = mapOf(
    "en" to Germanic,
    "de" to Germanic,
    "es" to Romance,
    "fr" to Romance,
    "it" to Romance,
    "pt" to Romance,
    "be" to Slavic,
    "pl" to Slavic,
    "ru" to Slavic,
    "uk" to Slavic,
)

private val Argument = Regex("""%(?:\d+\$)?[a-zA-Z]""")
private val DateArguments = (1..5).map { "%$it\$s" }.toSet()

private class Entry(val tag: String, val texts: List<Pair<String, String>>) {
    val arguments = texts.flatMap { (_, text) -> Argument.findAll(text).map { it.value } }.toSet()
}

private fun Element.children(): List<Element> = (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()

private fun entries(module: String, folder: String): Map<String, Entry> {
    val file = File("$module/$folder/strings.xml")
    check(file.isFile) { "$file is missing, a language has its strings in every module" }
    val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
    return root.children().associate { node ->
        val items = node.children().map { it.getAttribute("quantity") to it.textContent }
        node.getAttribute("name") to Entry(node.tagName, items.ifEmpty { listOf("" to node.textContent) })
    }
}

class TranslationsTest {
    private val languages = Modules.flatMap { module ->
        File(module).listFiles().orEmpty()
            .filter { it.name.startsWith("values-") && it.resolve("strings.xml").isFile }
            .map { it.name.removePrefix("values-") }
    }.distinct().sorted()

    private fun assertEveryLanguage(problems: (base: Map<String, Entry>, own: Map<String, Entry>) -> List<String>) {
        val found = Modules.flatMap { module ->
            val base = entries(module, "values")
            languages.flatMap { language -> problems(base, entries(module, "values-$language")).map { "$module $language: $it" } }
        }
        assertEquals(emptyList(), found)
    }

    private fun assertEveryPair(problem: (name: String, original: Entry, own: Entry) -> String?) = assertEveryLanguage { base, own ->
        own.filterKeys { it in base }.mapNotNull { (name, entry) -> problem(name, base.getValue(name), entry) }
    }

    @Test
    fun russianIsAmongTheLanguagesFound() = assertEquals(true, "ru" in languages)

    @Test
    fun everyLanguageHasEveryString() = assertEveryLanguage { base, own ->
        (base.keys - Untranslated - own.keys).map { "$it is missing" } + (own.keys - base.keys).map { "$it is stale" }
    }

    @Test
    fun aTranslationTakesTheArgumentsOfTheOriginal() = assertEveryPair { name, original, own ->
        val fits = if (name.startsWith("date_") && name !in setOf("date_until", "date_since")) {
            DateArguments.containsAll(own.arguments)
        } else {
            own.arguments == original.arguments
        }
        "$name takes ${own.arguments}, the original ${original.arguments}".takeUnless { fits }
    }

    @Test
    fun aListKeepsItsLengthAndAStringItsKind() = assertEveryPair { name, original, own ->
        val fits = own.tag == original.tag && (own.tag != "string-array" || own.texts.size == original.texts.size)
        "$name is a ${own.tag} of ${own.texts.size}, the original a ${original.tag} of ${original.texts.size}".takeUnless { fits }
    }

    @Test
    fun aCountHasEveryPluralFormOfItsLanguage() {
        val folders = mapOf("en" to "values") + languages.associateWith { "values-$it" }
        val found = folders.flatMap { (language, folder) ->
            val forms = checkNotNull(PluralForms[language.substringBefore('-')]) { "add the plural forms of $language to PluralForms" }
            Modules.flatMap { module ->
                entries(module, folder).filterValues { it.tag == "plurals" }.mapNotNull { (name, entry) ->
                    val own = entry.texts.map { it.first }.toSet()
                    "$module $language: $name has $own, needs $forms".takeIf { own != forms }
                }
            }
        }
        assertEquals(emptyList(), found)
    }

    @Test
    fun theBundledFontHasTheLettersOfEveryLanguage() {
        val font = Font.createFont(Font.TRUETYPE_FONT, File("$KIT/font/google_sans.ttf"))
        fun letters(folder: String): Set<Char> {
            val texts = ComposeModules.flatMap { entries(it, folder).values }.flatMap { it.texts }
            return texts.flatMap { (_, text) -> text.filter(Char::isLetter).toList() }.toSet()
        }
        val original = letters("values")
        val found = languages.mapNotNull { language ->
            val missing = (letters("values-$language") - original).filterNot(font::canDisplay)
            "$language needs a font with ${missing.joinToString("")}".takeIf { missing.isNotEmpty() }
        }
        assertEquals(emptyList(), found)
    }
}
