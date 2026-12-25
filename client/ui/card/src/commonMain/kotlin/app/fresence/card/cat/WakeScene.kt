package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset

private val AtTheName = Offset(-1f, -0.15f)
private val Asleep = Look(eyes = Eyes.CLOSED)

internal val WakeScene = catScene(Stance(PEEK_SCALE), SeatWish.AnyTile(seats = 1), reason = CatReason.CAME_ONLINE, reach = 47f) {
    beat("rise", 1_500, CatStep.To("yawn"), enters = Asleep) {
        at(0, pace = 0.65f) { copy(up = CHIN_UP - 9f, lean = 9f, earL = 0.35f, earR = 0.35f) }
        at(500) { copy(paws = 1f) }
        at(1_050) { copy(eyes = Eyes.HALF, gaze = Offset(0f, 0.5f)) }
    }
    beat("yawn", 1_500, CatStep.To("nod")) {
        at(0, pace = 0.8f) {
            copy(up = CHIN_UP + 3f, lean = -4f, squash = -0.45f, eyes = Eyes.SQUEEZED, mouth = Mouth.O, earL = 0.8f, earR = 0.8f, gaze = Offset(0f, -0.6f))
        }
        at(950) { copy(up = CHIN_UP, lean = 0f, squash = 0f, eyes = Eyes.HALF, mouth = Mouth.FLAT, earL = 0.2f, earR = 0.2f, gaze = Offset(0f, 0.4f)) }
    }
    beat("nod", 1_100, CatStep.To("see")) {
        at(0, pace = 0.6f) { copy(up = CHIN_UP - 13f, lean = 11f, eyes = Eyes.CLOSED) }
        at(760) { copy(earL = 0.7f) }
        at(900) { copy(earL = 0f) }
    }
    beat("see", 1_000, CatStep.To("glad")) {
        at(0, pace = 1.7f) {
            copy(up = CHIN_UP + 5f, lean = -6f, squash = 0f, eyes = Eyes.WIDE, mouth = Mouth.O, earL = 0f, earR = 0f, gaze = AtTheName, paws = 1f)
        }
        push(60, 2.8f)
        at(420) { copy(up = CHIN_UP) }
        blink(620)
    }
    beat("glad", 2_300, CatStep.Leave) {
        at(0) { copy(eyes = Eyes.HAPPY, mouth = Mouth.SMILE) }
        for (hop in 0 until 2) {
            at(180 + hop * 420, pace = 1.3f) { copy(up = CHIN_UP - 5f, squash = 0.4f) }
            push(200 + hop * 420, 1.8f)
            at(330 + hop * 420, pace = 1.3f) { copy(up = CHIN_UP + 3f, squash = 0f) }
        }
        at(1_050) { copy(up = CHIN_UP) }
        at(1_450) { copy(eyes = Eyes.HALF, gaze = Offset.Zero, lean = 0f) }
    }
    answer("see", from = "rise")
    answer("see", from = "yawn")
    answer("see", from = "nod")
}
