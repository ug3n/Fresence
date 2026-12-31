package app.fresence.client.delivery

import app.fresence.client.TestEpoch
import app.fresence.client.crypto.wireOf
import app.fresence.client.identity.AccountWrite
import app.fresence.client.identity.LoggedObject
import app.fresence.client.identity.OwnWrite
import app.fresence.client.identity.madeOver
import app.fresence.client.identity.newestByKey
import app.fresence.model.ClientError
import fresence.content.v1.AccountEntry
import fresence.content.v1.Content
import fresence.content.v1.PrivateContent
import fresence.content.v1.RepeatsDone
import fresence.content.v1.TileSetup
import fresence.content.v1.TileZone
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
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

private const val SETUP_KEY = "account/tile_setups/water"

private val removedSetup = Content(account = AccountEntry(name = "tile_setups", key = "water"))

private fun setup(dayStarts: Int) = Content(
    account = AccountEntry(
        name = "tile_setups",
        key = "water",
        private_content = PrivateContent(tile_setups = mapOf("water" to TileSetup(day_starts = dayStarts))),
    ),
)

private fun edit(content: Content, logged: LoggedObject?) =
    madeOver(SETUP_KEY, checkNotNull(content.account), listOfNotNull(logged).associateBy { it.key }, waiting = null)

private suspend fun Rig.queueOffline(write: AccountWrite) {
    accountGroup = true
    catchUps = {}
    sendFailure[0] = ClientError.Offline
    writer().writeAll(group, listOf(write))
    sendFailure[0] = null
}

@OptIn(ExperimentalCoroutinesApi::class)
class AccountFoldTest {
    @Test
    fun aQueuedEditOfATileSettingIsDroppedForARemovalItNeverSaw() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.queueOffline(edit(setup(1), LoggedObject(SETUP_KEY, seq = 1, setup(0))))
        val tried = rig.requests.size
        rig.read(2, removedSetup)

        val loop = launch { rig.writer().run() }
        advanceUntilIdle()

        assertEquals(tried, rig.requests.size)
        assertEquals(emptyList(), rig.outbox.state.value.writes)
        loop.cancel()
    }

    @Test
    fun aQueuedWordOfAnEarlierAddIsDroppedForALaterOne() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.queueOffline(AccountWrite(addedAt(10)))
        val tried = rig.requests.size
        rig.read(2, addedAt(40))

        val loop = launch { rig.writer().run() }
        advanceUntilIdle()

        assertEquals(tried, rig.requests.size)
        assertEquals(emptyList(), rig.outbox.state.value.writes)
        loop.cancel()
    }

    @Test
    fun aRemovalByAnyOfThreeOfflineDevicesStandsWhateverTheOrderTheyReturnIn() {
        repeat(300) { seed ->
            val random = Random(seed)
            val base = LoggedObject(SETUP_KEY, seq = 1, setup(0))
            val made = List(3) { device -> if (random.nextInt(3) == 0) removedSetup else setup(device + 1) }
            val log = made.map { edit(it, base) }.shuffled(random).fold(listOf(base)) { log, write ->
                val sent = write.over(log.newestByKey()[SETUP_KEY]) ?: return@fold log
                log + LoggedObject(SETUP_KEY, log.last().seq + 1, sent.content)
            }

            val stands = checkNotNull(log.newestByKey()[SETUP_KEY]).content
            if (removedSetup in made) assertEquals(removedSetup, stands, "seed $seed") else assertTrue(stands in made, "seed $seed")
        }
    }

    @Test
    fun aTileMadeAgainOverARemovalStaysWhenASiblingRepeatsThatRemoval() {
        val again = edit(setup(1), LoggedObject(SETUP_KEY, seq = 5, removedSetup))

        assertEquals(again, again.over(LoggedObject(SETUP_KEY, seq = 9, removedSetup, valueSeq = 5)))
        assertNull(again.over(LoggedObject(SETUP_KEY, seq = 9, removedSetup)))
    }

    @Test
    fun repeatsOfTileObjectsForAnAddedDeviceShareTheReadsOfTheLog() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        val settings = List(6) { tile ->
            val setups = PrivateContent(tile_setups = mapOf("t$tile" to TileSetup(day_starts = 1)))
            Content(account = AccountEntry(name = "tile_setups", key = "t$tile", private_content = setups))
        }
        settings.forEachIndexed { i, setup -> rig.read(i + 1L, setup) }
        var reads = 0
        rig.catchUps = { reads++ }
        val writer = rig.writer()
        for (logged in rig.content.all(rig.group.toByteString())) writer.repeat(logged)

        val loop = launch { writer.run() }
        advanceUntilIdle()

        assertEquals(settings.size, rig.requests.size)
        assertEquals(2, reads)
        loop.cancel()
    }

    @Test
    fun aRemovalStandsWhenTheEditWasMadeOverALateRepeatOfTheObject() {
        val edit = edit(setup(1), LoggedObject(SETUP_KEY, seq = 9, setup(0), valueSeq = 5))

        assertNull(edit.over(LoggedObject(SETUP_KEY, seq = 12, removedSetup, valueSeq = 7)))
    }

    @Test
    fun anEditMadeOverTheOwnRemovalOnItsWayStays() {
        val again = edit(setup(1), LoggedObject(SETUP_KEY, seq = 5, setup(0)))

        assertEquals(again, again.over(LoggedObject(SETUP_KEY, seq = 8, removedSetup, OwnWrite(8, removedSetup))))
    }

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
