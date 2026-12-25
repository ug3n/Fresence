package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset

private val FromBehind = Look(facing = 0f)

internal val TailScene = catScene(Stance(scale = 0.6f, sits = true), SeatWish.PlayingTile) {
    beat("sit", MUSIC_BEAT_MS * 6, CatStep.To("glance"), enters = FromBehind) {
        at(0, pace = 0.85f) { copy(up = SEATED) }
        push(200, 3.6f)
        tail(260, out = true)
        groove(MUSIC_BEAT_MS, on = true)
        at(MUSIC_BEAT_MS * 3) { copy(earR = 0.6f) }
        at(MUSIC_BEAT_MS * 3 + 190) { copy(earR = 0f) }
    }
    beat("glance", MUSIC_BEAT_MS * 3, CatStep.To("last")) {
        tail(0, out = true)
        groove(0, on = true)
        at(0) { copy(up = SEATED, facing = 1f, gaze = Offset(0.4f, 0f), eyes = Eyes.HALF) }
        blink(900)
    }
    beat("last", MUSIC_BEAT_MS * 2, CatStep.To("down")) {
        at(0) { copy(facing = 0f, gaze = Offset.Zero) }
        groove(334, on = false)
        at(864) { copy(up = SEATED + 4f) }
    }
    beat("down", 1_600, CatStep.Gone) {
        at(0) { copy(up = UNDER) }
        push(160, -2.2f)
        tail(850, out = false)
    }
    answer("glance", from = "sit")
    answer("glance", from = "last")
}
