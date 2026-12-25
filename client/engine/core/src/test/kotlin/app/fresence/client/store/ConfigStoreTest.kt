package app.fresence.client.store

import app.fresence.client.RecordingLogger
import app.fresence.client.tempDir
import app.fresence.client.testEnv
import fresence.local.v1.Command
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

private fun TestScope.open(file: File) = ConfigStore(testEnv(RecordingLogger()), file)

private val UPTIME = Command(id = "up", command = "uptime", interval_s = 60)

class ConfigStoreTest {
    @Test
    fun aCommandEditReturnsOnlyAfterTheDiskWrite() = runTest {
        val file = File(tempDir(), "config.pb")
        open(file).edit { it.copy(commands = listOf(UPTIME)) }
        assertEquals(listOf(UPTIME), open(file).state.value.commands)
    }

    @Test
    fun aCommandEditWhoseCallerIsCancelledStillReachesTheDisk() = runTest {
        val file = File(tempDir(), "config.pb")
        val store = open(file)
        val edit = launch(start = CoroutineStart.UNDISPATCHED) { store.edit { it.copy(commands = listOf(UPTIME)) } }
        edit.cancel()
        advanceUntilIdle()
        assertEquals(listOf(UPTIME), open(file).state.value.commands)
    }
}
