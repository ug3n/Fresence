package app.fresence.ui.rooms

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.MediaItem
import app.fresence.uikit.runSkikoComposeUiTest
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MediaFilesTest {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun livePhoto(): MediaItem = agent.model.value.media.items.values.flatten().filter { it.ref.kind == Kind.KIND_PHOTO }.minBy { it.expiresAt }

    private fun ComposeUiTest.until(check: () -> Boolean) = waitUntil(timeoutMillis = 20_000, condition = check)

    @Test
    fun aPostHasNoPathUntilTheAgentHasItsFileAndThenReadsItFromTheModel() = runSkikoComposeUiTest {
        val files = MediaFiles(agent, scope)
        val item = livePhoto()
        val key = item.ref.id.bytes.hex()
        assertNull(files.file(key))

        files.show("card", setOf(item.ref.id))
        until { files.file(key) != null }

        assertEquals(agent.model.value.media.files[item.ref.id], files.file(key))
        assertTrue(File(assertNotNull(files.file(key))).exists())
        scope.cancel()
    }

    @Test
    fun aLentPostHasItsPathAndTheAgentIsNeverAskedForIt() = runSkikoComposeUiTest {
        val asked = CopyOnWriteArrayList<Set<app.fresence.model.MediaId>>()
        val watching = object : app.fresence.model.Agent by agent {
            override fun mediaOnScreen(ids: Set<app.fresence.model.MediaId>) {
                asked += ids
            }
        }
        val files = MediaFiles(watching, scope)
        val lent = app.fresence.model.MediaId(ByteArray(16) { 7 }.let { okio.ByteString.of(*it) })
        files.lend(lent.bytes.hex(), "/tmp/lent.jpg")

        files.show("sample", setOf(lent))

        assertEquals("/tmp/lent.jpg", files.file(lent.bytes.hex()))
        assertTrue(asked.all { lent !in it })
        files.returnLent()
        assertNull(files.file(lent.bytes.hex()))
        scope.cancel()
    }

    @Test
    fun aPostTheServerNoLongerHasIsUnavailable() = runSkikoComposeUiTest {
        val item = livePhoto()
        val gone = SampleAgent(clock, agent.model.value.let { it.copy(media = it.media.copy(unavailable = setOf(item.ref.id))) })
        val files = MediaFiles(gone, scope)

        assertTrue(files.unavailable(item.ref.id.bytes.hex()))
        assertFalse(files.unavailable("00".repeat(16)))
        scope.cancel()
    }

    @Test
    fun theDirectoryAndTheFilesAreOwnerOnly() = runSkikoComposeUiTest {
        val files = MediaFiles(agent, scope)
        val item = livePhoto()
        files.show("card", setOf(item.ref.id))
        until { files.file(item.ref.id.bytes.hex()) != null }
        val file = File(assertNotNull(files.file(item.ref.id.bytes.hex())))

        if (Files.getFileStore(file.toPath()).supportsFileAttributeView("posix")) {
            val read = PosixFilePermission.OWNER_READ
            val write = PosixFilePermission.OWNER_WRITE
            assertEquals(setOf(read, write, PosixFilePermission.OWNER_EXECUTE), Files.getPosixFilePermissions(file.parentFile.toPath()))
            assertEquals(setOf(read, write), Files.getPosixFilePermissions(file.toPath()))
        }
        scope.cancel()
    }

    @Test
    fun aScopeOnOneDispatcherLikeTheMainOneNeverRacesItsOwnState() = runSkikoComposeUiTest {
        val failures = CopyOnWriteArrayList<Throwable>()
        val posts = agent.model.value.media.items.values.flatten().map { it.ref.id }
        val dispatcher = Dispatchers.Default.limitedParallelism(1)
        repeat(RACE_ROUNDS) {
            val own = CoroutineScope(SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, error -> failures += error })
            val files = MediaFiles(agent, own)
            runBlocking(dispatcher) { files.show("card", posts.toSet()) }
            until { posts.all { files.file(it.bytes.hex()) != null } }
            own.cancel()
        }
        assertEquals(emptyList(), failures)
    }

    private companion object {
        const val RACE_ROUNDS = 60
    }
}
