package app.fresence.ui.onboarding.sample

import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.ui.resources.Res
import fresence.media.v1.Kind
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString

class SampleImage(val file: String, val width: Int, val height: Int) {
    val uri: String get() = Res.getUri("files/$file")
}

object SampleImages {
    val mountains = SampleImage("demo_mountains.jpg", 960, 540)
    val ferrisWheel = SampleImage("demo_ferris_wheel.jpg", 960, 540)
    val cat = SampleImage("demo_cat.jpg", 440, 440)
    val albumArt = SampleImage("onboarding_last_tram_aquarium.jpg", 300, 300)
    val trackArt = SampleImage("onboarding_thirteen_umbrellas.jpg", 300, 300)
    val mothwickHeader = SampleImage("demo_mothwick_header.jpg", 920, 430)
    val mothwickHero = SampleImage("demo_mothwick_hero.jpg", 1920, 620)
    val mothwickLogo = SampleImage("demo_mothwick_logo.png", 966, 459)
    val mothwickCover = SampleImage("demo_mothwick_cover.jpg", 600, 900)
    val clip = SampleImage("demo_clip.mp4", 0, 0)

    val photos = listOf(mountains, ferrisWheel, cat)
    val clips = listOf(clip)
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
