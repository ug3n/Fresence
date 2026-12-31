package app.fresence.desktop

import app.fresence.ui.feedback.LogReports
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.flyout_drop_not_photo
import app.fresence.ui.resources.flyout_paste_empty
import app.fresence.ui.resources.picture_unreadable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.jetbrains.compose.resources.StringResource
import java.awt.datatransfer.Transferable
import java.io.File
import java.net.URI

internal enum class IntakeWay(val event: String, val missing: StringResource, val followsLinks: Boolean) {
    PASTE("paste", Res.string.flyout_paste_empty, followsLinks = false),
    DROP("drop", Res.string.flyout_drop_not_photo, followsLinks = true),
}

internal sealed interface Intake {
    data class Found(val media: TakenMedia, val rest: List<TakenMedia> = emptyList()) : Intake
    data class Linked(val links: List<URI>, val types: List<String>) : Intake
    data class Unconverted(val files: List<File>) : Intake
    data class Missing(val notice: StringResource) : Intake
}

internal class MediaIntake(private val reports: LogReports, private val place: String, private val http: OkHttpClient) {
    fun read(way: IntakeWay, read: () -> Transferable?): Intake {
        var contents: Transferable? = null
        return try {
            contents = read()
            val files = contents?.let(::copiedFiles).orEmpty()
            if (files.any(::needsConversion)) return Intake.Unconverted(files)
            val media = contents?.let(::mediaLineOf).orEmpty()
            val links = if (media.isEmpty() && way.followsLinks && contents != null) imageLinks(contents) else emptyList()
            when {
                media.isNotEmpty() -> Intake.Found(media.first(), media.drop(1))
                links.isNotEmpty() -> Intake.Linked(links, mimeTypes(contents!!))
                else -> {
                    contents?.let { unrecognized(way, it) }
                    Intake.Missing(way.missing)
                }
            }
        } catch (e: Exception) {
            log(way, "failed", "types" to contents?.let(::mimeTypes)?.joinToString(","), cause = e)
            val links = linksLeft(way, contents)
            if (links.isEmpty()) Intake.Missing(Res.string.picture_unreadable) else Intake.Linked(links, mimeTypes(contents!!))
        }
    }

    private fun linksLeft(way: IntakeWay, contents: Transferable?): List<URI> = try {
        if (way.followsLinks) contents?.let(::imageLinks).orEmpty() else emptyList()
    } catch (e: Exception) {
        log(way, "links_failed", cause = e)
        emptyList()
    }

    fun converted(way: IntakeWay, found: Intake.Unconverted): Flow<TakenMedia> = flow {
        var refused: List<TakenMedia>? = emptyList()
        found.files.forEach { file ->
            val media = fileMedia(file, inLine = found.files.size > 1)
            val held = refused
            if (held != null && media is TakenMedia.Rejected) {
                refused = held + media
            } else {
                held?.forEach { emit(it) }
                refused = null
                emit(media)
            }
        }
        if (refused != null) {
            log(way, "not_media", "extensions" to found.files.joinToString(",") { it.extension })
            emit(TakenMedia.Rejected(way.missing))
        }
    }.flowOn(Dispatchers.IO)

    suspend fun download(way: IntakeWay, linked: Intake.Linked): TakenMedia? = try {
        withContext(Dispatchers.IO) { downloadPhoto(linked.links, http) }?.absolutePath?.let(TakenMedia::Photo)
            .also { if (it == null) log(way, "unknown_format", "types" to linked.types.joinToString(",")) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log(way, "failed", "types" to linked.types.joinToString(","), cause = e)
        null
    }

    // Text on the clipboard is a plain mistake; anything else may be a format worth learning.
    private fun unrecognized(way: IntakeWay, contents: Transferable) {
        val files = copiedFiles(contents)
        if (files.isNotEmpty()) return log(way, "not_media", "extensions" to files.joinToString(",") { it.extension })
        val types = mimeTypes(contents)
        if (way == IntakeWay.PASTE && types.none { it.startsWith("image/") || it.startsWith("video/") }) return
        log(way, "unknown_format", "types" to types.joinToString(","))
    }

    private fun log(way: IntakeWay, what: String, vararg fields: Pair<String, Any?>, cause: Throwable? = null) {
        val event = "${place}_${way.event}_$what"
        ProcessLog.info(event, *fields, cause = cause)
        reports.report(event, fields, cause)
    }
}
