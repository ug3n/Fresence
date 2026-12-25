package app.fresence.web

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlinx.coroutines.suspendCancellableCoroutine
import okio.Buffer
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.get
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.url.URL
import org.w3c.fetch.Response
import kotlin.coroutines.resume
import kotlin.js.Promise

private const val BLOB_SCHEME = "blob"

val coarsePointer: Boolean get() = window.matchMedia("(pointer: coarse)").matches

suspend fun pickLocalFile(accept: String, capture: String? = null): String? = suspendCancellableCoroutine { cont ->
    val input = document.createElement("input") as HTMLInputElement
    input.type = "file"
    input.accept = accept
    capture?.let { input.setAttribute("capture", it) }
    input.hidden = true
    fun finish(url: String?) {
        input.remove()
        if (cont.isActive) cont.resume(url)
    }
    input.onchange = { finish(input.files?.item(0)?.let { URL.createObjectURL(it) }) }
    input.addEventListener("cancel") { finish(null) }
    cont.invokeOnCancellation { input.remove() }
    document.body?.appendChild(input)
    input.click()
}

suspend fun readBlob(url: String): ByteArray {
    val buffer = window.fetch(url).await<Response>().arrayBuffer().await<ArrayBuffer>()
    return Int8Array(buffer).let { array -> ByteArray(array.length) { array[it] } }
}

/** False over plain http: the browser gives a clipboard to secure contexts only. */
fun imageClipboardSupported(): Boolean = js("!!(navigator.clipboard && window.ClipboardItem)")

suspend fun copyLocalImage(url: String) {
    writeImageToClipboard(url).await<JsAny?>()
}

fun downloadLocalFile(url: String, name: String): Unit = js(
    """(() => {
        const link = document.createElement('a');
        link.href = url;
        link.download = name;
        document.body.appendChild(link);
        link.click();
        link.remove();
    })()""",
)

private fun writeImageToClipboard(url: String): Promise<JsAny?> = js(
    """navigator.clipboard.write([new ClipboardItem({
        'image/png': fetch(url)
            .then(response => response.blob())
            .then(blob => createImageBitmap(blob))
            .then(bitmap => {
                const canvas = new OffscreenCanvas(bitmap.width, bitmap.height);
                canvas.getContext('2d').drawImage(bitmap, 0, 0);
                return canvas.convertToBlob({ type: 'image/png' });
            }),
    })])""",
)

class BlobFetcher(private val url: String, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult =
        SourceFetchResult(ImageSource(Buffer().write(readBlob(url)), options.fileSystem), mimeType = null, dataSource = DataSource.MEMORY)

    class Factory : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            if (data.scheme == BLOB_SCHEME) BlobFetcher(data.toString(), options) else null
    }
}
