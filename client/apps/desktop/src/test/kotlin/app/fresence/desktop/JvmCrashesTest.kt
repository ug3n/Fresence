package app.fresence.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JvmCrashesTest {
    private val windowsLog = """
        #
        # A fatal error has been detected by the Java Runtime Environment:
        #
        #  EXCEPTION_ACCESS_VIOLATION (0xc0000005) at pc=0x00007ffb1c2d1234, pid=4321, tid=8765
        #
        # JRE version: OpenJDK Runtime Environment Temurin-17.0.12+7 (17.0.12+7) (build 17.0.12+7)
        # Problematic frame:
        # C  [dwmapi.dll+0x1234]
        #

        ---------------  T H R E A D  ---------------

        Current thread (0x000001f2):  JavaThread "AWT-EventQueue-0" [_thread_in_native, id=8765]

        Native frames: (J=compiled Java code, j=interpreted, Vv=VM code, C=native code)
        C  [dwmapi.dll+0x1234]
        j  jdk.internal.foreign.abi.DowncallLinker.invoke(Ljava/lang/invoke/MethodHandle;)I+0
        J 1234 c2 app.fresence.desktop.windows.WindowsDwmKt.useMicaBackdrop(Ljava/awt/Window;)V (45 bytes) @ 0x00007ffb [0x00007ffb+0x0000000000000abc]
        v  ~StubRoutines::call_stub
        V  [jvm.dll+0x3a8f1b]

        Java frames: (J=compiled Java code, j=interpreted, Vv=VM code)
        j  jdk.internal.foreign.abi.DowncallLinker.invoke(Ljava/lang/invoke/MethodHandle;)I+0
    """.trimIndent()

    @Test
    fun crashBecomesAFatalEventWithTheSignalAndOutermostFrameFirst() {
        val event = jvmCrashEvent(windowsLog)!!
        val exception = event.exceptions!!.single()
        assertEquals("EXCEPTION_ACCESS_VIOLATION", exception.type)
        assertEquals(
            listOf(
                "jvm.dll" to "+0x3a8f1b",
                null to "~StubRoutines::call_stub",
                "app.fresence.desktop.windows.WindowsDwmKt" to "useMicaBackdrop",
                "jdk.internal.foreign.abi.DowncallLinker" to "invoke",
                "dwmapi.dll" to "+0x1234",
            ),
            exception.stacktrace!!.frames!!.map { (it.module ?: it.`package`) to it.function },
        )
        assertEquals(listOf("useMicaBackdrop"), exception.stacktrace!!.frames!!.filter { it.isInApp == true }.map { it.function })
    }

    @Test
    fun javaFramesJoinANativeStackThatStopsAtTheCrashedLibrary() {
        val log = """
            #  EXCEPTION_ACCESS_VIOLATION (0xc0000005) at pc=0x00007ffb1c2d1234, pid=4321, tid=8765

            Native frames: (J=compiled Java code, j=interpreted, Vv=VM code, C=native code)
            C  [skiko-windows-x64.dll+0x7a3b1]

            Java frames: (J=compiled Java code, j=interpreted, Vv=VM code)
            j  org.jetbrains.skia.FontMgrKt._nMakeDefault()J+0
            j  app.fresence.desktop.MainKt.main([Ljava/lang/String;)V+12
        """.trimIndent()

        val frames = jvmCrashEvent(log)!!.exceptions!!.single().stacktrace!!.frames!!

        assertEquals(listOf("main", "_nMakeDefault", "+0x7a3b1"), frames.map { it.function })
    }

    @Test
    fun linuxLibraryNamesKeepTheirPlusSigns() {
        val log = """
            #  SIGSEGV (0xb) at pc=0x00007f3a, pid=100, tid=101

            Native frames: (J=compiled Java code, j=interpreted, Vv=VM code, C=native code)
            C  [libstdc++.so.6+0xa1b2c]  std::terminate+0x10
        """.trimIndent()
        val exception = jvmCrashEvent(log)!!.exceptions!!.single()
        assertEquals("SIGSEGV", exception.type)
        assertEquals("libstdc++.so.6", exception.stacktrace!!.frames!!.single().`package`)
    }

    @Test
    fun vmErrorsWithoutASignalAreCrashesToo() {
        val log = """
            # There is insufficient memory for the Java Runtime Environment to continue.
            #  Out of Memory Error (os_windows.cpp:3616), pid=4321, tid=8765
        """.trimIndent()
        assertEquals("Out of Memory Error", jvmCrashEvent(log)!!.exceptions!!.single().type)
    }

    @Test
    fun fileWithoutACrashHeaderIsNotACrash() {
        assertNull(jvmCrashEvent("# Java VM: OpenJDK 64-Bit Server VM\n"))
    }

    @Test
    fun configuredCrashDirIsKeptWhenWritable() {
        val dir = File(tempDir("crashes").toFile(), "crashes")
        assertEquals(dir, writableCrashDir(dir, { null }, "/home/u"))
    }

    @Test
    fun readOnlyAppImageFallsBackToStateDir() {
        val readOnly = tempDir("opt").toFile().apply { setWritable(false) }
        val state = tempDir("state").toString()
        assertEquals(File(state, "fresence/crashes"), writableCrashDir(File(readOnly, "crashes"), { if (it == "XDG_STATE_HOME") state else null }, "/home/u"))
        assertEquals(File("/home/u/.local/state/fresence/crashes"), writableCrashDir(File(readOnly, "crashes"), { null }, "/home/u"))
    }
}
