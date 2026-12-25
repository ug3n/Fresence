package app.fresence.client.store

import app.fresence.client.runtime.Logger
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileAttribute
import java.nio.file.attribute.PosixFilePermissions

private const val OWNER_FILE = "rw-------"
private const val OWNER_DIR = "rwx------"

private val posixSupported = "posix" in FileSystems.getDefault().supportedFileAttributeViews()

private val directoriesOpenAsFiles = !System.getProperty("os.name").orEmpty().startsWith("Windows")

private fun syncDirectory(dir: Path) {
    if (!directoriesOpenAsFiles) return
    FileChannel.open(dir, StandardOpenOption.READ).use { it.force(true) }
}

private fun ownerOnly(permissions: String): Array<FileAttribute<*>> =
    if (posixSupported) arrayOf(PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(permissions))) else emptyArray()

private fun restrict(path: Path, permissions: String, log: Logger) {
    if (!posixSupported) return
    try {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(permissions))
    } catch (e: IOException) {
        log.warn("store_permissions_kept", "file" to path.fileName.toString(), cause = e)
    } catch (e: UnsupportedOperationException) {
        log.warn("store_permissions_kept", "file" to path.fileName.toString(), cause = e)
    }
}

internal fun ownerDirectory(dir: File, log: Logger) {
    Files.createDirectories(dir.toPath(), *ownerOnly(OWNER_DIR))
    restrict(dir.toPath(), OWNER_DIR, log)
}

internal fun createOwnerFile(file: File) {
    if (file.exists()) return
    try {
        Files.createFile(file.toPath(), *ownerOnly(OWNER_FILE))
    } catch (_: FileAlreadyExistsException) {
        return
    }
}

internal fun restrictToOwner(file: File, log: Logger) {
    if (file.exists()) restrict(file.toPath(), OWNER_FILE, log)
}

class AtomicFile(private val base: File) {
    private val pending = File(base.path + ".new")

    fun read(): ByteArray? {
        recover()
        return try {
            base.readBytes()
        } catch (_: FileNotFoundException) {
            null
        }
    }

    fun write(data: ByteArray) {
        recover()
        val dir = base.absoluteFile.parentFile.toPath()
        Files.createDirectories(dir, *ownerOnly(OWNER_DIR))
        val pendingPath = pending.toPath()
        Files.deleteIfExists(pendingPath)
        try {
            FileChannel.open(pendingPath, setOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), *ownerOnly(OWNER_FILE)).use { channel ->
                Channels.newOutputStream(channel).write(data)
                channel.force(true)
            }
            Files.move(pendingPath, base.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(pendingPath)
        }
        syncDirectory(dir)
    }

    fun delete() {
        base.delete()
        pending.delete()
    }

    private fun recover() {
        if (pending.exists() && base.exists()) pending.delete()
    }
}
