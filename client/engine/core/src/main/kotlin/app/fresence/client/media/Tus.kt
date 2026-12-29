package app.fresence.client.media

import app.fresence.client.rpc.TracingCallFactory
import app.fresence.client.rpc.await
import app.fresence.client.rpc.fromHttp
import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_UNLINKED
import app.fresence.model.RoomId
import app.fresence.model.wire
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.errors.v1.ErrorReason
import fresence.media.v1.Kind
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import java.time.Duration.ofMinutes
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal const val UPLOADS_PATH = "/media/uploads/"
internal const val REASON_OFFSET_MISMATCH = "offset_mismatch"

private const val TUS_VERSION = "1.0.0"
private const val HTTP_CREATED = 201
private const val HTTP_CONFLICT = 409
private const val HTTP_BAD_REQUEST = 400
private const val STATUS_NO_CONTENT = 204
private val reasonPattern = Regex("media_[a-z_]+")
private val unlinkedPattern = Regex("""^$REASON_ACCOUNT_UNLINKED\b.*\blimit[ =:]+([a-z_]+)""")
private val offsetStream = "application/offset+octet-stream".toMediaType()

// The server answers a chunk only once its storage has it, and writes it for up to 2 min after the caller left.
private val APPEND_ANSWER_TIMEOUT = ofMinutes(3)

internal class TusUpload(val location: String, val mediaId: ByteString, val actedOnKeys: Set<String>)

internal sealed interface Received {
    data class Part(val bytes: Long) : Received

    data object Stored : Received
}

// The raw tus route of the media module over the shared client. Every method fails with a ClientError the owner
// can act on; a 401 surfaces as an unauthenticated GrpcException so Session signs in once more.
internal class Tus(http: OkHttpClient, private val origin: String) {
    // A failed chunk is not sent again behind our back: the owner asks the server for its offset and goes on from there.
    private val own = http.newBuilder().retryOnConnectionFailure(false).build()
    private val http = TracingCallFactory(own)
    private val appends = TracingCallFactory(own.newBuilder().readTimeout(APPEND_ANSWER_TIMEOUT).build())

    suspend fun create(size: Long, kind: Kind, rooms: List<RoomId>, ttl: Duration, token: ByteString, keys: Map<String, String> = emptyMap()): TusUpload {
        val request = Request.Builder().url(origin + UPLOADS_PATH).post(ByteArray(0).toRequestBody())
            .header("Upload-Length", size.toString())
            .header("Upload-Metadata", metadata(kind, rooms, ttl, token, keys))
        send(request).use { response ->
            if (response.code != HTTP_CREATED) throw failure(response)
            val location = response.header("Location") ?: throw ClientError.Failed("tus_no_location")
            val mediaId = response.header("Media-Id")?.decodeHex() ?: throw ClientError.Failed("tus_no_media_id")
            val actedOnKeys = response.header("Media-Acted-On").orEmpty().split(',').map { it.trim() }.toSet()
            return TusUpload(location, mediaId, actedOnKeys)
        }
    }

    // Null when the server forgot the upload.
    suspend fun received(location: String, media: ByteString): Received? {
        send(Request.Builder().url(location).head()).use { response ->
            if (response.code == HTTP_NOT_FOUND) return null
            if (!response.isSuccessful) throw failure(response)
            return receivedOf(response, media)
        }
    }

    suspend fun append(location: String, media: ByteString, offset: Long, chunk: ByteArray): Received {
        val request = Request.Builder().url(location).patch(PiecedBody(chunk))
            .header("Upload-Offset", offset.toString())
        send(request, appends).use { response ->
            if (response.code == HTTP_CONFLICT) throw ClientError.Failed(REASON_OFFSET_MISMATCH)
            if (response.code != STATUS_NO_CONTENT) throw failure(response)
            return receivedOf(response, media)
        }
    }

    // The server names the media id only once the media is stored; after a fault of its storage every byte can be
    // received and the media still missing.
    private fun receivedOf(response: Response, media: ByteString): Received {
        if (response.header("Media-Id") == media.hex()) return Received.Stored
        return Received.Part(response.header("Upload-Offset")?.toLongOrNull() ?: throw ClientError.Failed("tus_no_offset"))
    }

    suspend fun terminate(location: String) {
        send(Request.Builder().url(location).delete()).use { response ->
            if (!response.isSuccessful && response.code != HTTP_NOT_FOUND) throw failure(response)
        }
    }

    suspend fun discard(token: ByteString) {
        send(Request.Builder().url("$origin$UPLOADS_PATH~${token.hex()}").delete()).use { response ->
            if (!response.isSuccessful && response.code != HTTP_NOT_FOUND) throw failure(response)
        }
    }

    private suspend fun send(request: Request.Builder, calls: TracingCallFactory = http): Response {
        val response = calls.newCall(request.header("Tus-Resumable", TUS_VERSION).build()).await()
        if (response.code == HTTP_UNAUTHORIZED) {
            response.close()
            throw GrpcException(GrpcStatus.UNAUTHENTICATED, "http_401")
        }
        return response
    }

    private fun metadata(kind: Kind, rooms: List<RoomId>, ttl: Duration, token: ByteString, keys: Map<String, String>): String {
        val room = rooms.joinToString(",") { it.bytes.base64Url().trimEnd('=') }
        val kindName = if (kind == Kind.KIND_CLIP) "clip" else "photo"
        return listOf("kind" to kindName, "rooms" to room, "ttl" to ttl.inWholeSeconds.toString(), "token" to token.hex())
            .plus(keys.toList())
            .joinToString(",") { (key, value) -> "$key ${value.encodeUtf8().base64()}" }
    }

    // tusd puts the error code in the plain-text body; the status alone says only which family it is.
    private fun failure(response: Response): ClientError {
        val body = response.body.string()
        val reason = reasonPattern.find(body)?.value
        val retryAfter = response.header("Retry-After")?.toLongOrNull()?.seconds
        return when (response.code) {
            HTTP_TOO_LARGE -> ClientError.Limit(reason ?: ErrorReason.ERROR_REASON_MEDIA_TOO_LARGE.wire, null)
            HTTP_RATE_LIMITED -> ClientError.Limit(reason ?: ErrorReason.ERROR_REASON_RATE_LIMITED.wire, retryAfter)
            HTTP_NOT_FOUND -> ClientError.NotFound(reason ?: ErrorReason.ERROR_REASON_MEDIA_NOT_FOUND.wire)
            HTTP_LOCKED -> ClientError.Offline
            HTTP_FORBIDDEN -> unlinkedRefusal(body) ?: fromHttp(response.code, retryAfter)
            HTTP_BAD_REQUEST -> ClientError.Failed(reason ?: "bad_request")
            else -> fromHttp(response.code, retryAfter)
        }
    }
}

private fun unlinkedRefusal(body: String): ClientError? = unlinkedPattern.find(body)?.let { ClientError.NotAllowed(REASON_ACCOUNT_UNLINKED, it.groupValues[1]) }

// Over HTTP/2 OkHttp sends all it has buffered under one write timeout, so a chunk written at once has to cross the
// link within it. Flushed pieces each get their own.
private class PiecedBody(private val bytes: ByteArray) : RequestBody() {
    override fun contentType() = offsetStream

    override fun contentLength() = bytes.size.toLong()

    override fun writeTo(sink: BufferedSink) {
        for (start in bytes.indices step WRITE_PIECE) {
            sink.write(bytes, start, minOf(WRITE_PIECE, bytes.size - start))
            sink.flush()
        }
    }
}

private const val WRITE_PIECE = 16 * 1024

private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404
private const val HTTP_TOO_LARGE = 413
private const val HTTP_LOCKED = 423
private const val HTTP_RATE_LIMITED = 429
