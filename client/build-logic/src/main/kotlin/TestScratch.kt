import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

abstract class TestScratch :
    BuildService<BuildServiceParameters.None>,
    AutoCloseable {
    private val disk = ownFolder(File(System.getProperty("java.io.tmpdir")))
    private val memory = File("/dev/shm").takeIf(File::canWrite)?.let(::ownFolder)

    fun jvmArgs() = listOf("-Djava.io.tmpdir=$disk", "-Dfresence.test.memory-dir=${memory ?: disk}")

    override fun close() = listOfNotNull(disk, memory).forEach(::delete)

    private fun ownFolder(root: File): File {
        root.listFiles { file -> isOfDeadProcess(file.name) }?.forEach(::delete)
        return File(root, PREFIX + ProcessHandle.current().pid()).apply { mkdirs() }
    }

    private fun isOfDeadProcess(name: String): Boolean {
        val pid = name.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toLongOrNull() ?: return false
        return ProcessHandle.of(pid).isEmpty
    }

    private fun delete(file: File) {
        if (Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)) file.listFiles()?.forEach(::delete)
        file.delete()
    }

    private companion object {
        const val PREFIX = "ft-"
    }
}
