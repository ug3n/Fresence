package app.fresence.widget

import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.ui.platform.HomeTileView
import app.fresence.ui.platform.homeTile
import app.fresence.ui.settings.WidgetTargets
import app.fresence.ui.settings.WidgetsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun agentOf(model: AppModel): Agent = Proxy.newProxyInstance(Agent::class.java.classLoader, arrayOf(Agent::class.java)) { _, method, _ ->
    if (method.name == "getModel") MutableStateFlow(model) else error("a pinned widget does not call Agent.${method.name}")
} as Agent

class PinnedWidgetTest {
    @AfterTest
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private fun TestScope.offered(model: AppModel = app.fresence.widget.model): WidgetTargets {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        return WidgetsState(agentOf(model), FixedClock).also { runCurrent() }.targets
    }

    @Test
    fun everyRoomOfferedForPinningResolvesToItsOwnRoom() = runTest {
        val rooms = offered().rooms

        assertEquals(setOf(Cast.friends.bytes.hex(), Cast.weekend.bytes.hex()), rooms.map { it.id }.toSet())
        for (room in rooms) {
            assertEquals(room.id, model.friendsView(room.id, now).room?.id?.bytes?.hex(), room.title)
            assertNotNull(model.photoView(room.id, now), room.title)
        }
    }

    @Test
    fun theRoomPinnedLastIsNotReplacedByTheFirstOne() = runTest {
        val last = offered().rooms.first { it.id == Cast.weekend.bytes.hex() }

        assertEquals(Cast.weekend, model.friendsView(last.id, now).room?.id)
    }

    @Test
    fun everyFriendOfferedForPinningResolvesToThatFriend() = runTest {
        val friends = offered().friends

        assertTrue(Cast.theo.bytes.hex() in friends.map { it.id })
        for (friend in friends) {
            val view = assertIs<FriendView.Shown>(model.friendView(friend.id, now), friend.name)
            assertEquals(friend.id, view.member.account.bytes.hex())
        }
    }

    @Test
    fun everyTileOfferedForPinningResolvesToThatTile() = runTest {
        val model = model.withOwnTile(waterScene()).withFriendTile(waterScene())
        val tiles = offered(model).tiles

        assertEquals(listOf(OwnWater, TheosWater), tiles.map { it.key })
        for (tile in tiles) assertEquals(tile, assertIs<HomeTileView.Shown>(model.homeTile(tile.key, now)).tile)
    }

    @Test
    fun aWidgetLeftOverFromTheOldIdsShowsNothingInsteadOfAnotherRoomOrFriend() {
        val oldRoomKey = Cast.friends.bytes.base64Url()
        val oldFriendKey = Cast.theo.bytes.base64Url()

        assertNull(model.friendsView(oldRoomKey, now).room)
        assertNull(model.photoView(oldRoomKey, now))
        assertEquals(FriendView.Gone, model.friendView(oldFriendKey, now))
    }
}
