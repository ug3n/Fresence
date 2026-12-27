package app.fresence.ui.settings

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.RoomId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import kotlinx.coroutines.test.runCurrent
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardPhotoTest : MainClockTest() {
    private val sample = SampleAgent(DemoClock())
    private val written = mutableListOf<RoomId?>()
    private val agent = object : Agent by sample {
        override suspend fun setAvatar(room: RoomId?, image: ByteString) {
            written += room
            sample.setAvatar(room, image)
        }
    }

    private class Picker(override val sources: List<PhotoSource>, private val path: String? = "portrait.jpg") : PhotoSources {
        val opened = mutableListOf<PhotoSource>()

        override suspend fun pick(source: PhotoSource): String? {
            opened += source
            return path
        }
    }

    private fun photo() = closing(AvatarEditState(agent))

    @Test
    fun theCardOpensTheGalleryOfAPhoneAndTheFilesOfAComputerNeverTheCamera() = runTestOnMain {
        val phone = Picker(listOf(PhotoSource.CAMERA, PhotoSource.GALLERY))
        val computer = Picker(listOf(PhotoSource.FILE))

        photo().replace(null, phone)
        photo().replace(null, computer)
        runCurrent()

        assertEquals(listOf(PhotoSource.GALLERY), phone.opened)
        assertEquals(listOf(PhotoSource.FILE), computer.opened)
    }

    @Test
    fun aSecondTapWhileThePickerIsOpenOpensNoOther() = runTestOnMain {
        val picker = Picker(listOf(PhotoSource.FILE))
        val state = photo()

        repeat(3) { state.replace(null, picker) }
        runCurrent()

        assertEquals(1, picker.opened.size)
    }

    @Test
    fun aCancelledPickerAndBackFromTheCropBothReturnToTheCard() = runTestOnMain {
        val state = photo()
        state.replace(null, Picker(listOf(PhotoSource.FILE), path = null))
        runCurrent()
        assertFalse(state.ui.open)

        state.replace(null, Picker(listOf(PhotoSource.FILE)))
        runCurrent()
        assertNotNull(state.ui.preview)
        state.back()

        assertFalse(state.ui.open)
        assertTrue(written.isEmpty())
    }

    @Test
    fun theRoomsOwnPhotoIsReplacedWhereTheCardShowsItAndTheAccountsElsewhere() = runTestOnMain {
        sample.setAvatar(Sample.friends, sample.avatar("sample", CropRect(0, 0, 32)).toByteString())
        val state = photo()

        for (room in listOf(Sample.friends, Sample.weekend)) {
            state.replace(room, Picker(listOf(PhotoSource.FILE)))
            runCurrent()
            state.save(CropRect(0, 0, 16))
            runCurrent()
            assertFalse(state.ui.open)
        }

        assertEquals(listOf(Sample.friends, null), written)
    }

    @Test
    fun anUnreadableFileIsSaidOverTheCard() = runTestOnMain {
        val unreadable = ClientError.Failed("photo_unreadable")
        val state = closing(
            AvatarEditState(
                object : Agent by agent {
                    override suspend fun avatarPreview(path: String): ByteArray = throw unreadable
                },
            ),
        )

        state.replace(null, Picker(listOf(PhotoSource.FILE)))
        runCurrent()

        assertFalse(state.ui.open)
        assertNull(state.ui.pickFailure)
        assertEquals(listOf<ClientError>(unreadable), state.ui.failures)
    }
}
