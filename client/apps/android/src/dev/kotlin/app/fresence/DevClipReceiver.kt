package app.fresence

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.uikit.attempt
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private val DEV_CLIP_TTL = 1.hours

class DevClipReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        val core = app.running?.core ?: return
        val path = intent.getStringExtra("path")
        val rooms = core.model.value.rooms.mapTo(HashSet()) { it.id }
        if (path == null || rooms.isEmpty()) {
            setResult(Activity.RESULT_CANCELED, if (path == null) "no_path" else "no_room", null)
            return
        }
        val notify = intent.getBooleanExtra("notify", true)
        val ttl = intent.getIntExtra("ttl_s", 0).takeIf { it > 0 }?.seconds ?: DEV_CLIP_TTL
        val pending = goAsync()
        app.actions.launch {
            attempt { core.post(LocalFile(path), MediaKind.KIND_CLIP, rooms, ttl, notify) }
                .onSuccess { pending.setResult(Activity.RESULT_OK, "posted", null) }
                .onFailure {
                    app.log.warn("dev_clip_post_failed", cause = it)
                    pending.setResult(Activity.RESULT_CANCELED, "failed", null)
                }
            pending.finish()
        }
    }
}
