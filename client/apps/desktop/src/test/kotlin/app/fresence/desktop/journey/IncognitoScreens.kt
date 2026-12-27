package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import fresence.content.v1.Card
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.TextTile
import fresence.content.v1.Widget

private val Hide = hasText("Hide") and hasClickAction()
private val ForAQuarterOfAnHour = hasContentDescription("15 minutes") and hasClickAction()
private val ShowUp = hasText("Show up") and hasClickAction()

internal fun Device.writesOnItsCard(words: String) = step("writes \"$words\" on its card") {
    val note = Widget(place = Place(cols = 4, rows = 1), text = TextTile(text = words))
    engine {
        editAccount(model.value.me?.content) { it.copy(main_card = (it.main_card ?: Card()).copy(layout = Layout(row = listOf(note)))) }
    }
}

internal fun Device.hides() = step("hides for 15 minutes") {
    holdsItsCard()
    press(Hide)
    press(ForAQuarterOfAnHour)
    sees("Hidden")
}

internal fun Device.showsUp() = step("shows up") {
    holdsItsCard()
    press(ShowUp)
    stopsSeeing("Hidden")
}

internal fun Device.doesNotSee(text: String) = step("does not see \"$text\"") {
    check(texts().none { text in it }) { "\"$text\" is on the screen: ${texts()}" }
}

internal fun Device.holdsItsCard() = rightClicks(hasText(checkNotNull(model.me?.content?.main_card?.name)))
