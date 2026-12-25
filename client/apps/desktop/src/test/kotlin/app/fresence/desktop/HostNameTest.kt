package app.fresence.desktop

import app.fresence.desktop.os.HostOs
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteExisting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

object PrintHostName {
    @JvmStatic
    fun main(args: Array<String>) = println(hostName())
}

class HostNameTest {
    @Test
    fun `a machine whose name does not resolve still has its device name`() {
        if (HostOs.current == HostOs.WINDOWS) return
        val noNames = createTempFile("hosts")
        try {
            val java = ProcessHandle.current().info().command().get()
            val printed = printed(java, "-Djdk.net.hosts.file=$noNames", "-cp", System.getProperty("java.class.path"), PrintHostName::class.java.name)
            assertEquals(printed("uname", "-n"), printed)
        } finally {
            noNames.deleteExisting()
        }
    }

    private fun printed(vararg command: String): String {
        val process = ProcessBuilder(*command).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        assertTrue(process.waitFor(30, TimeUnit.SECONDS), command.first())
        return process.inputStream.bufferedReader().readText().trim()
    }
}
