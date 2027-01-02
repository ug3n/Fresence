package app.fresence.client.tiles.records

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.awaitWhere
import app.fresence.client.delivery.Network
import app.fresence.client.identity.accountGroupId
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.PendingKind
import app.fresence.model.RoomId
import app.fresence.model.roomRecords
import app.fresence.protocol.TILE_FRIEND_RECORDS_PER_DAY
import fresence.content.v1.Card
import fresence.content.v1.FieldValue
import fresence.content.v1.Incognito
import fresence.content.v1.TileRecord
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.datetime.TimeZone
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toKotlinInstant

private const val WATER = "water"
private val zone = TimeZone.of("Europe/Berlin")
private val OWNERS_WRITE_ALONE = 1.hours

private fun ml(amount: Int) = mapOf("ml" to FieldValue(number = amount.toDouble()))

private val List<TileRecord>.amounts: List<Int> get() = map { checkNotNull(it.fields["ml"]?.number).toInt() }.sorted()

private val TestDevice.book: TileRecordBook get() = core.tileRecords

private suspend fun TestDevice.drink(amount: Int) = book.add(WATER, core.serverClock.now(), zone, ml(amount))

private suspend fun TestDevice.awaitAmounts(vararg amounts: Int): List<TileRecord> =
    book.records(WATER).awaitWhere(60.seconds, "$name holds ${amounts.toList()}", { it.amounts.toString() }) { it.amounts == amounts.toList() }

private suspend fun TestDevice.awaitSent() = awaitModel(60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }

private suspend fun TestDevice.awaitRecordObjectsOf(devices: Set<DeviceId>) {
    val group = accountGroupId(checkNotNull(model.value.me).account).toByteString()
    val store = core.contentStore
    store.changed.onSubscription { emit(group) }
        .map { store.all(group).mapNotNull { written -> written.content.tile_records?.device }.toSet() }
        .awaitWhere(60.seconds, "$name holds record objects of ${devices.size} devices", { it.toString() }) { held ->
            held == devices.map { it.bytes }.toSet()
        }
}

private suspend fun TestDevice.me() = checkNotNull(awaitModel { it.me != null }.me)

private suspend fun TestDevice.group(): ByteString = accountGroupId(me().account).toByteString()

private suspend fun TestDevice.awaitRecordObjects(count: Int) {
    val group = group()
    val store = core.contentStore
    store.changed.onSubscription { emit(group) }
        .map { store.all(group).count { written -> written.content.tile_records != null } }
        .awaitWhere(60.seconds, "$name holds $count record objects", { it.toString() }) { it == count }
}

private suspend fun TestDevice.rename(name: String) = editAccount(null) { it.copy(main_card = (it.main_card ?: Card()).copy(name = name)) }

private fun NextHarness.back(vararg devices: TestDevice) {
    setOffline(false)
    devices.forEach { it.core.setNetwork(Network(available = true, metered = false)) }
}

class TileRecordScenarioTest {
    @After
    fun online() = harness.setOffline(false)

    @Test
    fun glassesDrunkOfflineOnTwoDevicesAreAllThereWhenTheyMeet() = scenario {
        val (phone, tablet) = pair()
        phone.drink(100)
        tablet.awaitAmounts(100)

        harness.setOffline(true)
        phone.drink(200)
        phone.drink(300)
        tablet.drink(400)
        assertEquals(listOf(100, 200, 300), phone.book.now(WATER).amounts)
        assertTrue(phone.model.value.pending.any { it.kind == PendingKind.Account })

        harness.back(phone, tablet)
        assertEquals(phone.awaitAmounts(100, 200, 300, 400), tablet.awaitAmounts(100, 200, 300, 400))
    }

    @Test
    fun aGlassAddedBeforeAKillIsSentAfterTheRestartWithTheOnesBeforeIt() = scenario {
        val (phone, tablet) = pair()
        phone.drink(100)
        harness.setOffline(true)
        phone.drink(200)
        phone.kill()

        val reopened = harness.device("phone", home = phone.home)
        reopened.awaitAmounts(100, 200)
        reopened.drink(300)

        harness.back(reopened, tablet)
        tablet.awaitAmounts(100, 200, 300)
    }

    @Test
    fun aWrongGlassOfYesterdayIsCorrectedAndDeletedFromTheOtherDevice() = scenario {
        val (phone, tablet) = pair()
        val yesterday = phone.core.serverClock.now() - 1.days
        phone.book.add(WATER, yesterday, zone, ml(500) + ("note" to FieldValue(text = "bottle")))
        val wrong = tablet.awaitAmounts(500).single()

        assertNull(tablet.book.edit(WATER, wrong.id, yesterday - 1.hours, zone, ml(250)))
        val right = phone.awaitAmounts(250).single()
        assertEquals(wrong.id, right.id)
        assertEquals("bottle", right.fields["note"]?.text)
        assertEquals((yesterday - 1.hours).toEpochMilliseconds(), right.at?.toKotlinInstant()?.toEpochMilliseconds())

        assertNull(phone.book.delete(WATER, wrong.id, zone))
        tablet.awaitAmounts()
        assertEquals(RecordRefusal.GONE, tablet.book.edit(WATER, wrong.id, yesterday, zone, ml(300)))
        assertNull(tablet.book.delete(WATER, wrong.id, zone))
    }

    @Test
    fun aNewPhoneGetsTheRecordsOfTheLostOneFromTheTablet() = scenario {
        val (phone, tablet) = pair()
        phone.drink(100)
        phone.drink(200)
        tablet.awaitAmounts(100, 200)
        tablet.drink(300)
        tablet.identity.revoke(checkNotNull(phone.model.value.me).device)
        phone.stop()
        tablet.awaitRecordObjectsOf(setOf(checkNotNull(tablet.model.value.me).device))

        val next = harness.device("next")
        next.joinAccountOf(tablet)

        next.awaitAmounts(100, 200, 300)
        next.drink(400)
        tablet.awaitAmounts(100, 200, 300, 400)
    }

    @Test
    fun aFriendsActFoldedByTwoDevicesIsOneRecordOfItsRoomAndStaysDeleted() = scenario {
        val (phone, tablet) = pair()
        val home = RoomId("home".encodeUtf8())
        val zed = AccountId("zed".encodeUtf8())
        val act = FriendAdd(home, zed, DeviceId("zeds phone".encodeUtf8()), round = 1, n = 1)
        val at = phone.core.serverClock.now()

        harness.setOffline(true)
        phone.book.fold(WATER, act, at, zone, ml(100))
        tablet.book.fold(WATER, act, at, zone, ml(100))
        harness.back(phone, tablet)
        listOf(phone, tablet).forEach { it.awaitSent() }

        val one = phone.awaitAmounts(100).single()
        assertEquals(zed.bytes, one.by_)
        assertEquals(listOf(one), roomRecords(listOf(one), home.bytes))
        assertEquals(emptyList(), roomRecords(listOf(one), "work".encodeUtf8()))

        phone.book.delete(WATER, one.id, zone)
        tablet.awaitAmounts()
        assertNull(tablet.book.fold(WATER, act, at, zone, ml(100)))
        assertEquals(emptyList(), tablet.book.now(WATER))
    }

    @Test
    fun aFriendFillsTheirDayAndTheOwnerCanStillAdd() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val at = phone.core.serverClock.now()
        suspend fun touch(n: Int): RecordRefusal? {
            val act = FriendAdd(RoomId("home".encodeUtf8()), AccountId("zed".encodeUtf8()), DeviceId("d".encodeUtf8()), round = 1, n = n.toLong())
            return phone.book.fold(WATER, act, at, zone, ml(1))
        }
        harness.setOffline(true)

        repeat(TILE_FRIEND_RECORDS_PER_DAY) { assertNull(touch(it)) }

        assertEquals(RecordRefusal.FRIEND_FULL, touch(TILE_FRIEND_RECORDS_PER_DAY))
        assertNull(phone.drink(250))
        assertEquals(TILE_FRIEND_RECORDS_PER_DAY + 1, phone.book.now(WATER).size)
    }

    @Test
    fun aNewDeviceGetsTheRecordsOfADeviceThatIsOffFromASibling() = scenario {
        val (phone, tablet) = pair()
        phone.drink(100)
        tablet.awaitAmounts(100)
        phone.stop()

        val next = harness.device("next")
        next.joinAccountOf(tablet)

        next.awaitAmounts(100)
    }

    @Test
    fun aTabletOffFor100DaysBringsWhatItChangedAndGetsWhatItMissed() = scenario {
        val (phone, tablet) = pair()
        phone.drink(100)
        phone.drink(200)
        val (kept, wrong) = tablet.awaitAmounts(100, 200).sortedBy { it.fields["ml"]?.number }
        harness.setOffline(true)
        assertNull(tablet.book.edit(WATER, wrong.id, tablet.core.serverClock.now(), zone, ml(250)))
        tablet.drink(300)
        tablet.stop()

        harness.back(phone)
        assertNull(phone.book.delete(WATER, kept.id, zone))
        phone.drink(400)
        phone.rename("Anna")
        phone.awaitSent()
        harness.expireLog(phone.group().toByteArray(), keepLast = 1)
        val back = harness.device("tablet again", home = tablet.home)
        back.identity.connect()
        back.core.rooms.refresh()
        assertNotNull(back.identity.crypto.broken(back.group().toByteArray()), "what the tablet missed expired before it read it")
        phone.reconnectDevice(back.me().device)

        assertEquals(phone.awaitAmounts(250, 300, 400), back.awaitAmounts(250, 300, 400))
    }

    @Test
    fun aDeviceAddedInTheSecondYearLeavesRoomForACardEditAndIncognito() = scenario {
        val (phone, tablet) = pair(phoneWait = OWNERS_WRITE_ALONE, tabletWait = OWNERS_WRITE_ALONE)
        val laptop = harness.device("laptop", recordCopyWait = OWNERS_WRITE_ALONE)
        laptop.joinAccountOf(phone)
        val devices = listOf(phone, tablet, laptop)
        val objectsADevice = 12 * (1 + 12)
        val at = phone.core.serverClock.now()
        for (device in devices) {
            repeat(objectsADevice) { assertNull(device.book.add("${device.name} $it", at, zone, ml(1))) }
        }
        devices.forEach { it.awaitRecordObjects(devices.size * objectsADevice) }

        val next = harness.device("next", recordCopyWait = OWNERS_WRITE_ALONE)
        next.joinAccountOf(tablet)
        next.awaitRecordObjects(devices.size * objectsADevice)
        next.rename("Anna")
        next.editAccount(null) { it.copy(incognito = Incognito()) }

        phone.awaitModel("the card and incognito of the added device", 60.seconds) {
            it.me?.content?.main_card?.name == "Anna" && it.me?.content?.incognito != null
        }
    }

    @Test
    fun aSiblingRepeatsItsOwnRecordsAtOnceAndWaitsWithThoseOfAnotherDevice() = scenario {
        val (phone, tablet) = pair(tabletWait = 1.hours)
        phone.drink(100)
        tablet.awaitAmounts(100)
        tablet.drink(300)
        tablet.awaitSent()
        phone.stop()

        val next = harness.device("next")
        next.joinAccountOf(tablet)

        next.awaitAmounts(300)
        tablet.drink(50)
        next.awaitAmounts(50, 300)
    }

    private suspend fun pair(tabletWait: Duration = 100.milliseconds, phoneWait: Duration = 100.milliseconds): Pair<TestDevice, TestDevice> {
        val phone = harness.device("phone", recordCopyWait = phoneWait).also { it.createAccount("Ann") }
        val tablet = harness.device("tablet", recordCopyWait = tabletWait)
        tablet.joinAccountOf(phone)
        tablet.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Ann" }
        return phone to tablet
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
