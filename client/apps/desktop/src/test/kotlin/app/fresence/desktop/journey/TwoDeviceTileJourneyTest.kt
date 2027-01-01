package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import app.fresence.desktop.tempDir
import fresence.content.v1.Element
import kotlin.test.Test

private const val MOUSE = "Logitech MX Master 3S Wireless Performance Mouse of Ann"
private const val WALK_LABEL = "Steps walked since the morning"
private const val DAY_VIEW = """tile({
  api: 2,
  name: "Day",
  sample: {
    power: [{ name: "Laptop", level: 50 }, { name: "Phone", level: 80 }],
    songs: [{ name: "Laptop", playing: false }, { name: "Phone", playing: true, title: "Song" }],
    work: { load: 30 },
    walk: { steps: 4200 },
  },
  render: ({ data }) => [
    ...data.power.map((of, i) => text(of.name + " " + Math.round(of.level) + "%", 16, 16 + i * 20, 12)),
    ...data.songs.map((of, i) => text(of.name + ": " + (of.playing ? of.title : "nothing now"), 16, 60 + i * 20, 12)),
    text(data.walk.steps + " steps", 16, 104, 12),
    text("load " + Math.round(data.work.load) + "%", 16, 124, 12),
  ],
});"""
private const val DAY_SOURCE = """source({ needs: {
  power: { app: "battery", from: "many", accessories: true, label: "Batteries" },
  songs: { app: "media", from: "many" },
  work: { app: "cpu" },
  walk: { app: "steps", label: "$WALK_LABEL" },
} });"""

class TwoDeviceTileJourneyTest {
    private val ofPhone = Sensors(battery = 0.8f, song = "Night Drive")
    private val powerSupply = tempDir("fresence-journey-power")

    @Test
    fun aTileOfTheComputerAndThePhoneWaitsForStepsAndThenFollowsBoth() = journey(
        "a tile of two devices",
        computer("ann", powerSupply, Sensors(battery = 0.5f, load = 0.25f)),
        phone("ann.phone", sensors = ofPhone),
        computer("bob"),
    ) { (ann, phone, bob) ->
        ann.installsAnAgentThatStaysAtWork()
        listOf(ann, phone, bob).forEach(Device::opensTheApp)
        ann.showsACodeForANewDevice()
        phone.saysIAlreadyUseFresence()
        phone.scans(ann)
        ann.takesIn(phone)
        ann.goesBack()
        ann.usesATileOfItsDay(UsersAgent(ann))

        ann.choosesTheOwnTileOnTheCard()
        ann.sees("Waiting for data: Steps from ann.phone")
        ofPhone.counts(steps = 4200)
        ann.stopsSeeing("Waiting for data")
        ann.stopsSeeing(WALK_LABEL)
        ann.opensTheSourcesOfTheTile()
        ann.sees(WALK_LABEL)
        ann.goesBack()
        ann.hasFriend(bob)
        bob.seesOnTheTileOf(ann, "ann 50%", "ann.phone 80%", "ann: nothing now", "ann.phone: Night Drive", "load 25%", "4200 steps")

        ofPhone.plays("Slow Rain")
        bob.seesOnTheTileOf(ann, "ann.phone: Slow Rain")
        ofPhone.plays(null)
        bob.seesOnTheTileOf(ann, "ann.phone: nothing now", "4200 steps")
        ann.choosesTheOwnTileOnTheCard()
        ann.turnsOffInTheFirstInput("ann.phone")
        bob.seesOnTheTileOf(ann, "ann 50%", "ann.phone: nothing now", without = "ann.phone 80%")
        powerSupply.holdsAMouse()
        ann.asksForAMouse()
        ann.picksTheMouse()
        bob.seesOnTheTileOf(ann, "ann 50%", "$MOUSE 42%")
        bob.holdsNoReadingOf(ann)
    }
}

private fun Device.opensTheSourcesOfTheTile() = step("opens the sources of the tile") {
    scrollsToAndPresses(hasContentDescription("Sources") and hasClickAction())
}

private fun Device.turnsOffInTheFirstInput(device: String) = step("turns $device off in the first input of the tile") {
    sees("Batteries")
    pressTheFirstOf(hasContentDescription(device) and hasClickAction())
}

private fun Device.usesATileOfItsDay(agent: UsersAgent) {
    servesAnAgent()
    opensTheEditor()
    asksInTheEditor("my day on both devices")
    val card = wishes().keys.single()
    agent.namesACard(card)
    agent.draws(card, "main", DAY_VIEW, DAY_SOURCE)
    agent.puts(card, "Day")
    isOfferedTheMadeCard()
    usesTheMadeCard()
    await("main card of the set") { mainLayout() == savedCards()[card]?.layout }
}

private fun Device.elementsOf(friend: Device): List<Element> =
    model.cards.values.mapNotNull { it[friend.model.me?.account] }.flatMap { card -> card.elements.values.flatMap { it.values } }

private fun Device.seesOnTheTileOf(friend: Device, vararg lines: String, without: String? = null) = step("sees ${lines.toList()} on the tile of $friend") {
    await("${lines.toList()} on the tile, not $without") {
        elementsOf(friend).flatMap { it.scene?.drawings.orEmpty() }
            .map { drawing -> drawing.scene?.nodes.orEmpty().mapNotNull { it.text?.text } }
            .any { it.containsAll(lines.toList()) && without !in it }
    }
}

private fun Device.holdsNoReadingOf(friend: Device) = step("holds no reading of $friend") {
    val held = elementsOf(friend).filter { it.steps != null || it.media != null || it.battery != null || it.load != null || it.accessory != null }
    check(held.isEmpty()) { "the friend got the values: ${held.map { it.id }}" }
}
