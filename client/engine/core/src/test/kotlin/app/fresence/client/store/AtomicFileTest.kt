package app.fresence.client.store

import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

private fun scratch(): File = Files.createTempDirectory("fresence-atomic").toFile()

private fun File.sibling(suffix: String) = File(path + suffix)

private fun bytes(text: String) = text.encodeToByteArray()

class AtomicFileTest {
    @Test
    fun `missing file reads as null`() {
        assertNull(AtomicFile(File(scratch(), "state")).read())
    }

    @Test
    fun `write then read round-trips and replaces the previous content`() {
        val file = File(scratch(), "state")
        val atomic = AtomicFile(file)

        atomic.write(bytes("first"))
        atomic.write(bytes("second"))

        assertContentEquals(bytes("second"), atomic.read())
    }

    @Test
    fun `write creates missing parent directories`() {
        val file = File(scratch(), "a/b/state")

        AtomicFile(file).write(bytes("data"))

        assertContentEquals(bytes("data"), file.readBytes())
    }

    @Test
    fun `write leaves no temp file next to the target`() {
        val file = File(scratch(), "state")

        AtomicFile(file).write(bytes("data"))

        assertEquals(listOf("state"), file.parentFile.list()!!.toList())
    }

    @Test
    fun `write restricts the file to its owner and creates directories owner-only`() {
        val root = scratch()
        val file = File(root, "nested/state")
        assumeTrue(Files.getFileStore(root.toPath()).supportsFileAttributeView("posix"))

        AtomicFile(file).write(bytes("data"))

        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.parentFile.toPath())))
    }

    @Test
    fun `a leftover new file is discarded when the base exists`() {
        val file = File(scratch(), "state")
        file.writeBytes(bytes("complete"))
        file.sibling(".new").writeBytes(bytes("torn"))

        assertContentEquals(bytes("complete"), AtomicFile(file).read())
        assertFalse(file.sibling(".new").exists())
    }

    @Test
    fun `a leftover new file alone is not promoted to the base`() {
        val file = File(scratch(), "state")
        file.sibling(".new").writeBytes(bytes("torn"))

        assertNull(AtomicFile(file).read())
    }

    @Test
    fun `a write over a leftover new file replaces it`() {
        val file = File(scratch(), "state")
        file.sibling(".new").writeBytes(bytes("torn"))
        val atomic = AtomicFile(file)

        atomic.write(bytes("data"))

        assertContentEquals(bytes("data"), atomic.read())
        assertFalse(file.sibling(".new").exists())
    }

    @Test
    fun `delete removes the base and its leftover`() {
        val file = File(scratch(), "state")
        file.writeBytes(bytes("data"))
        file.sibling(".new").writeBytes(bytes("torn"))

        AtomicFile(file).delete()

        assertEquals(emptyList(), file.parentFile.list()!!.toList())
    }
}
