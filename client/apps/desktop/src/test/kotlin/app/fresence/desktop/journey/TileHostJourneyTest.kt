package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import kotlin.test.Test

private const val HOST = "the-ratings-of-every-chess-player-of-the-whole-world.a-service-with-a-long-name.invalid"
private const val NICK = "Nick on the chess site"
private const val VIEW = "tile({ api: 2, name: \"Chess\", sample: { rating: { now: 1 } }, " +
    "settings: { nick: { type: \"text\", label: \"$NICK\" } }, " +
    "render: ({ data }) => [text(String(data.rating?.now ?? \"-\"), 16, 16, 12)] });"
private const val SOURCE = "source({ needs: { rating: { uses: [\"nick\"], every: \"1h\", url: s => \"https://$HOST/\" + s.nick, read: a => a } } });"
private const val WAITS = "No data until you allow the address"

private val Allow = hasText("Allow") and hasClickAction()
private val Nick = hasContentDescription(NICK) and hasSetTextAction()

class TileHostJourneyTest {
    @Test
    fun aTypedSettingGoesToANewHostOnlyOnceItsOwnerAllowsIt() = journey("a new host of a tile", computer("ann")) { (ann) ->
        val agent = UsersAgent(ann)
        val tile = ann.usesAChessTile(agent)
        ann.choosesTheOwnTileOnTheCard()
        ann.typesTheNick(tile)

        agent.runs(ann.asksTheAgentItStarts("show my rating")).draws(null, tile, VIEW, SOURCE)
        ann.seesTheAgentLeave()
        ann.sees(WAITS)
        ann.sees(HOST)
        ann.sees("Gets: $NICK")
        check(ann.allowedHosts(tile).isEmpty()) { "allowed by nobody: ${ann.allowedHosts(tile)}" }

        ann.allowsTheHost()
        ann.stopsSeeing(WAITS)
        ann.await("the host allowed") { ann.allowedHosts(tile) == listOf(HOST) }
    }
}

private fun Device.usesAChessTile(agent: UsersAgent): String {
    installsAnAgentThatStaysAtWork()
    opensTheApp()
    servesAnAgent()
    opensTheEditor()
    asksInTheEditor("my chess rating")
    val card = wishes().keys.single()
    agent.namesACard(card)
    agent.draws(card, "main", VIEW)
    agent.puts(card, "Chess")
    isOfferedTheMadeCard()
    usesTheMadeCard()
    await("main card of the set") { mainLayout() == savedCards()[card]?.layout }
    stopsSeeing("Keep mine")
    return "$card-main"
}

private fun Device.typesTheNick(tile: String) = step("types the nick") {
    submitsText(Nick, "anna")
    await("the nick kept") { model.me?.content?.tile_setups?.get(tile)?.settings?.get("nick")?.text == "anna" }
}

private fun Device.allowedHosts(tile: String) = model.me?.content?.tile_grants?.get(tile)?.hosts.orEmpty().map { it.host }

private fun Device.allowsTheHost() = step("allows the host") { press(Allow) }
