package app.fresence.client.delivery

import app.fresence.client.TestEpoch
import app.fresence.client.crypto.wireOf
import app.fresence.client.identity.AccountWrite
import app.fresence.client.identity.LoggedObject
import app.fresence.client.identity.newestByKey
import app.fresence.model.ClientError
import fresence.content.v1.AccountEntry
import fresence.content.v1.Content
import fresence.content.v1.PrivateContent
import fresence.content.v1.RepeatsDone
import fresence.content.v1.TileZone
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days

private const val ZONE_KEY = "account/tile_zone"
private val tablet = "tablet".encodeUtf8()

private fun zone(name: String, usedOnDay: Int) = Content(
    account = AccountEntry(
        name = "tile_zone",
        private_content = PrivateContent(tile_zone = TileZone(zone = name, used_at = wireOf(TestEpoch + usedOnDay.days))),
    ),
)

private fun addedAt(seq: Long) = Content(repeats_done = RepeatsDone(device = tablet, added_seq = seq))

private fun Rig.held() = content.all(group.toByteString()).map { it.key to it.content }

@OptIn(ExperimentalCoroutinesApi::class)
class AccountFoldTest {
    @Test
    fun theZoneOfTheLaterUseStandsOverALaterLogEntry() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true

        rig.read(1, zone("Europe/Paris", 2))
        rig.read(2, zone("Asia/Tokyo", 1))
        assertEquals(listOf(ZONE_KEY to zone("Europe/Paris", 2)), rig.held())

        rig.read(3, zone("Africa/Cairo", 3))
        assertEquals(listOf(ZONE_KEY to zone("Africa/Cairo", 3)), rig.held())
    }

    @Test
    fun aQueuedZoneIsDroppedForALaterUsedOneInTheLog() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        rig.catchUps = {}
        rig.sendFailure[0] = ClientError.Offline
        rig.writer().writeAll(rig.group, listOf(AccountWrite(zone("Asia/Tokyo", 1))))
        val tried = rig.requests.size
        rig.sendFailure[0] = null
        rig.read(2, zone("Europe/Paris", 2))

        val loop = launch { rig.writer().run() }
        advanceUntilIdle()

        assertEquals(tried, rig.requests.size)
        assertEquals(emptyList(), rig.outbox.state.value.writes)
        loop.cancel()
    }

    @Test
    fun theNewestOfTwoLoggedZonesIsThatOfTheLaterUse() {
        val used = LoggedObject(ZONE_KEY, seq = 1, zone("Europe/Paris", 2))
        val written = LoggedObject(ZONE_KEY, seq = 2, zone("Asia/Tokyo", 1))

        for (logged in listOf(listOf(used, written), listOf(written, used))) {
            assertEquals(used, logged.newestByKey()[ZONE_KEY])
        }
    }

    @Test
    fun theWordOfTheLastAddStandsForAnAddedDeviceInTheAccountGroupOnly() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.read(1, addedAt(40))
        assertEquals(emptyList(), rig.held())
        rig.accountGroup = true

        rig.read(2, addedAt(40))
        rig.read(3, addedAt(10))

        assertEquals(listOf("repeats-done/${tablet.hex()}" to addedAt(40)), rig.held())
    }
}
