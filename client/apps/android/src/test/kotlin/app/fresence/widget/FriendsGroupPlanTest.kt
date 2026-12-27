package app.fresence.widget

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.model.BatteryRow
import app.fresence.model.DeviceId
import app.fresence.model.DeviceLabel
import app.fresence.model.ResolvedElement
import fresence.content.v1.Battery
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val Approved = DpSize(374.dp, 198.dp)

private fun GroupPlan.height(look: FriendsLook): Dp = head + if (rows == 0) 0.dp else gap + GroupSlotHeight * rows + look.slotGap * (rows - 1)

private fun battery(seed: Int, kind: DeviceKind, level: Float, stale: Boolean = false): BatteryRow {
    val device = DeviceId(Cast.bytes(seed))
    return BatteryRow(DeviceLabel(device, kind, null), ResolvedElement(device, Element(battery = Battery(level = level)), now, stale))
}

class FriendsGroupPlanTest {
    @Test
    fun theApprovedSizeShowsTheStripAndThreeFriends() {
        FriendsLook.entries.forEach { look ->
            val plan = groupPlan(look, Approved, others = 3, live = true)
            assertTrue(plan.strip, "$look")
            assertEquals(listOf(3, 1, 3, 0), listOf(plan.columns, plan.rows, plan.shown, plan.hidden), "$look")
        }
    }

    @Test
    fun everySizeFillsTheHeightAndFitsTheFace() {
        val sizes = (280..420 step 20).flatMap { width -> (138..460 step 7).map { height -> width to height } }
        val rooms = FriendsLook.entries.flatMap { look -> (0..12).flatMap { others -> listOf(true, false).map { live -> Triple(look, others, live) } } }
        sizes.flatMap { size -> rooms.map { size to it } }.forEach { (size, room) ->
            val (width, height) = size
            val (look, others, live) = room
            val plan = groupPlan(look, DpSize(width.dp, height.dp), others, live)
            val name = "$look ${width}x$height, $others others, live $live: $plan"
            assertEquals(height - 24f, plan.height(look).value, 0.01f, name)
            assertTrue(plan.face <= plan.head && plan.face >= 48.dp, name)
            assertEquals(others, plan.shown + plan.hidden, name)
            assertTrue(plan.shown + minOf(plan.hidden, 1) <= plan.rows * plan.columns, name)
        }
    }

    @Test
    fun friendsWithoutRoomAreCountedInTheLastSlot() {
        val plan = groupPlan(FriendsLook.COLOR, Approved, others = 8, live = true)
        assertEquals(2, plan.shown)
        assertEquals(6, plan.hidden)
    }

    @Test
    fun aTallerWidgetAddsRowsBeforeItHidesFriends() {
        val plan = groupPlan(FriendsLook.COLOR, DpSize(374.dp, 320.dp), others = 8, live = true)
        assertEquals(3, plan.rows)
        assertEquals(0, plan.hidden)
    }

    @Test
    fun aLoneFriendTakesTheWholeWidget() {
        val plan = groupPlan(FriendsLook.PLAIN, Approved, others = 0, live = true)
        assertEquals(174.dp, plan.head)
        assertEquals(BlockCorners(topStart = true, topEnd = true, bottomStart = true, bottomEnd = true), plan.stripCorners())
    }

    @Test
    fun connectedBlocksRoundOnlyTheOuterCorners() {
        val withStrip = groupPlan(FriendsLook.PLAIN, Approved, others = 3, live = true)
        assertEquals(BlockCorners(topStart = true, topEnd = true, bottomStart = false, bottomEnd = false), withStrip.stripCorners())
        assertEquals(BlockCorners(topStart = false, topEnd = false, bottomStart = true, bottomEnd = false), withStrip.slotCorners(0, 0))
        assertEquals(BlockCorners(topStart = false, topEnd = false, bottomStart = false, bottomEnd = false), withStrip.slotCorners(0, 1))
        val quiet = groupPlan(FriendsLook.PLAIN, Approved, others = 3, live = false)
        assertEquals(BlockCorners(topStart = false, topEnd = true, bottomStart = false, bottomEnd = true), quiet.slotCorners(0, 2))
    }

    @Test
    fun smallWidgetsKeepTheStripAndTheList() {
        assertFalse(isGroupSize(DpSize(374.dp, 96.dp)))
        assertFalse(isGroupSize(DpSize(250.dp, 198.dp)))
        assertTrue(isGroupSize(Approved))
    }

    @Test
    fun theLargeFriendIsTheTappedOneWhileTheyAreInTheRoom() {
        val others = model.widgetRooms(now).first { it.id == Cast.friends }.others
        assertEquals(Cast.jonas, featured(others, Cast.jonas.key())?.account)
        assertEquals(others.first(), featured(others, Cast.mira.key()))
        assertEquals(others.first(), featured(others, null))
        assertNull(featured(emptyList(), null))
    }

    @Test
    fun anUnknownLookIsTheColorOne() {
        assertEquals(FriendsLook.COLOR, friendsLook(null))
        assertEquals(FriendsLook.COLOR, friendsLook("GLASS"))
        assertEquals(FriendsLook.PLAIN, friendsLook(FriendsLook.PLAIN.name))
    }

    @Test
    fun theChargeIsThePhonesAndNeverAnOldReading() {
        val laptop = battery(1, DeviceKind.DEVICE_KIND_LAPTOP, 0.9f)
        val phone = battery(2, DeviceKind.DEVICE_KIND_PHONE, 0.425f)
        val oldPhone = battery(3, DeviceKind.DEVICE_KIND_PHONE, 0.1f, stale = true)
        assertEquals(WidgetCharge(43, false, DeviceKind.DEVICE_KIND_PHONE), listOf(laptop, phone).phoneFirstCharge())
        assertEquals(WidgetCharge(90, false, DeviceKind.DEVICE_KIND_LAPTOP), listOf(oldPhone, laptop).phoneFirstCharge())
        assertNull(listOf(oldPhone).phoneFirstCharge())
    }
}
