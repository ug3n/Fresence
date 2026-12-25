package app.fresence.ui.editor

import app.fresence.model.ClientError
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_editor_save_too_large
import app.fresence.uikit.resources.limit_account_log
import app.fresence.uikit.resources.limit_server_full
import app.fresence.uikit.resources.limit_wait
import kotlin.test.Test
import kotlin.test.assertEquals
import app.fresence.uikit.resources.Res as KitRes

class SaveRefusalTextTest {
    private fun text(reason: String) = saveLimitText(ClientError.Limit(reason, null))

    @Test
    fun onlyASizeLimitSaysTheCardIsTooLarge() {
        listOf("too_large", "tile_too_large", "tile_state_too_large", "message_too_large").forEach {
            assertEquals(Res.string.card_editor_save_too_large, text(it), it)
        }
        assertEquals(KitRes.string.limit_wait, text("rate_limited"))
        assertEquals(KitRes.string.limit_server_full, text("room_log_server_quota"))
    }

    @Test
    fun aFullAccountIsNotCalledAFullRoom() {
        assertEquals(KitRes.string.limit_account_log, text("account_log_quota"))
    }
}
