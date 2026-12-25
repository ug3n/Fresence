package app.fresence.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class MainWindowWiringTest {
    private val main = File("src/main/kotlin/app/fresence/desktop/Main.kt").readText()

    @Test
    fun aFileDroppedOnTheMainWindowIsIgnoredWithoutTheDropTargetAroundTheShell() {
        val shell = Regex("""WindowMediaDrop\(\s*\w+,[^)]*\)\s*\{\s*client\?\.let \{ MainContent\(""")
        assertTrue(shell.containsMatchIn(main), "Main.kt must wrap MainContent in WindowMediaDrop")
    }

    @Test
    fun ctrlVOnTheMainWindowDoesNothingWithoutTheKeyHandlerRoutedToTheMediaIntake() {
        assertTrue("WindowMediaIntake(platform, reports, actions)" in main, "Main.kt must build the media intake")
        assertTrue(Regex("""onKeyEvent\s*=\s*\w+::paste""").containsMatchIn(main), "the window key handler must call the intake paste")
    }
}
