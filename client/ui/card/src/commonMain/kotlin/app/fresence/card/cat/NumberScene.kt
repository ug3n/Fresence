package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset
import app.fresence.card.motion.TileProp

private val FirstHit = Offset(0.2f, 0.3f)
private val SecondHit = Offset(0.35f, 0.65f)

internal val NumberScene = catScene(Stance(PEEK_SCALE), SeatWish.RightOf(TileProp.BIG_VALUE, gap = 16f), reach = 61f) {
    beat("peek", 1_800, CatStep.To("raise")) {
        at(0) { copy(up = EAR_TIPS, gaze = Offset(-0.5f, 0.6f)) }
        at(650) { copy(up = EYES_UP, gaze = Offset(-0.9f, 1f)) }
        blink(1_200)
        at(1_400) { copy(gaze = Offset.Zero) }
    }
    beat("raise", 1_155, CatStep.To("hit")) {
        at(0) { copy(up = CHIN_UP, paws = 1f, gaze = Offset(-1f, 1f), lean = -6f) }
        at(550) { copy(paw = Offset(-50f, -34f), eyes = Eyes.WIDE, lean = 4f) }
        at(990) { copy(paw = Offset(-44f, -42f), lean = 8f) }
    }
    beat("hit", 1_475, CatStep.To("again")) {
        hit(0, FirstHit, pace = 1.9f) { copy(lean = -9f) }
        prop(95, PropMove.HANG)
        push(95, 3f)
        at(395) { copy(paw = PAW_REST, eyes = Eyes.OPEN) }
        at(715) { copy(lean = -14f, earL = 0.25f, mouth = Mouth.O) }
        at(1_245) { copy(gaze = Offset.Zero, lean = 0f, earL = 0f, mouth = Mouth.FLAT) }
    }
    beat("again", 2_480, CatStep.To("guilty")) {
        at(0) { copy(paw = Offset(-46f, -14f)) }
        hit(325, SecondHit, pace = 1.9f)
        prop(420, PropMove.FALL)
        push(420, 2.2f)
        at(700) { copy(paw = PAW_REST, gaze = Offset(-0.9f, 1f), lean = -10f, eyes = Eyes.WIDE) }
        at(1_370) { copy(gaze = Offset.Zero, lean = 0f, eyes = Eyes.OPEN) }
        blink(1_670)
        at(1_920) { copy(earL = 0.9f, earR = 0.9f, gaze = Offset(0.9f, 0f)) }
        at(2_320) { copy(up = CHIN_UP + 4f) }
    }
    beat("guilty", 2_400, CatStep.Gone) {
        letGo(0)
        at(LET_GO_MS, pace = 1.2f) { copy(up = UNDER, earL = 0.3f, earR = 0.3f) }
        prop(540, PropMove.RETURN)
        at(1_140) { copy(up = EAR_TIPS, earL = 0f, earR = 0f, gaze = Offset.Zero) }
        at(1_790) { copy(up = UNDER) }
    }
}
