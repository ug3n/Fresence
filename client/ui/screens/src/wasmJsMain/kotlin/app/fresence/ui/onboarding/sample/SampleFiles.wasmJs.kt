package app.fresence.ui.onboarding.sample

import okio.ByteString.Companion.toByteString

private const val CLIP_EXTENSION = ".mp4"
private const val CLIP_MIME = "video/mp4"
private const val PHOTO_MIME = "image/jpeg"

private val urls = HashMap<String, String>()

private fun objectUrl(base64: String, mime: String): String = js(
    """(() => {
        const raw = atob(base64);
        const bytes = new Uint8Array(raw.length);
        for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
        return URL.createObjectURL(new Blob([bytes], { type: mime }));
    })()""",
)

actual suspend fun writeSampleFile(name: String, bytes: ByteArray): String? = urls.getOrPut(name) {
    objectUrl(bytes.toByteString().base64(), if (name.endsWith(CLIP_EXTENSION)) CLIP_MIME else PHOTO_MIME)
}
