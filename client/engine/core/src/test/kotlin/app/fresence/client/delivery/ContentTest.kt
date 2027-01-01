package app.fresence.client.delivery

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.rooms.InvitePolicy
import app.fresence.client.rooms.LogEvent
import app.fresence.client.rooms.PolicyMember
import app.fresence.client.rooms.Role
import app.fresence.client.rooms.RoomPolicy
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.client.tempDir
import app.fresence.mls.Changes
import app.fresence.mls.Leaf
import app.fresence.mls.Processed
import app.fresence.mls.Record
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import fresence.content.v1.AccountContent
import fresence.content.v1.AccountEntry
import fresence.content.v1.Answer
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Note
import fresence.content.v1.Sticker
import fresence.content.v1.TileDrawing
import fresence.content.v1.TileRenewal
import fresence.content.v1.TileTouches
import fresence.content.v1.TileView
import fresence.content.v1.TileWithdrawal
import fresence.content.v1.Tombstone
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

private val T0 = kotlin.time.Instant.fromEpochMilliseconds(1_700_000_000_000)
private val key = aesKey()
private val group = ByteArray(32) { 1 }
private val alice = ByteArray(32) { 2 }
private val aliceDevice = ByteArray(32) { 3 }
private val bob = ByteArray(32) { 4 }

private fun store(dir: File = tempDir()): MlsStore {
    val cipher = AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }
    return MlsStore(File(dir, "mls.db"), cipher, RecordingLogger())
}

private fun leaf(account: ByteArray, device: ByteArray) = Leaf(index = 1u, account = account, key = device)

private fun applied(seq: Long, from: Leaf, content: Content) = LogEvent(seq, T0, Processed.Application(from, content.encode()))

private fun ContentIntake.take(store: MlsStore, events: List<LogEvent>) {
    for (event in events) store.writeRows(rows(group, event))
}

private fun card(name: String) = Content(card = Card(name = name))

private fun rowBefore767(author: ByteArray, content: ByteString, vararg longs: Long): RowWrite {
    val id = Buffer().write(group).writeUtf8("/${author.toByteString().hex()}//card").readByteString()
    return RowWrite("content", id, Buffer().apply { longs.forEach(::writeLong) }.write(content).readByteString())
}

private class CountingDriver : SQLiteDriver {
    private val real = BundledSQLiteDriver()
    var opened = 0
        private set
    var valuesRead = 0
        private set
    var refuseCommits = false
    var afterNextClose: (() -> Unit)? = null

    override fun open(fileName: String): SQLiteConnection {
        opened++
        val connection = real.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement {
                if (refuseCommits && sql == "COMMIT") throw SQLiteException("disk full")
                val statement = connection.prepare(sql)
                if (!sql.startsWith("SELECT id, v FROM rows")) return statement
                return object : SQLiteStatement by statement {
                    override fun getBlob(index: Int): ByteArray = statement.getBlob(index).also { if (index == 1) valuesRead++ }
                }
            }

            override fun close() {
                connection.close()
                afterNextClose?.also { afterNextClose = null }?.invoke()
            }
        }
    }
}

private val me = AccountId(alice.toByteString())
private val myDevice = DeviceId(aliceDevice.toByteString())
private val room = group.toByteString()
private val otherRoom = ByteArray(32) { 9 }.toByteString()

private fun view(tile: String) = Content(tile_view = TileView(tile = tile))

private fun ContentStore.putView(tile: String, seq: Long = 1, into: ByteString = room) = put(into, me, myDevice, tileViewKey(tile), seq, T0, view(tile))

private fun ContentStore.viewsIn(into: ByteString = room): Set<String> = tiles(into).mapNotNull { it.content.tile_view?.tile }.toSet()

class ContentTest {
    private val log = RecordingLogger()

    @Test
    fun `a room keeps what each device of the owner drew and withdrew of one tile`() {
        val content = ContentStore(store(), log)
        val withdrawn = Content(tile_withdrawal = TileWithdrawal(tile = "pet", seq = 7))
        val drawn = Content(tile_drawing = TileDrawing(tile = "pet", seq = 8))
        val renewed = Content(tile_renewal = TileRenewal(tile = "pet", seq = 9))
        val devices = listOf(myDevice, DeviceId(bob.toByteString()))
        val written = devices.flatMap { device -> listOf(drawn, renewed, withdrawn).map { device to it } }

        written.forEachIndexed { at, (device, next) -> content.put(room, me, device, checkNotNull(objectKey(next)), at + 1L, T0, next) }

        assertEquals(written.toSet(), content.tiles(room).map { it.device to it.content }.toSet())
        assertEquals(withdrawn, listOf(drawn, renewed, withdrawn).minBy(::repeatRank))
    }

    private fun counted(driver: CountingDriver): MlsStore {
        val cipher = AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }
        return MlsStore(File(tempDir(), "mls.db"), cipher, log, driver = driver)
    }

    @Test
    fun `a second read of the tiles of a room opens nothing`() {
        val driver = CountingDriver()
        val content = ContentStore(counted(driver), log)
        content.putView("pet")
        content.put(room, me, myDevice, touchesKey(me, "pet"), 2, T0, Content(tile_touches = TileTouches(owner = me.bytes, tile = "pet")))
        content.tiles(room)
        val opened = driver.opened

        assertEquals(setOf("pet"), content.viewsIn())
        assertEquals(setOf(touchesKey(me, "pet")), content.touchesKeys(room))
        assertEquals(opened, driver.opened)
    }

    @Test
    fun `a write to a room reads only the written row again`() {
        val driver = CountingDriver()
        val content = ContentStore(counted(driver), log)
        repeat(5) { content.putView("tile $it", seq = it + 1L) }
        content.putView("dog", seq = 6, into = otherRoom)
        assertEquals(5, content.all(room).size)
        assertEquals(1, content.all(otherRoom).size)
        val read = driver.valuesRead

        content.put(room, me, myDevice, "card", 7, T0, card("new"))

        assertEquals(6, content.all(room).size)
        assertEquals(1, content.all(otherRoom).size)
        assertEquals(read + 1, driver.valuesRead)
        assertSame(content.all(room), content.all(room))
    }

    @Test
    fun `a write that failed leaves the room as it was`() {
        val driver = CountingDriver()
        val content = ContentStore(counted(driver), log)
        content.putView("pet")
        assertEquals(setOf("pet"), content.viewsIn())
        driver.refuseCommits = true

        assertFails { content.putView("cat", seq = 2) }

        driver.refuseCommits = false
        assertEquals(setOf("pet"), content.viewsIn())
        assertEquals(1, content.all(room).size)
    }

    @Test
    fun `a tile staged with the log position is seen at once`() {
        val held = store()
        val content = ContentStore(held, log)
        assertEquals(emptySet(), content.viewsIn())
        val row = assertNotNull(content.stage(room, me, myDevice, tileViewKey("pet"), 1, T0, view("pet")))

        held.apply(Changes(listOf(Record("k".encodeToByteArray(), "v".encodeToByteArray())), emptyList()), listOf(row))

        assertEquals(setOf("pet"), content.viewsIn())
    }

    @Test
    fun `the last own card stays beside a later one of another own device and a repeat of it`() {
        val held = store()
        val content = ContentStore(held, log)
        fun main(name: String) = Content(account = AccountEntry(name = "main_card", content = AccountContent(main_card = Card(name = name))))
        fun read(seq: Long, written: Content, sentHere: Boolean) =
            held.writeRows(listOfNotNull(content.stage(room, me, myDevice, "account/main_card", seq, T0, written, sentHere)))
        fun own() = content.all(room).single().own?.let { it.seq to it.content }

        read(1, main("Ann"), sentHere = false)
        assertNull(own())
        read(2, main("Anna"), sentHere = true)
        assertEquals(2L to main("Anna"), own())
        read(3, main("Annie"), sentHere = false)
        read(4, main("Annie").copy(repeats_seq = 3), sentHere = true)

        assertEquals(2L to main("Anna"), own())
        assertEquals(main("Annie"), content.all(room).single().content)
    }

    @Test
    fun `a tile written between the read of the rows and the keeping of the list is not lost`() {
        val driver = CountingDriver()
        val content = ContentStore(counted(driver), log)
        content.putView("pet")
        driver.afterNextClose = { content.putView("cat", seq = 2) }

        assertEquals(setOf("pet"), content.viewsIn())
        assertEquals(setOf("pet", "cat"), content.viewsIn())
    }

    @Test
    fun `removed rows and a forgotten room leave the tile list`() {
        val held = store()
        val content = ContentStore(held, log)
        content.putView("pet")
        content.putView("cat", seq = 2)
        content.putView("dog", seq = 3, into = otherRoom)
        assertEquals(setOf("pet", "cat"), content.viewsIn())
        assertEquals(setOf("dog"), content.viewsIn(otherRoom))

        held.removeRows("object", held.rows("object", room).keys.filter { it.utf8().endsWith("/pet") })
        assertEquals(setOf("cat"), content.viewsIn())

        content.forget(room)
        assertEquals(emptySet(), content.viewsIn())
        assertEquals(setOf("dog"), content.viewsIn(otherRoom))
    }

    @Test
    fun `a write that is no tile of the room keeps its tile list`() {
        val driver = CountingDriver()
        val content = ContentStore(counted(driver), log)
        content.putView("pet")
        content.tiles(room)
        content.put(room, me, myDevice, "card", 2, T0, card("new"))
        content.put(room, me, myDevice, "section", 3, T0, Content(card = Card()))
        content.putView("dog", seq = 4, into = otherRoom)
        val opened = driver.opened

        assertEquals(setOf("pet"), content.viewsIn())
        assertEquals(opened, driver.opened)
    }

    private fun intake(store: MlsStore, valid: (Leaf) -> Boolean = { true }) =
        ContentIntake(log, store = ContentStore(store, log), valid = valid, isAccountGroup = { false })

    @Test
    fun `a rewrite of an object keeps the log position and time of its first write`() = runTest {
        val content = ContentStore(store(), log)
        val me = AccountId(alice.toByteString())
        val device = DeviceId(aliceDevice.toByteString())
        content.put(group.toByteString(), me, device, "card", 5, T0, card("first"))
        content.put(group.toByteString(), me, device, "card", 9, T0 + kotlin.time.Duration.parse("1h"), card("rewritten"))

        val written = content.all(group.toByteString()).single()

        assertEquals(9, written.seq)
        assertEquals(5, written.firstSeq)
        assertEquals(T0, written.firstReceivedAt)
    }

    @Test
    fun `an update over rooms stored in an older row format opens them and skips a row it cannot read`() {
        val held = store()
        val first = T0 - 1.hours
        val at = T0.toEpochMilliseconds()
        held.writeRows(
            listOf(
                rowBefore767(alice, card("two numbers").encodeByteString(), 9, at),
                rowBefore767(bob, card("four numbers").encodeByteString(), 9, at, 5, first.toEpochMilliseconds()),
                rowBefore767(aliceDevice, ByteString.of(0x0b), 9, at),
            ),
        )

        val opened = ContentStore(held, log).all(group.toByteString()).associateBy { it.content.card?.name }

        assertEquals(listOf("warn:content_row_unreadable"), log.events)
        assertEquals(setOf("two numbers", "four numbers"), opened.keys)
        assertEquals(listOf(9L to 9L, 9L to 5L), opened.values.map { it.seq to it.firstSeq }.sortedByDescending { it.second })
        assertEquals(first, opened.getValue("four numbers").firstReceivedAt)
        assertEquals(T0, opened.getValue("two numbers").firstReceivedAt)
    }

    @Test
    fun `a stored row without content is skipped, the rooms still open`() {
        val held = store()
        held.writeRows(listOf(RowWrite("object", rowBefore767(bob, ByteString.EMPTY).id, ByteString.EMPTY)))

        assertTrue(ContentStore(held, log).all(group.toByteString()).isEmpty())
        assertEquals(listOf("warn:content_row_unreadable"), log.events)
    }

    @Test
    fun `the later log entry of one object wins whatever the arrival order of the rows`() = runTest {
        val content = ContentStore(store(), log)
        val me = AccountId(alice.toByteString())
        val device = DeviceId(aliceDevice.toByteString())
        content.put(group.toByteString(), me, device, "card", 7, T0, card("later"))
        assertFalse(content.put(group.toByteString(), me, device, "card", 5, T0, card("earlier")))
        assertEquals("later", content.all(group.toByteString()).single().content.card?.name)
    }

    @Test
    fun `a deletion marker is a write and an older write does not bring the object back`() {
        val content = ContentStore(store(), log)
        val me = AccountId(alice.toByteString())
        val device = DeviceId(aliceDevice.toByteString())
        val note = Note(target = bob.toByteString(), sticker = Sticker(id = ByteString.of(9)))
        content.put(group.toByteString(), me, device, "note/09", 2, T0, Content(note = note))
        content.put(group.toByteString(), me, device, "note/09", 3, T0, Content(tombstone = Tombstone(removed = Content(note = note))))
        content.put(group.toByteString(), me, device, "note/09", 2, T0, Content(note = note))
        assertNotNull(content.all(group.toByteString()).single().content.tombstone)
    }

    @Test
    fun `a message of a revoked device is dropped`() = runTest {
        val held = store()
        val revoked = leaf(alice, aliceDevice)
        intake(held) { it.key.contentEquals(aliceDevice).not() }.take(held, listOf(applied(1, revoked, card("from the revoked key"))))
        assertTrue(ContentStore(held, log).all(group.toByteString()).isEmpty())
    }

    @Test
    fun `account data in a room group is dropped`() = runTest {
        val held = store()
        intake(held).take(held, listOf(applied(1, leaf(alice, aliceDevice), Content(account = fresence.content.v1.AccountEntry(name = "main_card")))))
        assertTrue(ContentStore(held, log).all(group.toByteString()).isEmpty())
    }

    @Test
    fun `replay of 30 epochs keeps the last write per object`() = runTest {
        val held = store()
        val alices = (1L..30L).map { applied(it, leaf(alice, aliceDevice), card("card $it")) }
        val bobs = (1L..30L).map { applied(100 + it, leaf(bob, aliceDevice), card("bob $it")) }
        val events = alices + bobs
        intake(held).take(held, events)
        val kept = ContentStore(held, log).all(group.toByteString()).associate { it.author.bytes.hex() to it.content.card?.name }
        assertEquals(mapOf(alice.toByteString().hex() to "card 30", bob.toByteString().hex() to "bob 30"), kept)
    }

    @Test
    fun `a sticker from before a rejoin is hidden`() {
        val note = Note(target = bob.toByteString(), target_since_epoch = 3L)
        val policy = RoomPolicy("room", listOf(PolicyMember(bob.toByteString(), Role.MEMBER, sinceEpoch = 3)), InvitePolicy.ADMINS, emptyList())
        assertTrue(note.stands(policy))
        val rejoined = policy.copy(members = listOf(PolicyMember(bob.toByteString(), Role.MEMBER, sinceEpoch = 9)))
        assertFalse(note.stands(rejoined))
    }

    @Test
    fun `an answer stands while the author of its note is a member, and its deletion always does`() {
        val answer = Content(answer = Answer(author = bob.toByteString(), sticker = ByteString.of(1)))
        val policy = RoomPolicy("room", listOf(PolicyMember(bob.toByteString(), Role.MEMBER, sinceEpoch = 3)), InvitePolicy.ADMINS, emptyList())
        val without = policy.copy(members = emptyList())
        assertEquals(listOf(true, false), listOf(policy, without).map(answer::stands))
        assertTrue(Content(tombstone = Tombstone(removed = answer)).stands(without))
    }

    @Test
    fun `an answer goes with the member who wrote it and its deletion names the same object`() {
        val answer = Content(answer = Answer(author = bob.toByteString(), sticker = ByteString.of(1)))
        val key = checkNotNull(objectKey(answer))
        assertEquals("answer/${bob.toByteString().hex()}/01", key)
        assertEquals(key, objectKey(Content(tombstone = Tombstone(removed = answer))))

        val mls = store()
        val content = ContentStore(mls, RecordingLogger())
        content.put(room, me, myDevice, key, 1, T0, answer)
        mls.writeRows(content.stageDropsOfLeft(room, setOf(bob.toByteString())))
        assertEquals(emptyList(), content.all(room))
    }
}
