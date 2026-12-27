package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import app.fresence.desktop.tempDir
import fresence.local.v1.QuickActions
import java.awt.Color
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.abs

private val PhotosAndClips = hasContentDescription("Photos and clips") and hasClickAction()
private val ChooseAFile = hasText("Choose a file") and hasClickAction()
private val Send = hasText("Send") and hasClickAction()
private val Sticker = hasContentDescription("Sticker") and hasClickAction()
private val CloseViewer = hasContentDescription("Close") and hasClickAction()
private val Stick = hasText("Stick") and hasClickAction()
private val NewPhoto = hasText("New photo") and hasClickAction()
private val PhotoColor = Color.ORANGE
private const val COLOR_SLACK = 40
private const val PHOTO_SHARE = 0.05

internal fun Device.sendsAPhoto() = step("sends a photo") {
    choosesNext(somePhoto())
    press(PhotosAndClips)
    press(ChooseAFile)
    press(Send)
    await("closed send sheet") { !shows(Send) }
}

internal fun Device.opensTheNewPhoto() = step("opens the new photo") { press(NewPhoto) }

internal fun Device.seesThePicture() = step("sees the picture") { await("the picture") { picture().share(PhotoColor) > PHOTO_SHARE } }

internal fun Device.closesThePicture() = step("closes the picture") { press(CloseViewer) }

internal fun Device.turnsOnTheStickerButton() = step("turns on the sticker button") {
    engine { editConfig { it.copy(quick_actions = (it.quick_actions ?: QuickActions()).copy(sticker = true)) } }
}

internal fun Device.sticksANote(words: String) = step("sticks a note") {
    press(Sticker)
    type(words)
    press(Stick)
}

private fun somePhoto(): String {
    val image = BufferedImage(640, 480, BufferedImage.TYPE_INT_RGB)
    image.createGraphics().apply {
        color = PhotoColor
        fillRect(0, 0, image.width, image.height)
        color = Color.BLUE
        fillOval(160, 80, 320, 320)
        dispose()
    }
    val file = tempDir("fresence-photo").resolve("photo.png").toFile()
    ImageIO.write(image, "png", file)
    return file.absolutePath
}

private fun BufferedImage.share(color: Color): Double {
    val pixels = getRGB(0, 0, width, height, null, 0, width)
    return pixels.count { Color(it).isNear(color) }.toDouble() / pixels.size
}

private fun Color.isNear(other: Color) = abs(red - other.red) <= COLOR_SLACK && abs(green - other.green) <= COLOR_SLACK && abs(blue - other.blue) <= COLOR_SLACK
