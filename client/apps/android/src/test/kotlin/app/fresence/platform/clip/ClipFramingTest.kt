package app.fresence.platform.clip

import android.media.MediaFormat
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertFalse

@RunWith(RobolectricTestRunner::class)
class ClipFramingTest {
    @Test
    fun thePhotoCoversWhatTheViewfinderShowed() {
        assertFalse(clipVideoCapture(MediaFormat.MIMETYPE_VIDEO_AVC).isVideoStabilizationEnabled)
    }
}
