package app.fresence.client.delivery.feed

import app.fresence.client.identity.AccountData
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.rooms.Rooms
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.MAX_PHOTO_SOURCE_BYTES
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.PhotoEncoding
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.AVATAR_MAX_BYTES
import app.fresence.model.AVATAR_MAX_SIDE
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.RoomId
import app.fresence.model.avatarIn
import fresence.content.v1.Avatar
import fresence.content.v1.Content
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val ROOM_AVATAR = "avatar"
private val AVATAR_ENCODE_STEPS: List<Pair<Int, Int>> =
    (80 downTo 40 step 10).map { AVATAR_MAX_SIDE to it } + listOf(192, 128, 96, 64).map { it to 60 }

// Keeps the avatar this account shows in each joined room, as the account data has it, written to the room group.
internal class Avatars(
    private val env: CoreEnv,
    private val identity: Identity,
    private val account: AccountData,
    private val rooms: Rooms,
    private val feed: RoomFeed,
    private val reconnect: Reconnect,
    private val photos: PhotoEncoder?,
) {
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])

    fun start() {
        env.scope.launch(jobs + env.dispatchers.default) {
            combine(identity.state, account.content, rooms.state, feed.entries, feed.syncedAt) { _, _, _, _, _ -> Unit }.collect {
                val backoff = Backoff(1.seconds, 1.minutes)
                var repaired = false
                while (!repaired) {
                    val since = reconnect.count.value
                    catchNonCancel({ e ->
                        env.log.info("avatar_repair_failed", cause = e)
                        reconnect.backOff(backoff, since)
                    }) {
                        repair()
                        repaired = true
                    }
                }
            }
        }
    }

    fun close() {
        jobs.cancel()
    }

    suspend fun preview(path: String): ByteArray {
        val bytes = source(path)
        return withContext(env.dispatchers.default) {
            photos?.encode(bytes, 1024, 90, PhotoEncoding.WEBP) ?: throw ClientError.Failed("photo_unreadable")
        }
    }

    suspend fun encode(path: String, crop: CropRect): ByteArray {
        val bytes = source(path)
        return withContext(env.dispatchers.default) {
            for ((side, quality) in AVATAR_ENCODE_STEPS) {
                val encoded = photos?.encode(bytes, side, quality, crop, PhotoEncoding.WEBP) ?: throw ClientError.Failed("photo_unreadable")
                if (encoded.size <= AVATAR_MAX_BYTES) return@withContext encoded
            }
            throw ClientError.Limit("avatar_too_large", null)
        }
    }

    private suspend fun source(path: String): ByteArray = withContext(env.dispatchers.io) {
        try {
            val file = File(path)
            if (file.length() > MAX_PHOTO_SOURCE_BYTES) throw ClientError.Limit("avatar_too_large", null)
            val bytes = file.inputStream().use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (out.size() <= MAX_PHOTO_SOURCE_BYTES) {
                    val read = input.read(buffer, 0, minOf(buffer.size, MAX_PHOTO_SOURCE_BYTES + 1 - out.size()))
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            if (bytes.size > MAX_PHOTO_SOURCE_BYTES) throw ClientError.Limit("avatar_too_large", null)
            bytes
        } catch (e: IOException) {
            env.log.warn("avatar_file_read_failed", cause = e)
            throw ClientError.Failed("photo_unreadable")
        } catch (e: SecurityException) {
            env.log.warn("avatar_file_read_failed", cause = e)
            throw ClientError.Failed("photo_unreadable")
        }
    }

    private suspend fun repair() {
        val ready = identity.state.value as? IdentityState.Ready ?: return
        val content = account.content.value
        var failure: Exception? = null
        val synced = feed.syncedAt.value
        val joined = rooms.state.value.rooms.filter { (room, entry) ->
            room in synced && entry.policy?.members.orEmpty().any { it.account == ready.account.bytes }
        }.keys
        for (room in joined) catchNonCancel({ e -> failure = failure ?: e }) { repair(room, content.avatarIn(room)) }
        failure?.let { throw it }
    }

    private suspend fun repair(room: RoomId, wanted: ByteString) {
        val held = feed.own(room, ROOM_AVATAR)?.avatar?.image ?: ByteString.EMPTY
        if (held != wanted) feed.put(room, Content(avatar = Avatar(image = wanted)), restating = true)
    }
}
