@file:Suppress("ktlint:compose:lambda-param-in-effect")

package app.fresence.uikit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_SHARED
import app.fresence.model.REASON_ACCOUNT_UNLINKED
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.model.wire
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.action_copied
import app.fresence.uikit.resources.action_copy
import app.fresence.uikit.resources.error_account_shared
import app.fresence.uikit.resources.error_already_linked
import app.fresence.uikit.resources.error_already_member
import app.fresence.uikit.resources.error_avatar_too_big
import app.fresence.uikit.resources.error_camera_denied
import app.fresence.uikit.resources.error_clip_unreadable
import app.fresence.uikit.resources.error_config_changed
import app.fresence.uikit.resources.error_failed
import app.fresence.uikit.resources.error_invalid
import app.fresence.uikit.resources.error_invite_expired
import app.fresence.uikit.resources.error_last_admin
import app.fresence.uikit.resources.error_not_admin
import app.fresence.uikit.resources.error_not_found
import app.fresence.uikit.resources.error_not_linked
import app.fresence.uikit.resources.error_offer_mismatch
import app.fresence.uikit.resources.error_photo_format
import app.fresence.uikit.resources.error_photo_too_big
import app.fresence.uikit.resources.error_room_gone
import app.fresence.uikit.resources.error_room_rule
import app.fresence.uikit.resources.error_unreachable
import app.fresence.uikit.resources.loadString
import fresence.errors.v1.ErrorReason
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

suspend fun describe(e: Throwable): String = loadString(
    when (e) {
        ClientError.Offline, ClientError.NotSent -> Res.string.error_unreachable
        is ClientError.NotFound -> if (e.reason == REASON_ROOM_NOT_FOUND) Res.string.error_room_gone else Res.string.error_not_found
        is ClientError.NotAllowed -> notAllowedText(e)
        is ClientError.Limit -> when (e.reason) {
            "avatar_too_large" -> Res.string.error_avatar_too_big
            "too_large" -> Res.string.error_photo_too_big
            else -> limitText(e)
        }
        is ClientError.InvalidCode -> when (e.reason) {
            "other_server" -> Res.string.error_offer_mismatch
            else -> Res.string.error_invalid
        }
        is ClientError.Failed -> when (e.reason) {
            "no_account" -> Res.string.error_not_linked
            ErrorReason.ERROR_REASON_ACCOUNT_EXISTS.wire -> Res.string.error_already_linked
            "photo_unreadable" -> Res.string.error_photo_format
            "clip_unreadable" -> Res.string.error_clip_unreadable
            "no_admin" -> Res.string.error_last_admin
            "already_member" -> Res.string.error_already_member
            "invite_revoked", "invite_used", "invite_expired", "invite_missing", "invite_proof_rejected" -> Res.string.error_invite_expired
            "conflict" -> Res.string.error_config_changed
            else -> Res.string.error_failed
        }
        else -> Res.string.error_failed
    },
)

private fun notAllowedText(e: ClientError.NotAllowed) = when (e.reason) {
    "camera_denied" -> Res.string.error_camera_denied
    "not_admin" -> Res.string.error_not_admin
    "no_admin" -> Res.string.error_last_admin
    "already_member" -> Res.string.error_already_member
    "invite_revoked", "invite_used", "invite_expired", "invite_missing", "invite_proof_rejected" -> Res.string.error_invite_expired
    REASON_ACCOUNT_UNLINKED -> unlinkedText(e.limit)
    REASON_ACCOUNT_SHARED -> Res.string.error_account_shared
    else -> Res.string.error_room_rule
}

fun errorDetails(e: Throwable): String = generateSequence(e) { it.cause }.take(MAX_CAUSES)
    .flatMap { sequenceOf(it) + it.suppressedExceptions }
    .joinToString("\n") { "${it::class.simpleName}: ${it.message}" }

private const val MAX_CAUSES = 4

class Failure(val text: String, val cause: Throwable) {
    val details: String = errorDetails(cause)
}

private const val FAILED_TINT = 0.28f

fun ColorScheme.failedTint(over: Color): Color = errorContainer.copy(alpha = FAILED_TINT).compositeOver(over)

suspend fun failureOf(e: Throwable) = Failure(describe(e), e)

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun FailureText(failure: Failure) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember(failure) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Text(failure.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = {
            scope.launch {
                clipboard.setClipEntry(clipEntryOf(failure.details))
                copied = true
            }
        }, shapes = ButtonDefaults.shapes()) { Text(stringResource(if (copied) Res.string.action_copied else Res.string.action_copy)) }
    }
}
