package app.fresence.desktop.windows

import app.fresence.desktop.linux.appName
import app.fresence.desktop.tempDir
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.SentryOptions
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WerCrashesTest {
    private fun report(appPath: String, appName: String = "Fresence.exe") = """
        Version=1
        EventType=APPCRASH
        EventTime=133700000000000000
        ReportType=2
        Sig[0].Name=Application Name
        Sig[0].Value=$appName
        Sig[1].Name=Application Version
        Sig[1].Value=0.6.4.0
        Sig[2].Name=Application Timestamp
        Sig[2].Value=66f1a2b3
        Sig[3].Name=Fault Module Name
        Sig[3].Value=ntdll.dll
        Sig[4].Name=Fault Module Version
        Sig[4].Value=10.0.22631.4317
        Sig[5].Name=Fault Module Timestamp
        Sig[5].Value=a1b2c3d4
        Sig[6].Name=Exception Code
        Sig[6].Value=c0000374
        Sig[7].Name=Exception Offset
        Sig[7].Value=0000000000117eb5
        AppPath=$appPath
    """.trimIndent().replace("\n", "\r\n")

    private val desktopReport = report("C:\\Users\\me\\AppData\\Local\\Programs\\Fresence\\desktop\\Fresence.exe")

    private fun utf16(text: String) = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)

    private val tmp = tempDir("wer").toFile()

    @AfterTest
    fun cleanUp() {
        tmp.deleteRecursively()
    }

    @Test
    fun heapCorruptionReportBecomesAFatalEventWithTheFaultModuleAndOffset() {
        val event = werCrashEvent(decodeWerReport(utf16(desktopReport)))!!
        val exception = event.exceptions!!.single()
        assertEquals(SentryLevel.FATAL, event.level)
        assertEquals("0.6.4", event.release)
        assertEquals("STATUS_HEAP_CORRUPTION (0xc0000374)", exception.type)
        assertEquals("windows_error_report", exception.mechanism!!.type)
        assertEquals(false, exception.mechanism!!.isHandled)
        val frame = exception.stacktrace!!.frames!!.single()
        assertEquals("ntdll.dll", frame.`package`)
        assertEquals("+0x117eb5", frame.function)
    }

    @Test
    fun utf8ReportsDecodeToo() {
        val event = werCrashEvent(decodeWerReport(desktopReport.toByteArray()))!!
        assertEquals("ntdll.dll", event.exceptions!!.single().stacktrace!!.frames!!.single().`package`)
    }

    @Test
    fun localizedSignatureNamesDoNotMatter() {
        val russian = desktopReport.replace("Sig[3].Name=Fault Module Name", "Sig[3].Name=Имя модуля с ошибкой")
            .replace("Sig[6].Name=Exception Code", "Sig[6].Name=Код исключения")
        val exception = werCrashEvent(decodeWerReport(utf16(russian)))!!.exceptions!!.single()
        assertEquals("STATUS_HEAP_CORRUPTION (0xc0000374)", exception.type)
        assertEquals("ntdll.dll", exception.stacktrace!!.frames!!.single().`package`)
    }

    @Test
    fun reportOfTheCliAgentIsIgnored() {
        val cli = report("C:\\Users\\me\\AppData\\Local\\Programs\\Fresence\\bin\\fresence.exe")
        assertNull(werCrashEvent(cli))
    }

    @Test
    fun aCrashOfTheTrayLauncherIsReported() {
        assertTrue(werCrashEvent(report("C:\\Users\\me\\AppData\\Local\\Programs\\Fresence\\desktop\\FresenceTray.exe")) != null)
    }

    @Test
    fun desktopPathMatchesWithoutRegardToCase() {
        assertTrue(werCrashEvent(report("c:\\x\\DESKTOP\\fresence.EXE")) != null)
    }

    @Test
    fun unknownExceptionCodeKeepsTheHexCode() {
        val event = werCrashEvent(desktopReport.replace("c0000374", "c0000409"))!!
        assertEquals("0xc0000409", event.exceptions!!.single().type)
    }

    @Test
    fun everyReportIsSentOnce() {
        val root = File(tmp, "ReportArchive")
        val crashDir = File(tmp, "crashes")
        val folder = File(root, "AppCrash_Fresence.exe_abc_def").apply { mkdirs() }
        File(folder, "Report.wer").writeBytes(utf16(desktopReport))
        val cliFolder = File(root, "AppCrash_fresence.exe_123_456").apply { mkdirs() }
        File(cliFolder, "Report.wer").writeBytes(utf16(report("C:\\bin\\fresence.exe")))
        File(root, "AppCrash_Fresence.exe_broken_000").mkdirs()
        val captured = mutableListOf<SentryEvent>()
        Sentry.init { options ->
            options.dsn = "https://key@localhost/1"
            options.beforeSend = SentryOptions.BeforeSendCallback { event, _ ->
                captured += event
                null
            }
        }

        reportWerCrashes(crashDir, listOf(root, File(tmp, "missing")))
        reportWerCrashes(crashDir, listOf(root))
        Sentry.close()

        assertEquals(1, captured.size)
        assertEquals(listOf("AppCrash_Fresence.exe_abc_def"), File(crashDir, "wer-sent.txt").readLines())
    }
}
