package app.fresence.platform.still

import androidx.compose.runtime.Composable
import app.fresence.platform.clip.SilentLog
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.StillShot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StillCameraTest {
    private val dir = File.createTempFile("still", "").apply {
        delete()
        mkdirs()
        deleteOnExit()
    }
    private var asked = mutableListOf<String>()
    private val clips = object : ClipRecorder {
        override var cameraPermitted = false
        override val permitted = false
        override var camera = ClipCamera.BACK

        override suspend fun requestPermissions(): Boolean {
            asked += "camera and microphone"
            return false
        }

        override suspend fun requestCamera(): Boolean {
            asked += "camera"
            cameraPermitted = true
            return true
        }

        @Composable
        override fun rememberSession(): ClipSession = error("a still opens no clip session")
    }
    private val still = CameraStillCamera(clips) { error("no session here") }
    private val shutter = StillShutter({ File.createTempFile("still-", ".jpg", dir) }, SilentLog)

    private fun left(): List<File> = dir.listFiles().orEmpty().toList()

    @Test
    fun aStillAsksForTheCameraAloneAndNeverTheMicrophone() = runTest {
        assertFalse(still.permitted)

        assertTrue(still.requestPermission())

        assertEquals(listOf("camera"), asked)
        assertTrue(still.permitted)
    }

    @Test
    fun aCameraChosenForAStillIsTheOneOfClips() {
        assertEquals(ClipCamera.BACK, still.camera)

        still.camera = ClipCamera.FRONT

        assertEquals(ClipCamera.FRONT, clips.camera)
    }

    @Test
    fun aTakenShotKeepsItsFile() = runTest {
        val shot = shutter.shoot { it.writeText("jpeg") }

        assertNotNull(shot)
        assertEquals("jpeg", File(shot.file).readText())
    }

    @Test
    fun aFailedShotLeavesNoFile() = runTest {
        val shot = shutter.shoot {
            it.writeText("half")
            throw IOException("camera closed")
        }

        assertNull(shot)
        assertEquals(emptyList(), left())
    }

    @Test
    fun aShotCancelledMidCaptureLeavesNoFileOnceTheCameraHasWrittenIt() = runTest {
        val written = CompletableDeferred<Unit>()
        var shot: StillShot? = null
        val taking = async {
            shot = shutter.shoot {
                written.await()
                it.writeText("jpeg")
            }
        }
        runCurrent()

        taking.cancel()
        written.complete(Unit)
        taking.join()

        assertNull(shot)
        assertEquals(emptyList(), left())
    }
}
