package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset

internal const val PEEK_SCALE = 0.76f

private val Sly = Look(eyes = Eyes.HALF, gaze = Offset(1f, -0.1f))

internal val TapsScene = catScene(Stance(PEEK_SCALE), SeatWish.AnyTile(seats = 2), reach = 65f) {
    beat("peek", 900, CatStep.To("look")) {
        at(0) { copy(up = EAR_TIPS) }
        at(450) { copy(up = EYES_UP) }
        blink(750)
    }
    beat("look", 6_000, CatStep.Leave) {
        at(0) { copy(up = CHIN_UP, paws = 1f, mouth = Mouth.SMILE) }
        at(2_000) { copy(gaze = Offset(-0.8f, 0.4f)) }
        at(3_600) { copy(gaze = Offset(0.8f, 0.2f)) }
        blink(1_700, 4_300)
    }
    beat("squeeze", 4_000, CatStep.Leave) {
        at(0, pace = 1.7f) { copy(squash = 1f, eyes = Eyes.SQUEEZED, earL = 0.5f, earR = 0.5f, up = CHIN_UP - 5f, paws = 1f) }
        push(20, 2.6f)
        at(280) { copy(squash = 0f, eyes = Eyes.OPEN, earL = 0f, earR = 0.7f, up = CHIN_UP, mouth = Mouth.FLAT, gaze = Offset(0.2f, 0.9f)) }
        at(480) { copy(earR = 0f) }
        at(820) { copy(gaze = Offset.Zero) }
        blink(1_000)
    }
    beat("sulk", 4_000, CatStep.Leave) {
        at(0, pace = 1.7f) { copy(squash = 1f, eyes = Eyes.SQUEEZED, earL = 0.8f, earR = 0.8f, up = CHIN_UP - 6f) }
        push(20, 2.6f)
        at(300) { copy(squash = 0f, eyes = Eyes.HALF, earL = 1f, earR = 1f, up = CHIN_UP - 3f, lean = 7f) }
        blink(850)
    }
    beat("swat", 1_300, CatStep.To("ears")) {
        at(0, pace = 1.5f) { copy(paw = Offset(-53f, -26f), lean = 4f, squash = 0f, gaze = Offset(-0.8f, 0.4f), earL = 0.1f) }
        at(200) { copy(paw = Offset(-54f, -34f), lean = 7f) }
        at(380, pace = 1.9f) { copy(paw = Offset(-41f, 9f), eyes = Eyes.WIDE, mouth = Mouth.O, lean = -5f, gaze = Offset(-0.3f, 0.7f), earL = 0.5f) }
        push(475, 4f, tilt = -4f)
        at(760) { copy(paw = PAW_REST, lean = 0f, gaze = Offset(0.2f, 0.3f)) }
        letGo(890)
        at(890 + LET_GO_MS, pace = 1.2f) { copy(up = UNDER) }
    }
    beat("ears", 1_800, CatStep.ToNextSeat("sly")) {
        at(330) { copy(up = EAR_TIPS, earL = 0f, earR = 0f) }
        at(730) { copy(earL = 0.5f) }
        at(930) { copy(earL = 0f, earR = 0.5f) }
        at(1_130) { copy(earR = 0f) }
        dropDown(1_350)
    }
    beat("duck", 450, CatStep.ToNextSeat("sly")) { dropDown(0) }
    beat("sly", 2_600, CatStep.Gone, enters = Sly) {
        at(300, pace = 0.8f) { copy(up = CHIN_UP - 4f) }
        at(1_000) { copy(gaze = Offset.Zero) }
        at(1_750, pace = 1.2f) { copy(up = UNDER) }
    }
    answer("squeeze", taps = 1)
    answer("sulk", taps = 2)
    answer("swat", taps = 3)
    answer("duck", from = "ears")
}
