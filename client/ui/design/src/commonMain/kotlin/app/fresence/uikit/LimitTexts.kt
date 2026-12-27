package app.fresence.uikit

import app.fresence.model.ClientError
import app.fresence.model.wire
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.error_failed
import app.fresence.uikit.resources.error_packs_full
import app.fresence.uikit.resources.error_photo_too_big
import app.fresence.uikit.resources.limit_account_log
import app.fresence.uikit.resources.limit_chain
import app.fresence.uikit.resources.limit_code_used_up
import app.fresence.uikit.resources.limit_devices
import app.fresence.uikit.resources.limit_invite_full
import app.fresence.uikit.resources.limit_invites
import app.fresence.uikit.resources.limit_proposals
import app.fresence.uikit.resources.limit_room_log
import app.fresence.uikit.resources.limit_rooms
import app.fresence.uikit.resources.limit_saved_card
import app.fresence.uikit.resources.limit_saved_cards
import app.fresence.uikit.resources.limit_server_full
import app.fresence.uikit.resources.limit_storage
import app.fresence.uikit.resources.limit_tile
import app.fresence.uikit.resources.limit_tile_code
import app.fresence.uikit.resources.limit_tile_state
import app.fresence.uikit.resources.limit_tile_wish
import app.fresence.uikit.resources.limit_tile_wishes
import app.fresence.uikit.resources.limit_tiles
import app.fresence.uikit.resources.limit_too_large
import app.fresence.uikit.resources.limit_uploads
import app.fresence.uikit.resources.limit_wait
import app.fresence.uikit.resources.limit_welcomes
import app.fresence.uikit.resources.unlinked_generic
import app.fresence.uikit.resources.unlinked_media_upload
import app.fresence.uikit.resources.unlinked_packs
import app.fresence.uikit.resources.unlinked_room_log
import app.fresence.uikit.resources.unlinked_rooms
import fresence.errors.v1.ErrorReason
import org.jetbrains.compose.resources.StringResource

// Every key of SERVER_LIMITS has an entry, the silent background ones too.
internal val LIMIT_TEXTS: Map<String, StringResource> = mapOf(
    ErrorReason.ERROR_REASON_RATE_LIMITED to Res.string.limit_wait,
    ErrorReason.ERROR_REASON_STREAM_RATE_LIMITED to Res.string.limit_wait,
    ErrorReason.ERROR_REASON_REGISTRATION_RATE_LIMITED to Res.string.limit_wait,
    ErrorReason.ERROR_REASON_REGISTRATION_INTEGRITY_UNAVAILABLE to Res.string.limit_wait,
    ErrorReason.ERROR_REASON_SIGN_IN_RATE_LIMITED to Res.string.limit_wait,
    ErrorReason.ERROR_REASON_CHAIN_READ_RATE_LIMITED to Res.string.limit_wait,
    ErrorReason.ERROR_REASON_CHAIN_APPEND_RATE_LIMITED to Res.string.limit_wait,
    ErrorReason.ERROR_REASON_PROVISION_RATE_LIMITED to Res.string.limit_wait,
    ErrorReason.ERROR_REASON_KEY_PACKAGE_CLAIM_RATE_LIMITED to Res.string.limit_wait,
    ErrorReason.ERROR_REASON_MEDIA_UPLOAD_QUOTA to Res.string.limit_uploads,
    ErrorReason.ERROR_REASON_WELCOME_QUOTA to Res.string.limit_welcomes,
    ErrorReason.ERROR_REASON_PROPOSAL_QUOTA to Res.string.limit_proposals,
    ErrorReason.ERROR_REASON_INVITE_QUOTA to Res.string.limit_invites,
    ErrorReason.ERROR_REASON_JOIN_REQUEST_QUOTA to Res.string.limit_invite_full,
    ErrorReason.ERROR_REASON_KEY_PACKAGE_QUOTA to Res.string.error_failed,
    ErrorReason.ERROR_REASON_MEDIA_UPLOAD_RATE_LIMITED to Res.string.limit_wait,
    ErrorReason.ERROR_REASON_MEDIA_QUOTA to Res.string.limit_storage,
    ErrorReason.ERROR_REASON_ACCOUNT_UNLINKED to Res.string.unlinked_generic,
    ErrorReason.ERROR_REASON_ROOM_LOG_QUOTA to Res.string.limit_room_log,
    ErrorReason.ERROR_REASON_ACCOUNT_LOG_QUOTA to Res.string.limit_account_log,
    ErrorReason.ERROR_REASON_MEDIA_SERVER_QUOTA to Res.string.limit_server_full,
    ErrorReason.ERROR_REASON_ROOM_LOG_SERVER_QUOTA to Res.string.limit_server_full,
    ErrorReason.ERROR_REASON_ROOM_QUOTA to Res.string.limit_rooms,
    ErrorReason.ERROR_REASON_DEVICE_QUOTA to Res.string.limit_devices,
    ErrorReason.ERROR_REASON_CHAIN_QUOTA to Res.string.limit_chain,
    ErrorReason.ERROR_REASON_PACK_QUOTA to Res.string.error_packs_full,
    ErrorReason.ERROR_REASON_PROVISION_QUOTA to Res.string.limit_code_used_up,
    ErrorReason.ERROR_REASON_REQUEST_TOO_LARGE to Res.string.limit_too_large,
    ErrorReason.ERROR_REASON_MESSAGE_TOO_LARGE to Res.string.limit_too_large,
    ErrorReason.ERROR_REASON_LINK_TOO_LARGE to Res.string.limit_too_large,
    ErrorReason.ERROR_REASON_PROVISION_MESSAGE_TOO_LARGE to Res.string.limit_too_large,
    ErrorReason.ERROR_REASON_PACK_TOO_LARGE to Res.string.limit_too_large,
    ErrorReason.ERROR_REASON_MEDIA_TOO_LARGE to Res.string.error_photo_too_big,
    ErrorReason.ERROR_REASON_MEDIA_METADATA_TOO_LARGE to Res.string.limit_too_large,
).mapKeys { it.key.wire }

// The reasons of `tileRefusal`: the account refuses these itself, no server limit stands behind them.
internal val TILE_LIMIT_TEXTS: Map<String, StringResource> = mapOf(
    "tile_code_too_large" to Res.string.limit_tile_code,
    "tile_too_large" to Res.string.limit_tile,
    "tile_state_too_large" to Res.string.limit_tile_state,
    "tiles_full" to Res.string.limit_tiles,
    "tile_wish_too_long" to Res.string.limit_tile_wish,
    "tile_wishes_full" to Res.string.limit_tile_wishes,
    "card_too_large" to Res.string.limit_saved_card,
    "cards_full" to Res.string.limit_saved_cards,
)

fun limitText(error: ClientError.Limit): StringResource = LIMIT_TEXTS[error.reason] ?: TILE_LIMIT_TEXTS[error.reason]
    ?: if (error.retryAfter != null) Res.string.limit_wait else Res.string.error_failed

fun unlinkedText(limit: String?): StringResource = when (limit) {
    "media_upload" -> Res.string.unlinked_media_upload
    "rooms" -> Res.string.unlinked_rooms
    "packs" -> Res.string.unlinked_packs
    "room_log" -> Res.string.unlinked_room_log
    else -> Res.string.unlinked_generic
}
