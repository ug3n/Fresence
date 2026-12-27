package app.fresence.ui.onboarding.sample

import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.ui.resources.Res
import fresence.media.v1.Kind
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import app.fresence.card.resources.Res as CardRes

class SampleImage(val file: String, val width: Int, val height: Int) {
    val uri: String get() = Res.getUri("files/$file")
}

object SampleImages {
    val mountains = SampleImage("demo_mountains.jpg", 960, 540)
    val ferrisWheel = SampleImage("demo_ferris_wheel.jpg", 960, 540)
    val cat = SampleImage("demo_cat.jpg", 440, 440)
    val clip = SampleImage("demo_clip.mp4", 0, 0)

    val photos = listOf(mountains, ferrisWheel, cat)
    val clips = listOf(clip)
}

object SampleCovers {
    val gameHeader: String get() = drawable("demo_game_header")
    val game: String get() = drawable("demo_game_cover")
    val music: String get() = drawable("demo_music_cover")
    val secondMusic: String get() = drawable("demo_second_music_cover")

    private fun drawable(name: String) = CardRes.getUri("drawable/$name.png")
}

private const val MEDIA_ID_SIZE = 16

// The first byte of a sample media id selects the file that backs it.
fun sampleMediaId(file: Int, seed: Int): MediaId =
    MediaId(ByteArray(MEDIA_ID_SIZE) { if (it == 0) file.toByte() else (seed * 17 + it).toByte() }.toByteString())

fun sampleImageOf(id: MediaId, kind: MediaKind): SampleImage {
    val files = if (kind == Kind.KIND_CLIP) SampleImages.clips else SampleImages.photos
    return files[id.bytes[0].toInt().mod(files.size)]
}

fun sampleBytes(seed: Int): ByteString = ByteArray(32) { (seed * 31 + it).toByte() }.toByteString()

val SampleAvatar = (
    "UklGRogAAABXRUJQVlA4IHwAAAAwBQCdASogACAALk02m02iJCQkBABMS2AFiPrRovyj8jOFZMIQb7uQK5ORyjVh9WN2gAD+" +
        "/pBYejhV0QeFPSv/zh7Sj27L0+jwRJjtqb8c7BogMAl5Bcoap84rCWmPbCnQ9kskEtJ8WP+9wnpARuh5wIP4HANggBrqAAAA"
    ).decodeBase64()!!
