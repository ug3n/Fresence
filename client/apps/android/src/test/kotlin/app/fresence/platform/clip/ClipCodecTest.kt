package app.fresence.platform.clip

import androidx.media3.common.MimeTypes
import kotlin.test.Test
import kotlin.test.assertEquals

class ClipCodecTest {
    private val hardwareAvc = VideoEncoder("c2.qti.avc.encoder", MimeTypes.VIDEO_H264, hardware = true, fitsClip = true)
    private val hardwareHevc = VideoEncoder("c2.qti.hevc.encoder", MimeTypes.VIDEO_H265, hardware = true, fitsClip = true)

    @Test
    fun aPhoneWithHardwareHevcRecordsHevc() {
        assertEquals(ClipCodec(MimeTypes.VIDEO_H265, "c2.qti.hevc.encoder"), chooseClipCodec(listOf(hardwareAvc, hardwareHevc)))
    }

    @Test
    fun aDeviceWithoutHevcRecordsH264() {
        assertEquals(ClipCodec(MimeTypes.VIDEO_H264, "c2.qti.avc.encoder"), chooseClipCodec(listOf(hardwareAvc)))
    }

    @Test
    fun anHevcEncoderTooSmallForTheClipIsSkipped() {
        val small = hardwareHevc.copy(fitsClip = false)

        assertEquals(MimeTypes.VIDEO_H264, chooseClipCodec(listOf(small, hardwareAvc)).mime)
    }

    @Test
    fun aSoftwareOnlyHevcEncoderIsSkipped() {
        val software = VideoEncoder("c2.android.hevc.encoder", MimeTypes.VIDEO_H265, hardware = false, fitsClip = true)

        assertEquals(MimeTypes.VIDEO_H264, chooseClipCodec(listOf(software, hardwareAvc)).mime)
    }

    @Test
    fun aDeviceWithNoFittingEncoderStillAsksForH264() {
        assertEquals(ClipCodec(MimeTypes.VIDEO_H264, null), chooseClipCodec(emptyList()))
    }
}
