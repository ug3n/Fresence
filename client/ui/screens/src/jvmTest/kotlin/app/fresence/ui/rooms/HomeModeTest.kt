package app.fresence.ui.rooms

import app.fresence.demo.DemoClock
import app.fresence.model.RoomId
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomItem
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals

class HomeModeTest {
    private val friend = sampleCards(DemoClock().now()).filterIsInstance<PersonUi>().first()

    private val alone = room(alone = true)
    private val together = room(alone = false)
    private val closed = room(alone = true, canInvite = false)
    private val joining = room(alone = false, canInvite = false, joining = true)

    private class Case(
        val name: String,
        val expected: HomeMode,
        val room: RoomItem?,
        val samples: Boolean,
        val wide: Boolean = false,
        val friend: PersonUi? = null,
        val handedOff: Boolean = false,
    )

    private fun room(alone: Boolean, canInvite: Boolean = true, joining: Boolean = false) =
        RoomItem(RoomId("room".encodeUtf8()), "Room", joining, updateNeeded = false, canInvite = canInvite, alone = alone)

    private fun check(vararg cases: Case) = assertEquals(
        cases.map { it.name to it.expected },
        cases.map { it.name to homeMode(it.room, it.samples, it.wide, it.friend, it.handedOff) },
    )

    @Test
    fun aHomeWithoutARoomHasNothingElseToShow() = check(
        Case("first run", HomeMode.NoRoom, room = null, samples = true),
        Case("left the last room", HomeMode.NoRoom, room = null, samples = false),
        Case("on a desktop", HomeMode.NoRoom, room = null, samples = true, wide = true),
    )

    @Test
    fun invitingComesFirstOnlyAloneWithTheSamplesInARoomThatCanInvite() = check(
        Case("alone on a phone", HomeMode.InviteFirst(alone, beside = false), alone, samples = true),
        Case("alone on a desktop", HomeMode.InviteFirst(alone, beside = true), alone, samples = true, wide = true),
        Case("cannot invite", HomeMode.Cards(closed), closed, samples = true),
        Case("with members", HomeMode.Cards(together), together, samples = true),
        Case("still joining", HomeMode.Cards(joining), joining, samples = true),
        Case("a friend has been here", HomeMode.Cards(alone), alone, samples = false),
        Case("a room on a desktop", HomeMode.Cards(together), together, samples = false, wide = true),
    )

    @Test
    fun theFirstFriendTakesTheSamplesPlaceAndLeavesItsSpace() = check(
        Case("arriving", HomeMode.Handoff(together, friend), together, samples = false, friend = friend),
        Case("arriving while the room reads as alone", HomeMode.Handoff(alone, friend), alone, samples = true, friend = friend),
        Case("arriving on a desktop, where the lanes play it", HomeMode.Cards(together), together, samples = false, wide = true, friend = friend),
        Case("arriving again", HomeMode.Handoff(together, friend), together, samples = false, friend = friend, handedOff = true),
        Case("arrived", HomeMode.HandedOff(together), together, samples = false, handedOff = true),
        Case("arrived and left", HomeMode.HandedOff(alone), alone, samples = true, handedOff = true),
    )
}
