package app.fresence.demo

import androidx.compose.runtime.Composable
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.MediaShare
import app.fresence.ui.platform.MediaShared
import app.fresence.ui.platform.Platform

private val PlatformFaults = setOf(DemoFault.CRASH, DemoFault.CLIP, DemoFault.SHARE)

fun Platform.underFaults(faults: Set<DemoFault>): Platform = if (faults.any { it in PlatformFaults }) DemoPlatform(this, faults) else this

private class DemoPlatform(private val base: Platform, private val faults: Set<DemoFault>) : Platform by base {
    private var crashPending = DemoFault.CRASH in faults

    override val clipRecorder: ClipRecorder? = base.clipRecorder?.let { if (DemoFault.CLIP in faults) RefusingClipRecorder(it) else it }

    override val mediaShare: MediaShare? = base.mediaShare?.let { if (DemoFault.SHARE in faults) DemoShare else it }

    override fun takeCrashedLastRun(): Boolean = crashPending.also { crashPending = false } || base.takeCrashedLastRun()
}

private class RefusingClipRecorder(private val base: ClipRecorder) : ClipRecorder by base {
    @Composable
    override fun rememberSession(): ClipSession = RefusingClipSession(base.rememberSession())
}

private class RefusingClipSession(base: ClipSession) : ClipSession by base {
    override suspend fun finish(cut: ClipCut?): ClipResult<String> = ClipResult.Failed
}

private object DemoShare : MediaShare {
    override suspend fun share(file: String, mime: String): MediaShared = if (mime.startsWith("video")) MediaShared.SAVED else MediaShared.COPIED
}
