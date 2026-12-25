package app.fresence.ui.onboarding.sample

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

private val directory: File by lazy {
    val ownerOnly = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
    val dir = runCatching { Files.createTempDirectory("fresence-sample-media", ownerOnly) }.getOrElse { Files.createTempDirectory("fresence-sample-media") }
    dir.toFile().also { it.deleteOnExit() }
}

actual suspend fun writeSampleFile(name: String, bytes: ByteArray): String? = withContext(Dispatchers.IO) {
    val file = File(directory, name)
    if (!file.exists()) {
        val partial = Files.createTempFile(directory.toPath(), name, ".part")
        Files.write(partial, bytes)
        Files.move(partial, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        file.deleteOnExit()
    }
    file.path
}
