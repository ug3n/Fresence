package app.fresence.ui.viewmodel

import androidx.compose.runtime.Composable
import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_UNLINKED
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.sticker_too_big
import app.fresence.uikit.confirm.ConfirmedFailure
import app.fresence.uikit.limitText
import app.fresence.uikit.resources.error_failed
import app.fresence.uikit.resources.error_not_admin
import app.fresence.uikit.resources.error_room_gone
import app.fresence.uikit.resources.error_unreachable
import app.fresence.uikit.unlinkedText
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

internal fun Throwable.asClientError(): ClientError {
    val thrown = (this as? ConfirmedFailure)?.error ?: this
    return thrown as? ClientError ?: ClientError.Failed(thrown::class.simpleName ?: "unknown")
}

// Takes what was thrown, never asClientError() of it: that unwraps a ConfirmedFailure, which earns no retry.
internal fun <T> retryOn(thrown: Throwable?, again: T): T? = again.takeIf { thrown == ClientError.Offline }

internal enum class Refusal { Offline, Unlinked, Denied, RoomGone, TooLarge, Other }

internal fun ClientError.refusal() = when (this) {
    ClientError.Offline, ClientError.NotSent -> Refusal.Offline
    is ClientError.NotAllowed -> if (reason == REASON_ACCOUNT_UNLINKED) Refusal.Unlinked else Refusal.Denied
    is ClientError.NotFound -> if (reason == REASON_ROOM_NOT_FOUND) Refusal.RoomGone else Refusal.Other
    is ClientError.Limit -> if (reason == "too_large") Refusal.TooLarge else Refusal.Other
    is ClientError.UpgradeRequired, is ClientError.Gone, is ClientError.InvalidCode, is ClientError.Failed -> Refusal.Other
}

@Composable
internal fun roomErrorText(error: ClientError): String = stringResource(
    when (error.refusal()) {
        Refusal.Unlinked -> unlinkedText((error as? ClientError.NotAllowed)?.limit)
        Refusal.Offline -> KitRes.string.error_unreachable
        Refusal.Denied -> KitRes.string.error_not_admin
        Refusal.RoomGone -> KitRes.string.error_room_gone
        Refusal.TooLarge -> Res.string.sticker_too_big
        Refusal.Other -> (error as? ClientError.Limit)?.let(::limitText) ?: KitRes.string.error_failed
    },
)
