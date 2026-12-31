package app.fresence.desktop.shell

import app.fresence.desktop.os.HostOs
import app.fresence.desktop.tempDir
import kotlinx.coroutines.CancellationException
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.getPosixFilePermissions
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.setPosixFilePermissions
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.random.Random
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val LIST = "import a\nimport b\n\nlist {\n    one\n    two\n    three\n}\n"
private const val JOINED = "import a\nimport b\nimport fresence\n\nlist {\n    one\n    two\n    three\n    fresence\n}\n"

class ShellFilesTest {
    private val dir = tempDir("fresence-shell-files")
    private val root = dir.resolve("shell").createDirectories().toRealPath()
    private val before = dir.resolve("before")
    private val kept = dir.resolve("kept")
    private val outside = dir.resolve("outside").createDirectories()

    @BeforeTest
    fun posixOnly() = assumeTrue(HostOs.current != HostOs.WINDOWS)

    private fun put(path: String, text: String): Path = root.resolve(path).createParentDirectories().also { it.writeText(text) }

    private fun run(agent: () -> Unit): ShellDifference {
        val copy = ShellCopy.take(root, before).copy
        agent()
        return copy.difference(kept)
    }

    private fun tree(): Map<String, String> = Files.walk(root).use { files ->
        files.toList().filter { it != root }.associate { file ->
            val held = when {
                file.isSymbolicLink() -> "-> ${Files.readSymbolicLink(file)}"
                Files.isDirectory(file, NOFOLLOW_LINKS) -> "folder"
                else -> PosixFilePermissions.toString(file.getPosixFilePermissions()) + file.readBytes().toHexString()
            }
            file.relativeTo(root).toString() to held
        }
    }

    @Test
    fun everyKindOfChangeIsGivenBack() {
        put("list.qml", LIST)
        put("run.sh", "echo").setPosixFilePermissions(PosixFilePermissions.fromString("rwxr-x---"))
        put("gone/deep/file.qml", "gone")
        put("mode.sh", "mode")
        put("kind/inner.qml", "inner")
        root.resolve("picture.png").writeBytes(byteArrayOf(0, -1, 7))
        root.resolve("link").createSymbolicLinkPointingTo(Path.of("list.qml"))
        val untouched = tree()
        val difference = run {
            put("list.qml", JOINED)
            put("run.sh", "echo 2")
            root.resolve("gone").toFile().deleteRecursively()
            root.resolve("mode.sh").setPosixFilePermissions(PosixFilePermissions.fromString("rwxrwxrwx"))
            root.resolve("kind").toFile().deleteRecursively()
            put("kind", "a file in place of a folder")
            root.resolve("picture.png").writeBytes(byteArrayOf(1))
            root.resolve("link").deleteExisting()
            root.resolve("link").createSymbolicLinkPointingTo(Path.of("run.sh"))
            put("new/folder/widget.qml", "widget")
        }
        assertEquals(emptyList(), difference.stuck())
        assertEquals(emptyList(), difference.takeOut())
        assertEquals(untouched, tree())
    }

    @Test
    fun aStoppedCopyLeavesNothingToGiveBack() {
        put("list.qml", LIST)
        assertFailsWith<CancellationException> { ShellCopy.take(root, before) { throw CancellationException() } }
        assertNull(ShellCopy.left(before))
    }

    @Test
    fun anEditOfTheUserInAnotherPlaceStays() {
        put("list.qml", LIST)
        val difference = run { put("list.qml", JOINED) }
        put("list.qml", JOINED.replace("one", "one and a half").replace("import a", "import a\nimport mine"))
        assertEquals(emptyList(), difference.takeOut())
        assertEquals(LIST.replace("one", "one and a half").replace("import a", "import a\nimport mine"), root.resolve("list.qml").readText())
    }

    @Test
    fun anEditOfTheUserInTheSameLinesIsNamedAndChangesNothing() {
        put("list.qml", LIST)
        val difference = run {
            put("list.qml", JOINED)
            put("widget.qml", "widget")
        }
        put("list.qml", JOINED.replace("    fresence", "    fresence // mine"))
        val now = tree()
        assertEquals(listOf("list.qml"), difference.stuck())
        assertEquals(now, tree())
    }

    @Test
    fun linesTheUserTookOutByHandAreDone() {
        put("list.qml", LIST)
        val difference = run { put("list.qml", JOINED) }
        put("list.qml", JOINED.replace("    fresence\n", "").replace("two", "2"))
        assertEquals(emptyList(), difference.takeOut())
        assertEquals(LIST.replace("two", "2"), root.resolve("list.qml").readText())
    }

    @Test
    fun aFileOfTheAgentThatTheUserChangedIsNamed() {
        val difference = run { put("widget.qml", "widget") }
        put("widget.qml", "mine")
        assertEquals(listOf("widget.qml"), difference.stuck())
        assertEquals("mine", root.resolve("widget.qml").readText())
    }

    @Test
    fun aFileOfTheUserInAFolderOfTheAgentStays() {
        val difference = run { put("fresence/widget.qml", "widget") }
        put("fresence/mine.qml", "mine")
        assertEquals(emptyList(), difference.takeOut())
        assertEquals(setOf("fresence", "fresence/mine.qml"), tree().keys)
    }

    @Test
    fun nothingIsReadOrWrittenThroughALinkThatLeadsOutside() {
        val secret = outside.resolve("list.qml").also { it.writeText("not of the shell") }
        put("modules/list.qml", LIST)
        root.resolve("elsewhere").createSymbolicLinkPointingTo(outside)
        val difference = run {
            root.resolve("modules").toFile().deleteRecursively()
            root.resolve("modules").createSymbolicLinkPointingTo(outside)
        }
        assertFalse(difference.changes.any { it.path.startsWith("elsewhere") })
        assertEquals(emptyList(), difference.takeOut())
        assertEquals("not of the shell", secret.readText())
        assertFalse(root.resolve("modules").isSymbolicLink())
        assertEquals(LIST, root.resolve("modules/list.qml").readText())
    }

    @Test
    fun aFolderTheUserMadeALinkLaterIsNotWrittenThrough() {
        put("modules/list.qml", LIST)
        val difference = run { put("modules/list.qml", JOINED) }
        val moved = outside.resolve("list.qml").also { it.writeText(JOINED) }
        root.resolve("modules").toFile().deleteRecursively()
        root.resolve("modules").createSymbolicLinkPointingTo(outside)
        assertEquals(listOf("modules/list.qml"), difference.takeOut())
        assertEquals(JOINED, moved.readText())
    }

    @Test
    fun aKilledAppStillGivesTheFilesBack() {
        put("list.qml", LIST)
        val untouched = tree()
        ShellCopy.take(root, before)
        put("list.qml", "half of a li")
        put("widget.qml", "widget")
        val left = assertNotNull(ShellCopy.left(before))
        assertEquals(emptyList(), left.difference(kept).takeOut())
        assertEquals(untouched, tree())
        left.forget()
        assertNull(ShellCopy.left(before))
    }

    @Test
    fun aLargeFileIsSeenToChangeAndNotTakenBack() {
        val large = root.resolve("wall.png").also { it.writeBytes(ByteArray(3_000_000)) }
        val difference = run { large.writeBytes(ByteArray(3_000_001)) }
        assertEquals(listOf("wall.png"), difference.stuck())
        assertFalse(before.resolve("before/wall.png").exists())
    }

    @Test
    fun theGitFolderIsNamedAndNotCopied() {
        put(".git/config", "config")
        assertEquals(listOf(root.resolve(".git")), ShellCopy.take(root, before).gits)
        assertFalse(before.resolve("before/.git").exists())
    }

    @Test
    fun aKeptDifferenceIsReadAgain() {
        put("list.qml", LIST)
        run { put("list.qml", JOINED) }
        val read = assertNotNull(ShellDifference.left(kept))
        assertTrue(read.stands())
        assertEquals(emptyList(), read.takeOut())
        assertEquals(LIST, root.resolve("list.qml").readText())
    }

    @Test
    fun theShortestEditTurnsOneTextIntoTheOther() {
        repeat(300) { seed ->
            val random = Random(seed)
            fun lines() = List(random.nextInt(12)) { random.nextInt(4).toString() }
            val old = lines()
            val new = lines()
            val made = buildList {
                var at = 0
                for (hunk in checkNotNull(hunks(old, new))) {
                    addAll(old.subList(at, hunk.oldStart))
                    addAll(new.subList(hunk.newStart, hunk.newEnd))
                    at = hunk.oldEnd
                }
                addAll(old.subList(at, old.size))
            }
            assertContentEquals(new, made, "seed $seed")
        }
    }
}
