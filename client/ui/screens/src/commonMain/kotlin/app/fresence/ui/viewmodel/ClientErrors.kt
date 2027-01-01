package app.fresence.ui.viewmodel

import androidx.compose.runtime.Composable
import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_UNLINKED
import app.fresence.model.REASON_EXCHANGE_GONE
import app.fresence.model.REASON_EXCHANGE_UNSUPPORTED
import app.fresence.model.REASON_POST_LIMIT
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.model.wire
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.capture_full
import app.fresence.ui.resources.exchange_gone
import app.fresence.ui.resources.exchange_no_camera
import app.fresence.ui.resources.exchange_server_old
import app.fresence.ui.resources.sticker_too_big
import app.fresence.uikit.confirm.ConfirmedFailure
import app.fresence.uikit.limitText
import app.fresence.uikit.resources.error_failed
import app.fresence.uikit.resources.error_not_admin
import app.fresence.uikit.resources.error_room_gone
import app.fresence.uikit.resources.error_unreachable
import app.fresence.uikit.unlinkedText
import fresence.errors.v1.ErrorReason
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

internal fun Throwable.asClientError(): ClientError {
    val thrown = (this as? ConfirmedFailure)?.error ?: this
    return thrown as? ClientError ?: ClientError.Failed(thrown::class.simpleName ?: "unknown")
}

// Takes what was thrown, never asClientError() of it: that unwraps a ConfirmedFailure, which earns no retry.
internal fun <T> retryOn(thrown: Throwable?, again: T): T? = again.takeIf { thrown == ClientError.Offline }

internal const val REASON_NO_CAMERA = "exchange_no_camera"
private const val MISSING_STICKER = "sticker"
private val NOTE_OVER = setOf(REASON_EXCHANGE_GONE, ErrorReason.ERROR_REASON_MEDIA_TTL_INVALID.wire)

internal enum class Refusal { Offline, Unlinked, Denied, RoomGone, TooLarge, StickerGone, ServerTooOld, NoCamera, PostsFull, Other }

internal fun ClientError.refusal() = when (this) {
    ClientError.Offline, ClientError.NotSent -> Refusal.Offline
    is ClientError.NotAllowed -> if (reason == REASON_ACCOUNT_UNLINKED) Refusal.Unlinked else Refusal.Denied
    is ClientError.NotFound -> when (reason) {
        REASON_ROOM_NOT_FOUND -> Refusal.RoomGone
        MISSING_STICKER -> Refusal.StickerGone
        else -> Refusal.Other
    }
    is ClientError.Limit -> when (reason) {
        "too_large" -> Refusal.TooLarge
        REASON_POST_LIMIT -> Refusal.PostsFull
        else -> Refusal.Other
    }
    is ClientError.Failed -> refusalOfFailure(reason)
    is ClientError.UpgradeRequired, is ClientError.Gone, is ClientError.InvalidCode -> Refusal.Other
}

private fun refusalOfFailure(reason: String) = when (reason) {
    in NOTE_OVER -> Refusal.StickerGone
    REASON_EXCHANGE_UNSUPPORTED -> Refusal.ServerTooOld
    REASON_NO_CAMERA -> Refusal.NoCamera
    else -> Refusal.Other
}

@Composable
internal fun roomErrorText(error: ClientError): String = stringResource(
    when (error.refusal()) {
        Refusal.Unlinked -> unlinkedText((error as? ClientError.NotAllowed)?.limit)
        Refusal.Offline -> KitRes.string.error_unreachable
        Refusal.Denied -> KitRes.string.error_not_admin
        Refusal.RoomGone -> KitRes.string.error_room_gone
        Refusal.TooLarge -> Res.string.sticker_too_big
        Refusal.StickerGone -> Res.string.exchange_gone
        Refusal.ServerTooOld -> Res.string.exchange_server_old
        Refusal.NoCamera -> Res.string.exchange_no_camera
        Refusal.PostsFull -> Res.string.capture_full
        Refusal.Other -> (error as? ClientError.Limit)?.let(::limitText) ?: KitRes.string.error_failed
    },
)
