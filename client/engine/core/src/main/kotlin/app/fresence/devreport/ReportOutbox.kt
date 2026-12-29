package app.fresence.devreport

import app.fresence.client.rpc.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.io.IOException
import java.util.Locale

private const val HTTP_OK = 200
private const val HTTP_BAD_REQUEST = 400
private const val HTTP_UNAUTHORIZED = 401
private const val REJECTED_DIR = "rejected"
private const val STAGING_SUFFIX = ".tmp"
private const val TOKEN_HEADER = "X-Report-Token"

sealed interface Delivery {
    data object Delivered : Delivery

    data object Waiting : Delivery

    data class Rejected(val status: Int) : Delivery
}

fun interface ReportPost {
    suspend fun post(id: String, parts: Map<ReportPart, File>): Delivery
}

class HttpReportPost(
    private val http: OkHttpClient,
    private val url: String,
    private val token: String,
    private val onUnreachable: (IOException) -> Unit = {},
) : ReportPost {
    override suspend fun post(id: String, parts: Map<ReportPart, File>): Delivery {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            parts.forEach { (part, file) ->
                val disposition = "form-data; name=\"${part.field}\"; filename=\"${part.file}\""
                addPart(Headers.headersOf("Content-Disposition", disposition), file.asRequestBody(part.mime.toMediaType()))
            }
        }.build()
        val request = Request.Builder().url(url).header(TOKEN_HEADER, token).post(body).build()
        val status = try {
            http.newCall(request).await().use { it.code }
        } catch (e: IOException) {
            onUnreachable(e)
            return Delivery.Waiting
        }
        return when (status) {
            HTTP_OK -> Delivery.Delivered
            HTTP_BAD_REQUEST, HTTP_UNAUTHORIZED -> Delivery.Rejected(status)
            else -> Delivery.Waiting
        }
    }
}

class FirstReachable(private val routes: List<ReportPost>) : ReportPost {
    override suspend fun post(id: String, parts: Map<ReportPart, File>): Delivery {
        for (route in routes) {
            val delivery = route.post(id, parts)
            if (delivery != Delivery.Waiting) return delivery
        }
        return Delivery.Waiting
    }
}

class ReportOutbox(private val dir: File, private val reports: ReportPost) {
    private val lock = Mutex()

    suspend fun submit(bundle: ReportBundle): Delivery = lock.withLock {
        val folder = File(dir, String.format(Locale.ROOT, "%015d_%s", bundle.wallMs, bundle.id))
        if (!folder.exists()) store(bundle, folder)
        var own: Delivery = Delivery.Waiting
        for (queued in folders()) {
            val id = queued.name.substringAfter('_')
            val delivery = reports.post(id, partsIn(queued))
            when (delivery) {
                Delivery.Delivered -> queued.deleteRecursively()
                is Delivery.Rejected -> reject(queued)
                Delivery.Waiting -> return@withLock Delivery.Waiting
            }
            if (id == bundle.id) own = delivery
        }
        own
    }

    private fun folders(): List<File> = dir.listFiles { file -> file.isDirectory && file.name != REJECTED_DIR && !file.name.endsWith(STAGING_SUFFIX) }
        .orEmpty()
        .sortedBy { it.name }

    private fun store(bundle: ReportBundle, folder: File) {
        val staging = File(dir, folder.name + STAGING_SUFFIX)
        staging.deleteRecursively()
        if (!staging.mkdirs()) throw IOException("report_outbox_unwritable")
        bundle.parts.forEach { (part, bytes) -> File(staging, part.file).writeBytes(bytes) }
        if (!staging.renameTo(folder)) throw IOException("report_outbox_unwritable")
    }

    private fun partsIn(folder: File): Map<ReportPart, File> = ReportPart.entries.associateWith { File(folder, it.file) }.filterValues { it.exists() }

    private fun reject(folder: File) {
        val target = File(dir, REJECTED_DIR)
        target.mkdirs()
        folder.renameTo(File(target, folder.name))
    }
}
