package app.fresence.uikit

import app.fresence.model.ClientError
import app.fresence.model.SERVER_LIMITS
import app.fresence.model.wire
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.error_photo_too_big
import app.fresence.uikit.resources.limit_account_log
import app.fresence.uikit.resources.limit_room_log
import app.fresence.uikit.resources.limit_saved_cards
import app.fresence.uikit.resources.limit_server_full
import app.fresence.uikit.resources.limit_tile_wishes
import app.fresence.uikit.resources.limit_tiles
import app.fresence.uikit.resources.limit_too_large
import app.fresence.uikit.resources.limit_wait
import fresence.errors.v1.ErrorReason
import fresence.errors.v1.LimitOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class LimitTextsTest {
    @Test
    fun theServerLimitsAreTheLimitsOfTheContract() {
        val limits = ErrorReason.entries.filter { ErrorReason::class.java.getField(it.name).getAnnotation(LimitOption::class.java)?.value == true }
        assertEquals(limits.map { it.wire }.toSet(), SERVER_LIMITS.keys)
    }

    @Test
    fun everyServerLimitHasATextDecision() {
        assertEquals(SERVER_LIMITS.keys, LIMIT_TEXTS.keys)
    }

    @Test
    fun onlyASizeLimitReadsAsTooLarge() {
        val size = setOf(Res.string.limit_too_large, Res.string.error_photo_too_big)
        assertEquals(SERVER_LIMITS.keys.filter { it.endsWith("_too_large") }.toSet(), LIMIT_TEXTS.filterValues { it in size }.keys)
    }

    @Test
    fun aFullRoomAndAFullServerReadApart() {
        assertEquals(Res.string.limit_room_log, limitText(ClientError.Limit("room_log_quota", null)))
        assertEquals(Res.string.limit_account_log, limitText(ClientError.Limit("account_log_quota", null)))
        assertEquals(Res.string.limit_server_full, limitText(ClientError.Limit("room_log_server_quota", null)))
    }

    @Test
    fun aFullTileListDoesNotReadAsAGenericFailure() {
        assertEquals(Res.string.limit_tiles, limitText(ClientError.Limit("tiles_full", null)))
        assertEquals(Res.string.limit_tile_wishes, limitText(ClientError.Limit("tile_wishes_full", null)))
        assertEquals(Res.string.limit_saved_cards, limitText(ClientError.Limit("cards_full", null)))
    }

    @Test
    fun anUnknownLimitWithAWaitAsksToWait() {
        assertEquals(Res.string.limit_wait, limitText(ClientError.Limit("new_quota", 5.seconds)))
    }
}
