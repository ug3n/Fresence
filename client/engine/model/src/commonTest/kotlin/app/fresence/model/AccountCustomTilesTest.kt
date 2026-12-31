package app.fresence.model

import app.fresence.protocol.TILE_CODE_MAX_PACKED_BYTES
import app.fresence.protocol.TILE_KNOBS_MAX
import app.fresence.protocol.TILE_NAME_MAX_CHARS
import app.fresence.protocol.TILE_NOTE_MAX_CHARS
import app.fresence.protocol.TILE_SOURCE_MAX_BYTES
import com.squareup.wire.Instant
import fresence.content.v1.AccountEntry
import fresence.content.v1.AllowedHost
import fresence.content.v1.CustomTile
import fresence.content.v1.FieldValue
import fresence.content.v1.PrivateContent
import fresence.content.v1.RepeatsDone
import fresence.content.v1.SavedCard
import fresence.content.v1.TileGrants
import fresence.content.v1.TileProgram
import fresence.content.v1.TileSetup
import fresence.content.v1.TileState
import fresence.content.v1.TileVersion
import fresence.content.v1.TileWish
import fresence.content.v1.TileZone
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class AccountCustomTilesTest {
    private val water = CustomTile(name = "Water", code = "a".encodeUtf8(), lines = mapOf("load" to "uptime"))
    private val goal = TileSetup(settings = mapOf("goal" to FieldValue(number = 8.0)), day_starts = 240)
    private val grants = TileGrants(hosts = listOf(AllowedHost(host = "api.example")), friends_act = true)
    private val full = AccountContent(
        custom_tiles = mapOf("water" to water, "sun" to water.copy(name = "Sun")),
        tile_versions = mapOf("water/00000000000000aa" to TileVersion(tile = water, number = 1, put_at = at(5))),
        tile_zone = zone("Asia/Tokyo", used = 5),
        tile_setups = mapOf("water" to goal),
        tile_grants = mapOf("water" to grants),
    )
    private val newerFields = byteArrayOf(0xC8.toByte(), 0x06, 0x09).toByteString()

    private fun at(second: Long) = Instant.ofEpochSecond(1_800_000_000 + second, 0)

    private fun zone(name: String, used: Long, device: Int = 1) = TileZone(zone = name, device = ByteString.of(device.toByte()), used_at = at(used))

    private fun AccountContent.throughTheLog() = assembleEntries(entries.values.map { AccountEntry.ADAPTER.decode(AccountEntry.ADAPTER.encode(it)) })

    @Test
    fun `an edit that puts a custom tile over its size is refused and one another device wrote stays`() {
        fun refusal(after: AccountContent) = tileRefusal(full, after)
        fun placed(tile: CustomTile) = full.copy(custom_tiles = full.custom_tiles + ("new" to tile))
        fun versioned(version: TileVersion) = full.copy(tile_versions = full.tile_versions + ("new/00000000000000aa" to version))
        val heavyCode = water.copy(code = ByteArray(TILE_CODE_MAX_PACKED_BYTES + 1).toByteString())
        val heavySource = water.copy(source = "я".repeat(TILE_SOURCE_MAX_BYTES / 2 + 1))
        val longName = water.copy(name = "n".repeat(TILE_NAME_MAX_CHARS + 1))
        val crowded = TileSetup(knobs = List(TILE_KNOBS_MAX + 1) { "k$it" to FieldValue(on = true) }.toMap())

        for (tile in listOf(heavyCode, heavySource)) {
            assertEquals("tile_code_too_large", refusal(placed(tile)))
            assertEquals("tile_code_too_large", refusal(versioned(TileVersion(tile = tile))))
        }
        assertEquals("tile_too_large", refusal(placed(longName)))
        assertEquals("tile_too_large", refusal(versioned(TileVersion(tile = water, note = "n".repeat(TILE_NOTE_MAX_CHARS + 1)))))
        assertEquals("tile_too_large", refusal(full.copy(tile_setups = mapOf("water" to crowded))))
        assertEquals(null, refusal(placed(water.copy(code = ByteArray(TILE_CODE_MAX_PACKED_BYTES).toByteString()))))
        assertEquals(null, tileRefusal(placed(heavyCode), placed(heavyCode).copy(tile_setups = mapOf("sun" to goal))))
    }

    @Test
    fun `each entry of the custom tile maps is an object of its own and reads back`() {
        val keys = setOf(
            "account/custom_tiles/water",
            "account/custom_tiles/sun",
            "account/tile_versions/water/00000000000000aa",
            "account/tile_zone",
            "account/tile_setups/water",
            "account/tile_grants/water",
        )

        assertEquals(keys, full.entries.keys)
        assertEquals(full, full.throughTheLog())
        assertEquals(full.privateBlob, PrivateContent.ADAPTER.decode(PrivateContent.ADAPTER.encode(full.privateBlob)))
    }

    @Test
    fun `an account without custom tiles is written as before`() {
        val old = AccountContent(tiles = mapOf("gpu" to TileProgram(name = "GPU")), sends_readings = mapOf("aa" to true))
        val bytes = PrivateContent.ADAPTER.encodeByteString(PrivateContent(tiles = old.tiles, sends_readings = old.sends_readings))

        assertEquals(bytes, PrivateContent.ADAPTER.encodeByteString(old.privateBlob))
        assertEquals(setOf("account/tiles/gpu", "account/sends_readings/aa"), old.entries.keys)
    }

    @Test
    fun `an app that lacks the maps keeps their objects through its own edit`() {
        val asSeenByAnOldApp = full.entries.values.map { entry ->
            entry.copy(private_content = PrivateContent(unknownFields = PrivateContent.ADAPTER.encodeByteString(entry.private_content!!)))
        }
        val edited = assembleEntries(asSeenByAnOldApp).copy(packs_hidden = listOf("p1"))

        assertEquals(full.copy(packs_hidden = listOf("p1")), edited.throughTheLog())
    }

    @Test
    fun `fields of a newer app survive in every map and through a merge`() {
        val newer = full.copy(
            custom_tiles = full.custom_tiles.mapValues { it.value.copy(unknownFields = newerFields) },
            tile_versions = full.tile_versions.mapValues { it.value.copy(unknownFields = newerFields) },
            tile_zone = full.tile_zone!!.copy(unknownFields = newerFields),
            tile_setups = full.tile_setups.mapValues { it.value.copy(unknownFields = newerFields) },
            tile_grants = full.tile_grants.mapValues { it.value.copy(unknownFields = newerFields) },
            foreign = mapOf("account/later/k" to AccountEntry(name = "later", key = "k", private_content = PrivateContent(unknownFields = newerFields))),
        )

        assertEquals(newer, newer.throughTheLog())
        assertEquals(
            newer.copy(packs_hidden = listOf("p1")),
            mergeContent(newer, newer.copy(packs_hidden = listOf("p1")), newer),
        )
        assertEquals(newer.foreign, mergeContent(AccountContent(), AccountContent(), newer).foreign)
    }

    @Test
    fun `three devices that edited and removed offline agree in any order`() {
        repeat(400) { seed ->
            val random = Random(seed)
            val base = random.edited(PrivateContent())
            val (a, b, c) = List(3) { random.edited(base) }
            fun merged(one: PrivateContent, other: PrivateContent) = mergePrivateBlob(base, one, other)
            val all = merged(merged(a, b), c)

            assertEquals(merged(a, b), merged(b, a), "commutative, seed $seed")
            assertEquals(all, merged(a, merged(b, c)), "associative, seed $seed")
            assertEquals(a, merged(a, a), "idempotent, seed $seed")
            assertEquals(all, merged(all, b), "a repeat changes nothing, seed $seed")
            assertNothingLost(base, listOf(a, b, c), all, "seed $seed")
        }
    }

    private fun assertNothingLost(base: PrivateContent, sides: List<PrivateContent>, all: PrivateContent, seed: String) {
        val maps = listOf<(PrivateContent) -> Map<String, Any>>({ it.custom_tiles }, { it.tile_versions }, { it.tile_setups }, { it.tile_grants })
        for (map in maps) {
            for (key in (sides + base).flatMap { map(it).keys }.toSet()) {
                val before = map(base)[key]
                val written = sides.map { map(it)[key] }.filter { it != before }.toSet()
                when {
                    written.isEmpty() -> assertEquals(before, map(all)[key], "$key, $seed")
                    null in written -> assertEquals(null, map(all)[key], "$key, $seed")
                    else -> assertEquals(true, map(all)[key] in written, "$key, $seed")
                }
            }
        }
    }

    private fun Random.edited(from: PrivateContent) = from.copy(
        custom_tiles = changed(from.custom_tiles) { water.copy(name = "n${nextInt(4)}") },
        tile_versions = changed(from.tile_versions) { TileVersion(note = "n${nextInt(4)}", put_at = at(nextLong(3)).takeIf { nextBoolean() }) },
        tile_zone = laterUsed(from.tile_zone, zone("Z${nextInt(3)}", nextLong(3), nextInt(3)).takeIf { nextBoolean() }),
        tile_setups = changed(from.tile_setups) { goal.copy(day_starts = nextInt(4)) },
        tile_grants = changed(from.tile_grants) { grants.copy(friends_page = nextBoolean(), friends_act = nextBoolean()) },
    )

    private fun <V> Random.changed(held: Map<String, V>, value: () -> V): Map<String, V> {
        val removed = held.keys.filter { nextInt(4) == 0 }.toSet()
        return held - removed + List(nextInt(3)) { "t${nextInt(4)}" to value() }
    }

    @Test
    fun `the zone of the later use wins over a later write`() {
        val phone = zone("Asia/Tokyo", used = 9, device = 2)
        val lateLaptop = zone("Europe/Berlin", used = 3, device = 1)
        val sameMoment = zone("Europe/Oslo", used = 9, device = 1)
        fun read(vararg zones: TileZone) = assembleEntries(zones.flatMap { AccountContent(tile_zone = it).entries.values }).tile_zone

        assertEquals(phone, read(phone, lateLaptop))
        assertEquals(phone, read(lateLaptop, phone))
        assertEquals(sameMoment, read(phone, sameMoment))
        assertEquals(sameMoment, read(sameMoment, phone))
        assertEquals(phone, laterUsed(phone, TileZone(zone = "UTC")))
    }

    @Test
    fun `a late word about an earlier Add does not end the wait of a device added again`() {
        val tablet = ByteString.of(7)
        val (first, again) = listOf(RepeatsDone(device = tablet, added_seq = 10), RepeatsDone(device = tablet, added_seq = 40))

        assertEquals(again, laterAdd(again, first))
        assertEquals(again, laterAdd(first, again))
        assertEquals(first, laterAdd(null, first))
        assertEquals(first, RepeatsDone.ADAPTER.decode(RepeatsDone.ADAPTER.encode(first)))
    }

    @Test
    fun `a removed custom tile takes its settings, grants and versions along`() {
        val before = full.copy(tile_wishes = mapOf("water" to TileWish(text = "bigger")))

        val after = before.copy(custom_tiles = before.custom_tiles - "water").withoutLeftovers(before)

        assertEquals(AccountContent(custom_tiles = full.custom_tiles - "water", tile_zone = full.tile_zone), after)
    }

    @Test
    fun `a tile made again in the new format or held by a saved card keeps what belongs to it`() {
        val old = AccountContent(
            tiles = mapOf("water" to TileProgram(name = "Water")),
            tile_states = mapOf("water" to TileState(keys = mapOf("cups" to 1.0))),
            tile_wishes = mapOf("water" to TileWish(text = "bigger")),
        )
        val made = old.copy(tiles = emptyMap(), custom_tiles = mapOf("water" to water))
        val saved = full.copy(saved_cards = mapOf("day" to SavedCard(custom_tiles = mapOf("water" to water))))
        val taken = saved.copy(custom_tiles = emptyMap())

        assertEquals(made, made.withoutLeftovers(old))
        assertEquals(full.tile_setups, taken.withoutLeftovers(saved).tile_setups)
    }

    @Test
    fun `a custom tile and its settings changed offline in a saved card survive a rename on another device`() {
        val base = SavedCard(name = "Day", custom_tiles = mapOf("water" to water), tile_setups = mapOf("water" to goal))
        val renamed = base.copy(name = "Night", unknownFields = newerFields)
        val retold = base.copy(custom_tiles = mapOf("water" to water.copy(code = "b".encodeUtf8())))
        val reset = base.copy(tile_setups = mapOf("water" to goal.copy(day_starts = 0)))

        assertEquals(retold.copy(name = "Night", unknownFields = newerFields), mergeSavedCard(base, retold, renamed))
        assertEquals(reset.copy(name = "Night", unknownFields = newerFields), mergeSavedCard(base, reset, renamed))
        assertEquals(retold.copy(tile_setups = reset.tile_setups), mergeSavedCard(base, reset, retold))
        assertEquals(retold.copy(tile_setups = reset.tile_setups), mergeSavedCard(base, retold, reset))
    }
}
