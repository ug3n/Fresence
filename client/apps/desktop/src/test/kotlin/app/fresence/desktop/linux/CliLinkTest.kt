package app.fresence.desktop.linux

import app.fresence.desktop.os.HostOs
import org.junit.Assume.assumeFalse
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class CliLinkTest {
    private val root = createTempDirectory("cli-link")
    private val binDir = root.resolve("bin").createDirectories()
    private val resources = root.resolve("app/lib/app/resources").createDirectories()
    private val launcher = executable(root.resolve("app/bin").createDirectories().resolve("Fresence"))
    private val link = binDir.resolve("fresence")

    @AfterTest
    fun cleanUp() = root.deleteRecursively()

    private fun executable(path: Path): Path {
        path.writeText("#!/bin/sh\n")
        path.toFile().setExecutable(true)
        return path
    }

    private fun installed(launcherTarget: Path = launcher): Path {
        assumeFalse(HostOs.current == HostOs.WINDOWS)
        binDir.resolve("fresence-desktop").createSymbolicLinkPointingTo(launcherTarget)
        return executable(resources.resolve("fresence"))
    }

    private fun ensure() = ensureCliLink(binDir, launcher, resources)

    @Test
    fun linksTheCommandBesideTheLauncherLink() {
        val cli = installed()

        assertTrue(ensure())
        assertTrue(ensure())
        assertEquals(cli, Files.readSymbolicLink(link))
    }

    @Test
    fun linksNothingWithoutALauncherLink() {
        assumeFalse(HostOs.current == HostOs.WINDOWS)
        executable(resources.resolve("fresence"))

        assertFalse(ensure())
        assertFalse(Files.exists(link, NOFOLLOW_LINKS))
    }

    @Test
    fun linksNothingWhenTheLauncherLinkIsAnotherCopy() {
        installed(launcherTarget = executable(root.resolve("other")))

        assertFalse(ensure())
        assertFalse(Files.exists(link, NOFOLLOW_LINKS))
    }

    @Test
    fun linksNothingWhenTheImageHasNoCommand() {
        installed().toFile().delete()

        assertFalse(ensure())
        assertFalse(Files.exists(link, NOFOLLOW_LINKS))
    }

    @Test
    fun keepsAFileOfAnotherProgram() {
        installed()
        link.writeText("mine")

        assertFalse(ensure())
        assertEquals("mine", link.readText())
    }

    @Test
    fun keepsALinkOfAnotherProgramEvenADanglingOne() {
        installed()
        val foreign = root.resolve("gone")
        link.createSymbolicLinkPointingTo(foreign)

        assertFalse(ensure())
        assertEquals(foreign, Files.readSymbolicLink(link))
    }
}
