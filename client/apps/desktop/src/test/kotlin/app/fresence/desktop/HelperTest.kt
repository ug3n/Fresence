package app.fresence.desktop

import app.fresence.client.RecordingLog
import app.fresence.desktop.os.HostOs
import app.fresence.desktop.os.capabilitiesOf
import app.fresence.desktop.windows.WindowsHelper
import app.fresence.protocol.HelperApp
import app.fresence.protocol.HelperEvent
import app.fresence.protocol.HelperEventEvent
import app.fresence.protocol.HelperMediaSession
import app.fresence.protocol.HelperReply
import app.fresence.protocol.HelperRequest
import app.fresence.protocol.HelperRequestMethod
import app.fresence.protocol.HelperResult
import app.fresence.protocol.LocalError
import app.fresence.protocol.LocalErrorName
import app.fresence.protocol.ProtocolJson
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val FAIL_ARG = "--fail"
private const val SILENT_ARG = "--silent"
private const val EVENT_ARG = "--event"
private const val HANG_ARG = "--hang"

object FakeHelper {
    @JvmStatic
    fun main(args: Array<String>) {
        if (HANG_ARG in args) {
            System.out.close()
            Thread.sleep(Long.MAX_VALUE)
        }
        generateSequence(::readlnOrNull).forEach { line ->
            val request = ProtocolJson.decodeFromString<HelperRequest>(line)
            if (EVENT_ARG in args) println(ProtocolJson.encodeToString(HelperEvent(HelperEventEvent.MEDIA_CHANGED)))
            @Suppress("ktlint:standard:max-line-length")
            val reply = when {
                SILENT_ARG in args -> return@forEach
                FAIL_ARG in args -> HelperReply(id = request.id, error = LocalError(name = LocalErrorName.FAILED, message = "start menu is gone"))
                request.method == HelperRequestMethod.MEDIA_SESSIONS ->
                    HelperReply(
                        id = request.id,
                        result = HelperResult(sessions = listOf(HelperMediaSession(appId = "Spotify.exe", playing = true, title = "Song"))),
                    )
                else -> HelperReply(
                    id = request.id,
                    result = HelperResult(apps = listOf(HelperApp(id = "Firefox", label = "Firefox, icons=${request.params?.icons}"))),
                )
            }
            println(ProtocolJson.encodeToString(reply))
        }
    }
}

private fun fakeHelper(vararg args: String): List<String> =
    listOf(ProcessHandle.current().info().command().get(), "-cp", System.getProperty("java.class.path"), FakeHelper::class.java.name, *args)

class HelperTest {
    private val uncaught = CopyOnWriteArrayList<Throwable>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> uncaught += e })
    private val log = RecordingLog("helper")
    private val helpers = mutableListOf<Helper>()

    @AfterTest
    fun stop() {
        helpers.forEach { it.close() }
        runBlocking<Unit> { withTimeout(10.seconds) { scope.coroutineContext.job.cancelAndJoin() } }
        assertEquals(emptyList(), uncaught)
    }

    private fun started(command: List<String>) = Helper(command, log, callTimeout = 5.seconds, restartBackoff = 50.milliseconds).also {
        helpers += it
        it.start(scope)
    }

    @Test
    fun answersMediaSessionsAndInstalledApps(): Unit = runBlocking {
        val helper = started(fakeHelper())

        assertEquals("Song", helper.mediaSessions().sessions?.single()?.title)
        assertEquals(listOf("Firefox, icons=true"), helper.installed(icons = true).map { it.label })
    }

    @Test
    fun aMediaChangeLineSignalsWithoutTakingAReplySlot(): Unit = runBlocking {
        val helper = started(fakeHelper(EVENT_ARG))
        val changed = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5.seconds) { helper.mediaChanges.first() } }

        assertEquals("Song", helper.mediaSessions().sessions?.single()?.title)
        changed.await()
        assertTrue(log.errors.isEmpty(), "errors: ${log.errors}")
    }

    @Test
    fun anErrorReplyFailsTheCall(): Unit = runBlocking {
        val helper = started(fakeHelper(FAIL_ARG))

        val error = assertFailsWith<IOException> { helper.installed(icons = false) }
        assertEquals("helper INSTALLED_APPS: start menu is gone", error.message)
    }

    @Test
    fun aCallWithoutAReplyRestartsTheChild(): Unit = runBlocking {
        val helper = Helper(fakeHelper(SILENT_ARG), log, callTimeout = 1.seconds, restartBackoff = 50.milliseconds).also {
            helpers += it
            it.start(scope)
        }
        withTimeout(10.seconds) { while (helper.pid == null) delay(20) }
        val first = assertNotNull(helper.pid)

        assertFailsWith<IOException> { helper.mediaSessions() }

        withTimeout(10.seconds) { while (helper.pid.let { it == null || it == first }) delay(20) }
        assertTrue(log.has("helper_exited"))
    }

    @Test
    fun aChildThatClosesItsOutputButStaysAliveIsKilledAndRestarted(): Unit = runBlocking {
        val helper = Helper(fakeHelper(HANG_ARG), log, callTimeout = 1.seconds, restartBackoff = 50.milliseconds, exitWait = 200.milliseconds).also {
            helpers += it
            it.start(scope)
        }
        withTimeout(10.seconds) { while (helper.pid == null) delay(20) }
        val first = assertNotNull(helper.pid)

        withTimeout(10.seconds) { while (helper.pid.let { it == null || it == first }) delay(20) }
        assertTrue(log.has("helper_exited"))
    }

    @Test
    fun startsAgainAfterTheChildDies(): Unit = runBlocking {
        val helper = started(fakeHelper())
        helper.mediaSessions()
        val first = assertNotNull(helper.pid)

        ProcessHandle.of(first).get().destroyForcibly()

        withTimeout(10.seconds) { while (helper.pid.let { it == null || it == first }) delay(20) }
        assertNotEquals(first, helper.pid)
        helper.mediaSessions()
        assertTrue(log.has("helper_exited"))
    }

    @Test
    fun aHelperKilledByWindowsAtSessionEndIsNoError() {
        log.helperExited(0x40010004)
        log.helperExited(1)

        assertEquals(listOf("helper_terminated_by_system", "helper_exited"), log.events)
        assertEquals(listOf("helper_exited"), log.errors)
    }

    @Test
    fun failsFastWhenTheBinaryIsMissing(): Unit = runBlocking {
        val missing = started(listOf("/nonexistent/fresence-helper.exe"))

        assertFailsWith<IOException> { missing.mediaSessions() }
        assertTrue(log.has("helper_start_failed"))
    }
}

class HelperCommandTest {
    private val resources = Files.createTempDirectory("app-resources").toFile()

    @AfterTest
    fun cleanUp() {
        resources.deleteRecursively()
    }

    @Test
    fun explicitPathWinsOverTheBundledBinary() {
        File(resources, "fresence-helper.exe").createNewFile()

        assertEquals(listOf("C:\\dev\\fresence-helper.exe"), helperCommand("C:\\dev\\fresence-helper.exe", resources.path, WindowsHelper))
    }

    @Test
    fun runsTheBinaryBundledInTheAppImage() {
        val bundled = File(resources, "fresence-helper.exe").apply { createNewFile() }

        assertEquals(listOf(bundled.path), helperCommand(null, resources.path, WindowsHelper))
    }

    @Test
    fun fallsBackToPathWithoutABundledHelper() {
        assertEquals(listOf("fresence-helper.exe"), helperCommand(null, resources.path, WindowsHelper))
        assertEquals(listOf("fresence-helper.exe"), helperCommand(null, null, WindowsHelper))
    }

    @Test
    fun linuxRunsNoHelper() {
        File(resources, "fresence-helper.exe").createNewFile()

        assertNull(helperCommand("/opt/dev/fresence-helper", resources.path, capabilitiesOf(HostOs.LINUX).helper))
    }
}
