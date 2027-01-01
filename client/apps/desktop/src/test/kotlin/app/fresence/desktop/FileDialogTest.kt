package app.fresence.desktop

import app.fresence.desktop.os.HostOs
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FileDialogTest {
    private val home = tempDir("fresence-home").toFile()

    @Test
    fun theWindowsFileDialogListsOnlyTheAcceptedTypes() {
        assertEquals("*.jpg;*.png;*.mp4", typePattern(HostOs.WINDOWS, linkedSetOf("jpg", "png", "mp4")))
    }

    @Test
    fun theWindowsFileDialogOpensInPicturesAndNotInTheWorkingFolder() {
        assertEquals(home.path, firstFolder(HostOs.WINDOWS, home))

        val pictures = File(home, "Pictures").apply { mkdir() }

        assertEquals(pictures.path, firstFolder(HostOs.WINDOWS, home))
    }

    @Test
    fun aFileIsSavedFromDocumentsOnWindows() {
        val documents = File(home, "Documents").apply { mkdir() }
        File(home, "Pictures").mkdir()

        assertEquals(documents.path, firstFolder(HostOs.WINDOWS, home, "Documents"))
    }

    @Test
    fun theLinuxFileDialogIsLeftToTheDesktop() {
        File(home, "Pictures").mkdir()

        assertNull(typePattern(HostOs.LINUX, PHOTO_EXTENSIONS))
        assertNull(firstFolder(HostOs.LINUX, home))
    }
}
