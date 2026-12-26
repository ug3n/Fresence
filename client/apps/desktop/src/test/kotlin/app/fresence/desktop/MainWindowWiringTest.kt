package app.fresence.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MainWindowWiringTest {
    private val main = File("src/main/kotlin/app/fresence/desktop/Main.kt").readText()

    @Test
    fun aFileDroppedOnTheMainWindowIsIgnoredWithoutTheDropTargetAroundTheShell() {
        val shell = Regex("""WindowMediaDrop\(\s*\w+,[^)]*\)\s*\{\s*client\?\.let \{ MainContent\(""")
        assertTrue(shell.containsMatchIn(main), "Main.kt must wrap MainContent in WindowMediaDrop")
    }

    @Test
    fun aFileDroppedWhileTheSendStepIsOpenIsIgnoredByADropTargetInTheComposition() {
        val drop = File("src/main/kotlin/app/fresence/desktop/WindowMediaDrop.kt").readText()
        assertTrue("host?.dropTarget = DropTarget(" in drop, "drops must be taken from the window's own drop target")
        assertFalse(".dragAndDropTarget(" in drop, "a dialog or sheet takes the drag away from a composition drop target")
    }

    @Test
    fun ctrlVOnTheMainWindowDoesNothingWithoutTheKeyHandlerRoutedToTheMediaIntake() {
        assertTrue("WindowMediaIntake(platform, reports, actions)" in main, "Main.kt must build the media intake")
        assertTrue(Regex("""onKeyEvent\s*=\s*\w+::paste""").containsMatchIn(main), "the window key handler must call the intake paste")
    }
}
