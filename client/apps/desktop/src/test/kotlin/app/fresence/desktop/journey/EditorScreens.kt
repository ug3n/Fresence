package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import app.fresence.model.pickedDay
import app.fresence.model.toInstant
import fresence.content.v1.Card
import fresence.content.v1.MeasureTile
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

private val Back = hasContentDescription("Back") and hasClickAction()
private val EditCard = hasText("Edit card") and hasClickAction()
private val ValuesTab = hasContentDescription("Values") and hasClickAction()
private val DateSample = hasText("Date") and hasClickAction()
private val DateOnTheCard = hasText("until ", substring = true)
private val AddTime = hasText("Add time") and hasClickAction()
private val ConfirmTime = hasText("Done") and hasClickAction()

internal fun Device.addsADateToItsCard() = step("adds a date to its card") {
    rightClicks(hasText(checkNotNull(model.me?.content?.main_card?.name)))
    press(EditCard)
    press(ValuesTab)
    press(DateSample)
    await("saved date") { ownDate()?.pickedDay != null }
}

internal fun Device.leavesTheEditor() = step("leaves the editor") { press(Back) }

internal fun Device.editsTheDateOnItsCard() = step("edits the date on its card") {
    rightClicksWithin(DateOnTheCard)
    press(EditCard)
}

internal fun Device.addsATimeToTheDate() = step("adds a time to the date") {
    val day = checkNotNull(ownDate()?.pickedDay)
    press(AddTime)
    press(ConfirmTime)
    await("saved time on the same day") {
        ownDate()?.at?.toInstant()?.toLocalDateTime(TimeZone.currentSystemDefault())?.date == day
    }
}

internal fun Device.getsTheDateOf(friend: Device) = step("gets the date of $friend") {
    await("date of $friend") {
        val account = friend.model.me?.account
        val card = model.cards.values.firstNotNullOfOrNull { it[account] }?.card
        card?.date() == checkNotNull(friend.ownDate())
    }
}

private fun Device.ownDate(): MeasureTile? = model.me?.content?.main_card?.date()

private fun Card.date(): MeasureTile? = layout?.let { it.row + it.detail }.orEmpty().firstNotNullOfOrNull { tile -> tile.measure?.takeIf { it.ref == null } }
