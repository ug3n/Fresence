package app.fresence.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShellModuleTest {
    private val module = File(checkNotNull(System.getProperty("fresence.shellModule")))

    // Without a qmldir a shell that imports the module by path gets Fresence with every property undefined.
    @Test
    fun aShellImportingTheModuleByPathGetsEveryTypeAndTheSingleton() {
        val declared = module.resolve("qmldir").takeIf { it.isFile }?.readLines().orEmpty().filter { it.isNotBlank() }
        val expected = module.listFiles { file -> file.extension == "qml" }.orEmpty().map { qml ->
            val singleton = qml.readLines().any { it.trim() == "pragma Singleton" }
            "${if (singleton) "singleton " else ""}${qml.nameWithoutExtension} 1.0 ${qml.name}"
        }
        assertEquals(expected.sorted(), declared.sorted())
    }

    @Test
    fun everyFontTheModuleLoadsIsInIt() {
        val loaded = module.listFiles { file -> file.extension == "qml" }.orEmpty()
            .flatMap { qml -> Regex("""Qt\.resolvedUrl\("(fonts/[^"]+)"\)""").findAll(qml.readText()).map { it.groupValues[1] } }
        assertTrue(loaded.isNotEmpty(), "no font is loaded by the QML of $module")
        assertEquals(emptyList(), loaded.filterNot { module.resolve(it).length() > 0 })
    }

    @Test
    fun everyFontOfTheModuleHasItsLicenceBesideIt() {
        val fonts = module.resolve("fonts").listFiles { file -> file.extension == "ttf" }.orEmpty()
        assertTrue(fonts.isNotEmpty(), "no fonts in $module")
        val unlicensed = fonts.filterNot { font ->
            listOf("ofl", "apache").any { font.resolveSibling("${font.nameWithoutExtension}_$it.txt").length() > 0 }
        }
        assertEquals(emptyList(), unlicensed.map { it.name })
    }
}
