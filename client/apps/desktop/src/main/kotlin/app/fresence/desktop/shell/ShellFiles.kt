package app.fresence.desktop.shell

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.moveTo
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

private const val MAX_FILE_BYTES = 2L * 1024 * 1024
private const val MAX_FILES = 50_000
private const val MAX_TOTAL_BYTES = 300L * 1024 * 1024
private const val GIT = ".git"
private const val ENTRIES = "entries.json"
private const val CHANGES = "changes.json"
private const val BEFORE = "before"
private const val AFTER = "after"
private val format = Json { ignoreUnknownKeys = true }

@Serializable
internal sealed interface Entry {
    @Serializable
    @SerialName("file")
    data class Plain(val sum: String, val mode: String) : Entry

    /** Too large to keep a copy of, so a change in it is seen and cannot be taken back. */
    @Serializable
    @SerialName("large")
    data class Large(val size: Long, val modified: Long) : Entry

    @Serializable
    @SerialName("link")
    data class Link(val target: String) : Entry

    @Serializable
    @SerialName("folder")
    data object Folder : Entry
}

@Serializable
internal data class Change(val path: String, val before: Entry? = null, val after: Entry? = null)

@Serializable
private class Entries(val root: String, val entries: Map<String, Entry>)

@Serializable
private class Changes(val root: String, val changes: List<Change>)

internal class FolderTooLargeException : IOException("shell_folder_too_large")

private class Scan(val entries: Map<String, Entry>, val gits: List<Path>)

private fun sumOf(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

private fun entryOf(file: Path): Entry? = when {
    file.isSymbolicLink() -> Entry.Link(Files.readSymbolicLink(file).toString())
    !file.exists(NOFOLLOW_LINKS) -> null
    file.isDirectory(NOFOLLOW_LINKS) -> Entry.Folder
    file.fileSize() > MAX_FILE_BYTES -> Entry.Large(file.fileSize(), Files.getLastModifiedTime(file, NOFOLLOW_LINKS).toMillis())
    else -> Entry.Plain(sumOf(file.readBytes()), PosixFilePermissions.toString(Files.getPosixFilePermissions(file, NOFOLLOW_LINKS)))
}

/** Links are not followed, so nothing outside of `root` is read. */
private fun scan(root: Path, check: () -> Unit = {}): Scan {
    val entries = sortedMapOf<String, Entry>()
    val gits = mutableListOf<Path>()
    var bytes = 0L
    fun add(file: Path) {
        check()
        val entry = entryOf(file) ?: return
        entries[file.relativeTo(root).invariantSeparatorsPathString] = entry
        if (entry is Entry.Plain) bytes += file.fileSize()
        if (entries.size > MAX_FILES || bytes > MAX_TOTAL_BYTES) throw FolderTooLargeException()
    }
    Files.walkFileTree(
        root,
        object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult = when {
                dir.fileName.toString() == GIT -> FileVisitResult.SKIP_SUBTREE.also { gits.add(dir) }
                else -> FileVisitResult.CONTINUE.also { if (dir != root) add(dir) }
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile || attrs.isSymbolicLink) add(file)
                return FileVisitResult.CONTINUE
            }
        },
    )
    return Scan(entries, gits)
}

/** The shell's folder as it was before a run, kept on the disk so that a killed app can still give it back. */
internal class ShellCopy private constructor(private val directory: Path, val root: Path, private val entries: Map<String, Entry>) {
    /** Everything that differs now, with both sides kept in `into`. */
    fun difference(into: Path): ShellDifference {
        val now = scan(root).entries
        val changes = (entries.keys + now.keys).sorted()
            .map { Change(it, entries[it], now[it]) }
            .filter { it.before != it.after }
        clear(into)
        for (change in changes) {
            if (change.before is Entry.Plain) directory.resolve(BEFORE).resolve(change.path).copyInto(into.resolve(BEFORE).resolve(change.path))
            if (change.after is Entry.Plain) root.resolve(change.path).copyInto(into.resolve(AFTER).resolve(change.path))
        }
        return ShellDifference(into, root, changes).also { it.save() }
    }

    fun forget() = clear(directory)

    companion object {
        class Taken(val copy: ShellCopy, val gits: List<Path>)

        /** The list of entries is written last: without it there was no run and nothing to give back. `check` stops the copy by throwing. */
        fun take(root: Path, directory: Path, check: () -> Unit = {}): Taken {
            clear(directory)
            val scan = scan(root, check)
            for ((path, entry) in scan.entries) {
                if (entry !is Entry.Plain) continue
                check()
                root.resolve(path).copyInto(directory.resolve(BEFORE).resolve(path))
            }
            directory.createDirectories()
            replace(directory.resolve(ENTRIES), format.encodeToString(Entries(root.toString(), scan.entries)).encodeToByteArray())
            return Taken(ShellCopy(directory, root, scan.entries), scan.gits)
        }

        fun left(directory: Path): ShellCopy? {
            val file = directory.resolve(ENTRIES)
            if (!file.exists()) return null
            val kept = format.decodeFromString<Entries>(file.readText())
            return ShellCopy(directory, Path.of(kept.root), kept.entries)
        }
    }
}

/** What one run changed in the shell's folder, with both sides of every file. */
internal class ShellDifference(val directory: Path, val root: Path, val changes: List<Change>) {
    fun save() {
        directory.createDirectories()
        replace(directory.resolve(CHANGES), format.encodeToString(Changes(root.toString(), changes)).encodeToByteArray())
    }

    /** Whether any file the run left is still there. */
    fun stands(): Boolean = changes.any { it.after is Entry.Plain && root.resolve(it.path).exists(NOFOLLOW_LINKS) }

    fun texts(): Sequence<String> = changes.asSequence().filter { it.after is Entry.Plain }
        .mapNotNull { textOf(directory.resolve(AFTER).resolve(it.path).readBytes()) }

    /** The paths that cannot be taken out as they are now: edited since in the same lines, or no copy of them was kept. */
    fun stuck(): List<String> = plan().filter { it.stuck }.map { it.path }

    /** Takes out all it can and gives the paths that stay. */
    fun takeOut(): List<String> {
        val steps = plan()
        steps.sortedByDescending { it.path }.forEach { it.clear?.invoke() }
        steps.sortedBy { it.path }.forEach { it.giveBack?.invoke() }
        return steps.filter { it.stuck }.map { it.path }
    }

    private class Step(val path: String, val clear: (() -> Unit)? = null, val giveBack: (() -> Unit)? = null, val stuck: Boolean = false)

    private fun plan(): List<Step> {
        val links = changes.filter { it.after is Entry.Link && entryOf(root.resolve(it.path)) == it.after }.map { root.resolve(it.path) }.toSet()
        return changes.map { step(it, links) }
    }

    /** `links` are those of the run, which are gone before anything is given back. */
    private fun step(change: Change, links: Set<Path>): Step {
        val file = root.resolve(change.path)
        val parents = generateSequence(file.parent) { it.parent }.takeWhile { it != root }
        if (file.normalize() != file || !file.startsWith(root)) return Step(change.path, stuck = true)
        if (parents.any { it.isSymbolicLink() && it !in links }) return Step(change.path, stuck = true)
        val now = if (parents.any { it in links }) null else entryOf(file)
        val sameKind = change.before != null && change.before::class == change.after?.let { it::class }
        return when {
            now == change.before -> Step(change.path)
            sameKind -> changed(change, file, now)
            now == null || now == change.after -> replaced(change, file, now)
            else -> Step(change.path, stuck = true)
        }
    }

    private fun changed(change: Change, file: Path, now: Entry?): Step {
        val before = change.before
        return when {
            now == null -> Step(change.path)
            before is Entry.Plain && now == change.after -> Step(change.path, giveBack = { replace(file, kept(BEFORE, change), before.mode) })
            before is Entry.Plain && now is Entry.Plain -> merged(change, file, now)
            before is Entry.Link && now == change.after -> Step(change.path, clear = { file.deleteIfExists() }, giveBack = { link(file, before) })
            else -> Step(change.path, stuck = true)
        }
    }

    private fun merged(change: Change, file: Path, now: Entry.Plain): Step {
        val before = textOf(kept(BEFORE, change))
        val after = textOf(kept(AFTER, change))
        val current = textOf(file.readBytes())
        if (before == null || after == null || current == null) return Step(change.path, stuck = true)
        val merged = takenOut(before, after, current)
        return Step(change.path, giveBack = { replace(file, merged.text.encodeToByteArray(), now.mode) }, stuck = !merged.complete)
    }

    /** A folder that the user put something into stays. */
    private fun replaced(change: Change, file: Path, now: Entry?): Step {
        val clear: (() -> Unit)? = when (now) {
            null -> null
            Entry.Folder -> ({ if (file.listDirectoryEntries().isEmpty()) file.deleteIfExists() })
            else -> ({ file.deleteIfExists() })
        }
        return when (val before = change.before) {
            null -> Step(change.path, clear)
            is Entry.Plain -> Step(change.path, clear, giveBack = { replace(file, kept(BEFORE, change), before.mode) })
            is Entry.Link -> Step(change.path, clear, giveBack = { link(file, before) })
            Entry.Folder -> Step(change.path, clear, giveBack = { file.createDirectories() })
            is Entry.Large -> Step(change.path, stuck = true)
        }
    }

    private fun kept(side: String, change: Change) = directory.resolve(side).resolve(change.path).readBytes()

    companion object {
        fun left(directory: Path): ShellDifference? {
            val file = directory.resolve(CHANGES)
            if (!file.exists()) return null
            val kept = format.decodeFromString<Changes>(file.readText())
            return ShellDifference(directory, Path.of(kept.root), kept.changes)
        }
    }
}

private fun textOf(bytes: ByteArray): String? = try {
    bytes.decodeToString(throwOnInvalidSequence = true).takeUnless { '\u0000' in it }
} catch (_: CharacterCodingException) {
    null
}

private fun Path.copyInto(target: Path) {
    target.createParentDirectories()
    target.writeBytes(readBytes())
}

private fun replace(file: Path, bytes: ByteArray, mode: String? = null) {
    file.createParentDirectories()
    val part = createTempFile(file.parent, ".fresence")
    try {
        part.writeBytes(bytes)
        if (mode != null) Files.setPosixFilePermissions(part, PosixFilePermissions.fromString(mode))
        part.moveTo(file, ATOMIC_MOVE)
    } finally {
        part.deleteIfExists()
    }
}

private fun link(file: Path, link: Entry.Link) {
    file.createParentDirectories()
    Files.createSymbolicLink(file, Path.of(link.target))
}

@OptIn(ExperimentalPathApi::class)
internal fun clear(directory: Path) = directory.deleteRecursively()

internal inline fun <reified T> readKept(file: Path): T? = if (file.exists()) format.decodeFromString<T>(file.readText()) else null

internal inline fun <reified T> keep(file: Path, value: T) = file.createParentDirectories().writeText(format.encodeToString(value))
