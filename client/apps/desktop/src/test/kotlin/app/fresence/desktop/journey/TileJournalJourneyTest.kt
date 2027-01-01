package app.fresence.desktop.journey

import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.swipeUp
import app.fresence.model.tiles.JournalAdded
import fresence.content.v1.FieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val FIELD = "cups"
private const val HUGE = 123_456_789_012_345_680.0
private const val HUGE_SHOWN = "123456789012345680"
private const val MANY = 40
private const val MIN_SEEN = 40f
private const val SET_AMOUNT = 7.0
private const val COUNTING_TILE = """tile({
  api: 2,
  name: "Cups",
  sample: {},
  record: { cups: { type: "number", label: "Cups", value: 2 } },
  on: { drink: { label: "+ cup", add: () => ({}) } },
  render: () => ({ plate: "secondaryContainer", tap: "drink", nodes: [text("Drink", 16, 64, 20)] }),
});"""
private const val WATER = "ml"
private const val STEPS_DOWN = 5
private const val FOUR_HOURS = 240
private const val MIN_HEADING = 20f
private val NOON = LocalTime(12, 0)
private val NIGHT = LocalTime(1, 30)
private const val WATER_TILE = """tile({
  api: 2,
  name: "Water",
  record: { ml: { type: "number", label: "Volume", unit: "ml", value: 250 } },
  on: { drink: { label: "+ glass", add: () => ({}) } },
  sample: { records: [{ ml: 250 }, { ml: 500 }] },
  render: ({ records }) => ({ plate: "secondaryContainer", tap: "drink", nodes: [text("Water " + sum(records, "ml") + " ml", 16, 64, 20)] }),
});"""

private val DayStartsRow = hasText("The day starts at") and hasClickAction()
private val FourHours = hasContentDescription("4 hours") and hasClickAction()

private val JournalRow = hasText("All entries") and hasClickAction()
private val Cross = hasContentDescription("Close") and hasClickAction()
private val AddEntry = hasText("Add entry") and hasClickAction()
private val Entries = hasTestTag("journal-entry")
private val SheetValue = hasTestTag("journal-value")
private val Less = hasContentDescription("Less") and hasClickAction()
private val More = hasContentDescription("More") and hasClickAction()
private val Done = hasText("Done") and hasClickAction()
private val Delete = hasText("Delete") and hasClickAction()
private val Deleted = hasContentDescription("Undo the deletion of an entry")
private val TapAdds = hasContentDescription("A press adds") and hasSetTextAction()
private val CountingCell = hasContentDescription("Drink", substring = true) and hasClickAction()
private val SaveToAFile = hasContentDescription("Save to a file") and hasClickAction()
private val WATER_FILE = Regex("""Water \d{4}-\d{2}-\d{2}\.csv""")

private fun entry(value: String) = Entries and hasText(value)

class TileJournalJourneyTest {
    @Test
    fun anEntryIsAddedChangedAndDeletedWithUndo() = journey("the journal of a tile", computer("ann")) { (ann) ->
        val tile = ann.usesACardMadeFor(UsersAgent(ann), COUNTING_TILE)
        ann.hasWritten(tile, 2.0, ago = 24.hours)
        ann.choosesTheOwnTileOnTheCard()
        ann.opensTheJournal()
        ann.sees("Yesterday")

        ann.addsOneMore()
        ann.seesTheRecords(tile, 2.0, 3.0)
        ann.sees("Today")
        ann.raises("3")
        ann.seesTheRecords(tile, 2.0, 4.0)

        ann.deletes("4")
        ann.seesTheRecords(tile, 2.0, 4.0)
        ann.takesTheDeletionBack("4")
        ann.deletes("4")
        ann.seesTheDeletionWritten(tile, 2.0)

        ann.deletes("2")
        ann.addsOneMore()
        ann.goesBack()
        ann.seesTheRecords(tile, 3.0)
        ann.opensTheJournal()
        ann.deletes("3")
        ann.closesTheJournal()
        ann.seesTheRecords(tile)

        ann.setsWhatATapAdds(tile, SET_AMOUNT)
        ann.leavesTheEditor()
        ann.tapsTheCard()
        ann.seesTheRecords(tile, SET_AMOUNT)
    }

    @Test
    fun aWrongGlassOfYesterdayIsCorrected() = journey("a glass of water corrected in the journal", computer("ann")) { (ann) ->
        val tile = ann.usesACardMadeFor(UsersAgent(ann), WATER_TILE)
        ann.hasDrunk(tile, 400.0, daysAgo = 2, at = NOON)
        ann.hasDrunk(tile, 300.0, daysAgo = 1, at = NIGHT)
        ann.hasDrunk(tile, 500.0, daysAgo = 1, at = NOON)
        ann.hasDrunk(tile, 200.0, daysAgo = 0, at = null)
        ann.seesTheTotal(1400)
        ann.choosesTheOwnTileOnTheCard()
        ann.opensTheJournal()
        ann.sees("Yesterday")

        ann.lowers("500 ml", to = "250 ml")
        ann.seesTheRecords(tile, 400.0, 300.0, 250.0, 200.0, field = WATER)
        ann.seesTheEntryUnder("250 ml", "Yesterday", above = "300 ml")
        val sameDay = ann.gapBetween("250 ml", "300 ml")

        ann.goesBack()
        ann.startsTheDayAtFour(tile)
        ann.opensTheJournal()
        ann.seesADayBetween("250 ml", "300 ml", sameDay)
        ann.goesBack()
        ann.leavesTheEditor()
        ann.seesTheTotal(1150)
    }

    @Test
    fun theJournalIsSavedToAFile() = journey("the journal of a tile saved to a file", computer("ann")) { (ann) ->
        val tile = ann.usesACardMadeFor(UsersAgent(ann), WATER_TILE)
        ann.choosesTheOwnTileOnTheCard()
        ann.opensTheJournal()
        ann.seesNothingToSave()

        ann.hasDrunk(tile, 300.0, daysAgo = 1, at = NOON)
        ann.hasDrunk(tile, 500.0, daysAgo = 0, at = null)
        ann.deletes("500 ml")
        ann.savesTheJournal()
        ann.seesOneFileOfWater("300")
        ann.seesTheUndoStillOffered()

        ann.savesTwiceInARow()
        ann.seesTheFiles(2)

        ann.cannotSaveTheJournal()
        ann.seesTheFiles(2)
    }

    @Test
    fun theJournalPageOfAPhoneSavesItToAFile() = journey(
        "the journal of a tile saved on a phone",
        computer("ann"),
        phone("ann.phone"),
    ) { (ann, phone) ->
        val tile = ann.usesACardMadeFor(UsersAgent(ann), WATER_TILE)
        ann.leavesTheEditor()
        phone.joinsTheAccountOf(ann)
        phone.opensTheEditor()
        phone.choosesTheOwnTileOnTheCard()
        phone.opensTheJournal()
        phone.seesNothingToSave()

        phone.hasDrunk(tile, 300.0, daysAgo = 1, at = NOON)
        phone.savesTheJournal()
        phone.seesOneFileOfWater("300")
    }

    @Test
    fun aMisusedJournalKeepsItsEntries() = journey("the journal of a tile misused", computer("ann")) { (ann) ->
        val tile = ann.usesACardMadeFor(UsersAgent(ann))
        repeat(MANY) { ann.hasWritten(tile, it + 1.0, ago = (it * 7 + 1).hours) }
        ann.hasWritten(tile, HUGE, ago = 1.seconds)
        ann.choosesTheOwnTileOnTheCard()
        ann.leavesTheJournalMidWay()
        ann.opensTheJournal()
        ann.seesTheTimeBesideAHugeValue()
        ann.seesBothStepsBesideAHugeValue()
        ann.seesTheRecordCount(tile, MANY + 1)

        ann.addsTwiceInARow()
        ann.seesTheRecordCount(tile, MANY + 2)
        ann.opensASheetAndLeavesItMidWay()
        ann.seesTheRecordCount(tile, MANY + 2)
        ann.scrollsToTheOldest("$MANY")

        ann.deletes("$MANY")
        ann.restartsTheApp()
        ann.opensTheEditor()
        ann.choosesTheOwnTileOnTheCard()
        ann.opensTheJournal()
        ann.seesTheRecordCount(tile, MANY + 1)
    }
}

private fun Device.joinsTheAccountOf(other: Device) {
    opensTheApp()
    other.showsACodeForANewDevice()
    saysIAlreadyUseFresence()
    scans(other)
    other.takesIn(this)
    other.goesBack()
}

private fun Device.seesNothingToSave() = step("is offered no file of an empty journal") {
    check(!shows(SaveToAFile)) { "an empty journal offers a file" }
}

private fun Device.savesTheJournal() = step("saves the journal to a file") {
    press(SaveToAFile)
    await("a saved file") { saved.isNotEmpty() }
}

private fun Device.seesOneFileOfWater(vararg values: String) = step("has one file of ${values.toList()}") {
    val file = saved.single()
    check(WATER_FILE.matches(file.name)) { "the file is named ${file.name}" }
    val written = file.text.trim().lines().drop(1).map { it.substringAfterLast(',') }
    check(written == values.toList()) { "the file holds $written" }
}

private fun Device.seesTheUndoStillOffered() = step("is still offered the undo") {
    check(shows(Deleted)) { "the undo was gone before the file was saved" }
}

private fun Device.savesTwiceInARow() = step("presses save twice while the chooser is open") {
    val answer = CompletableDeferred<Unit>()
    saveChooser = answer
    clicksTwice(SaveToAFile)
    answer.complete(Unit)
    await("one more file") { saved.size > 1 }
    passes(1.seconds)
}

private fun Device.seesTheFiles(count: Int) = step("has $count files") {
    check(saved.size == count) { "${saved.size} files, not $count" }
}

private fun Device.cannotSaveTheJournal() = step("cannot save the file") {
    savesFiles = false
    press(SaveToAFile)
    await("the failure said") { shows(hasText("The file was not saved")) }
}

private fun Device.hasDrunk(tile: String, ml: Double, daysAgo: Int, at: LocalTime?) {
    val zone = TimeZone.currentSystemDefault()
    val now = clock.now()
    val time = at?.let { now.toLocalDateTime(zone).date.minus(daysAgo, DateTimeUnit.DAY).atTime(it).toInstant(zone) } ?: now
    engine { check(tileJournal.add(tile, time, zone, mapOf(WATER to FieldValue(number = ml))) is JournalAdded.Added) }
}

private fun Device.seesTheTotal(ml: Int) = step("sees $ml ml on the tile") {
    await("$ml ml on the tile") { shows(hasContentDescription("Water $ml ml", substring = true)) }
}

private fun Device.lowers(value: String, to: String) = step("lowers the entry $value to $to") {
    press(entry(value))
    await("the sheet") { shows(Less) }
    repeat(STEPS_DOWN) { press(Less) }
    await("$to in the sheet") { shows(SheetValue and hasText(to)) }
    press(Done)
    await("no sheet") { !shows(SheetValue) && shows(entry(to)) }
}

private fun Device.seesTheEntryUnder(value: String, day: String, above: String) = step("sees $value under $day") {
    val at = centerOf(entry(value)).y
    check(centerOf(hasText(day)).y < at && at < centerOf(entry(above)).y) { "$value is not under $day" }
}

private fun Device.gapBetween(upper: String, lower: String) = centerOf(entry(lower)).y - centerOf(entry(upper)).y

private fun Device.seesADayBetween(upper: String, lower: String, withoutOne: Float) = step("sees a day between $upper and $lower") {
    await("a day between $upper and $lower") { shows(entry(upper)) && shows(entry(lower)) && gapBetween(upper, lower) > withoutOne + MIN_HEADING }
}

private fun Device.startsTheDayAtFour(tile: String) = step("starts the day at 04:00") {
    scrollsToAndPresses(DayStartsRow)
    press(FourHours)
    press(Done)
    await("the start kept") { engine { tileJournal.spec(tile).first()?.setup?.dayStarts } == FOUR_HOURS }
    await("04:00 in the panel") { shows(DayStartsRow and hasText("04:00")) }
}

private fun Device.setsWhatATapAdds(tile: String, amount: Double) = step("sets a tap to add $amount") {
    submitsText(TapAdds, amount.toInt().toString())
    await("the amount kept") { model.me?.content?.tile_setups?.get(tile)?.tap_adds == amount }
}

private fun Device.tapsTheCard() = step("taps the tile on the card") { press(CountingCell) }

private fun Device.hasWritten(tile: String, value: Double, ago: Duration) {
    val at = clock.now() - ago
    engine { check(tileJournal.add(tile, at, TimeZone.currentSystemDefault(), mapOf(FIELD to FieldValue(number = value))) is JournalAdded.Added) }
}

private fun Device.records(tile: String, field: String = FIELD) =
    engine { tileJournal.records(tile).first().sortedBy { it.at }.map { it.fields[field]?.number } }

private fun Device.seesTheRecords(tile: String, vararg values: Double, field: String = FIELD) = step("has the records ${values.toList()}") {
    await("records ${values.toList()}, not ${records(tile, field)}") { records(tile, field) == values.toList() }
}

private fun Device.seesTheRecordCount(tile: String, count: Int) = step("has $count records") {
    await("$count records, not ${records(tile).size}") { records(tile).size == count }
}

private fun Device.opensTheJournal() = step("opens the journal") {
    scrollsToAndPresses(JournalRow)
    await("the journal") { shows(AddEntry) }
}

private fun Device.closesTheJournal() = step("closes the journal with its cross") {
    pressTheFirstOf(Cross)
    await("the panel without the journal") { !shows(AddEntry) && shows(JournalRow) }
}

private fun Device.addsOneMore() = step("adds an entry one above the offered") {
    press(AddEntry)
    press(More)
    press(Done)
    await("no sheet") { !shows(SheetValue) }
}

private fun Device.raises(value: String) = step("raises the entry $value") {
    press(entry(value))
    press(More)
    press(Done)
    await("no sheet") { !shows(SheetValue) }
}

private fun Device.deletes(value: String) = step("deletes the entry $value") {
    press(entry(value))
    press(Delete)
    await("the entry gone with an undo") { !shows(SheetValue) && !shows(entry(value)) && shows(Deleted) }
}

private fun Device.takesTheDeletionBack(value: String) = step("takes the deletion back") {
    press(Deleted and hasClickAction())
    await("the entry back") { shows(entry(value)) && !shows(Deleted) }
}

private fun Device.seesTheDeletionWritten(tile: String, vararg left: Double) {
    step("sees the undo go") { await("no undo") { !shows(Deleted) } }
    seesTheRecords(tile, *left)
}

private fun Device.seesTheTimeBesideAHugeValue() = step("sees the time beside a huge value") {
    val time = hasTestTag("journal-time") and hasAnySibling(hasText(HUGE_SHOWN))
    check(showsWhole(time)) { "the time is squeezed" }
}

private fun Device.seesBothStepsBesideAHugeValue() = step("sees both steps beside a huge value") {
    press(AddEntry)
    await("the sheet") { shows(More) }
    check(widthOf(Less) >= MIN_SEEN && widthOf(More) >= MIN_SEEN) { "the steps are squeezed to ${widthOf(Less)} and ${widthOf(More)}" }
    goesBack()
    await("no sheet") { !shows(SheetValue) && shows(AddEntry) }
}

private fun Device.addsTwiceInARow() = step("adds with every button pressed twice") {
    clicksTwice(AddEntry)
    clicksTwice(Done)
    await("no sheet") { !shows(SheetValue) }
}

private fun Device.opensASheetAndLeavesItMidWay() = step("leaves the sheet while it comes up") {
    onFrames {
        press(AddEntry)
        passes(48.milliseconds)
        goesBack()
    }
    await("the page without the sheet") { !shows(SheetValue) && shows(AddEntry) }
}

private fun Device.leavesTheJournalMidWay() = step("leaves the journal while it comes in") {
    await("the row") { shows(JournalRow) }
    onFrames {
        scrollsToAndPresses(JournalRow)
        passes(48.milliseconds)
        goesBack()
    }
    await("the panel again") { !shows(AddEntry) && shows(JournalRow) }
}

private fun Device.scrollsToTheOldest(value: String) = step("scrolls to the oldest entry") {
    val list = hasScrollAction() and hasAnyDescendant(Entries)
    await("the oldest entry") {
        shows(entry(value)) || run {
            touches(list) { swipeUp() }
            false
        }
    }
    check(centerOf(entry(value)).y < centerOf(AddEntry).y) { "the oldest entry is under the button" }
}
