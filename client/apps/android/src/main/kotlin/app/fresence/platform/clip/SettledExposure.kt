package app.fresence.platform.clip

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult

// The states CameraX itself waits for before a flash photo; a camera that reports none is not waited for.
private val Settled = setOf(
    null,
    CaptureResult.CONTROL_AE_STATE_CONVERGED,
    CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED,
    CaptureResult.CONTROL_AE_STATE_LOCKED,
)

internal class SettledExposure(private val settled: () -> Unit) : CameraCaptureSession.CaptureCallback() {
    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
        if (result.get(CaptureResult.CONTROL_AE_STATE) in Settled) settled()
    }
}
