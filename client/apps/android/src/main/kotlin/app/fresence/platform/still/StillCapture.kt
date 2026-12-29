package app.fresence.platform.still

import androidx.camera.core.ImageCapture
import androidx.camera.core.takePicture
import java.io.File

internal class StillCapture {
    val useCase: ImageCapture = ImageCapture.Builder().build()

    suspend fun take(file: File, rotation: Int, mirrored: Boolean) {
        useCase.targetRotation = rotation
        val metadata = ImageCapture.Metadata().apply { isReversedHorizontal = mirrored }
        useCase.takePicture(ImageCapture.OutputFileOptions.Builder(file).setMetadata(metadata).build())
    }
}
