package app.fresence.client.tiles

import app.fresence.model.tiles.JournalAdded
import app.fresence.model.tiles.NoTileJournal
import app.fresence.model.tiles.TileAnswered
import app.fresence.model.tiles.TileAskChoice
import app.fresence.model.tiles.TileAskType
import app.fresence.model.tiles.TileJournal
import fresence.content.v1.FieldValue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

private val NOW = Instant.fromEpochMilliseconds(1_766_400_000_000)

private val DIARY = """
    tile({ api: 2, name: 'Diary',
      record: {
        said: { type: 'text', label: 'What was said', hint: 'One phrase' },
        ml: { type: 'number', label: 'Volume', unit: 'ml', min: 50, max: 500, value: 250 },
        kind: { type: 'choice', label: 'Drink', choices: { tea: 'Tea', water: 'Water' }, value: 'water' },
      },
      on: {
        phrase: { label: '+ phrase', ask: 'said', add: () => ({}) },
        pour: { label: '+ glass', ask: 'ml', add: (t, kind) => ({ kind }) },
        pick: { label: 'drink', ask: 'kind', add: () => ({ ml: 100 }) },
        plain: { label: 'now', add: () => ({}) },
      },
      render: () => [],
    });
""".trimIndent()

private class Written : TileJournal by NoTileJournal {
    val records = mutableListOf<Map<String, FieldValue>>()

    override suspend fun add(tile: String, at: Instant, zone: TimeZone, fields: Map<String, FieldValue>): JournalAdded {
        records.add(fields)
        return JournalAdded.Added("${records.size}".encodeUtf8())
    }
}

class TileAsksTest {
    private val journal = Written()
    private val asks = TileAsks({ DIARY }, { null }, journal, { NOW }, { TimeZone.UTC }, newApi = true)

    private val water = "ml" to FieldValue(number = 250.0)
    private val plainKind = "kind" to FieldValue(choice = "water")

    private suspend fun say(text: String) = asks.answer("t", "phrase", FieldValue(text = text), null)

    @Test
    fun aPhraseBecomesARecordWithTheDeclaredValues() = runTest {
        assertEquals(TileAnswered.Added, say("  the moon follows us  "))

        assertEquals(listOf(mapOf(water, plainKind, "said" to FieldValue(text = "the moon follows us"))), journal.records)
    }

    @Test
    fun aTapAddsTheAmountTheOwnerSetAndAnActsOwnNumberStays() = runTest {
        val set = TileAsks({ DIARY }, { null }, journal, { NOW }, { TimeZone.UTC }, newApi = true, tapAdds = { 330.0 })

        set.tap("t", "plain", null)
        set.answer("t", "pick", FieldValue(choice = "tea"), null)

        assertEquals(listOf(330.0, 100.0), journal.records.map { it["ml"]?.number })
    }

    @Test
    fun anAnsweredAddTellsWhichRecordItMade() = runTest {
        val made = mutableListOf<ByteString>()

        asks.answer("t", "phrase", FieldValue(text = "hi"), null) { made += it }
        asks.answer("t", "phrase", FieldValue(), null) { made += it }

        assertEquals(listOf("1".encodeUtf8()), made)
    }

    @Test
    fun anEmptyPhraseMakesNoRecord() = runTest {
        assertEquals(TileAnswered.Empty, say(""))
        assertEquals(TileAnswered.Empty, say("   \n "))
        assertEquals(TileAnswered.Empty, asks.answer("t", "phrase", FieldValue(), null))

        assertEquals(emptyList(), journal.records)
    }

    @Test
    fun twoHundredCharactersFitAndOneMoreDoesNot() = runTest {
        assertEquals(TileAnswered.Added, say("😀".repeat(200)))
        assertEquals(TileAnswered.TooLong, say("a".repeat(201)))

        assertEquals(1, journal.records.size)
    }

    @Test
    fun aNumberIsAskedAndKeptWithinItsBounds() = runTest {
        val asked = checkNotNull(asks.ask("t", "pour"))
        assertEquals(listOf(TileAskType.NUMBER, "Volume", "ml", 50.0, 500.0), listOf(asked.type, asked.label, asked.unit, asked.min, asked.max))

        assertEquals(TileAnswered.Invalid, asks.answer("t", "pour", FieldValue(number = 501.0), null))
        assertEquals(TileAnswered.Invalid, asks.answer("t", "pour", FieldValue(text = "300"), null))
        assertEquals(TileAnswered.Added, asks.answer("t", "pour", FieldValue(number = 330.0), JsonPrimitive("tea")))

        assertEquals(listOf(mapOf("ml" to FieldValue(number = 330.0), "kind" to FieldValue(choice = "tea"))), journal.records)
    }

    @Test
    fun aChoiceIsAskedByItsTitlesAndStoredByItsKey() = runTest {
        val asked = checkNotNull(asks.ask("t", "pick"))
        assertEquals(listOf(TileAskChoice("tea", "Tea"), TileAskChoice("water", "Water")), asked.choices)

        assertEquals(TileAnswered.Invalid, asks.answer("t", "pick", FieldValue(choice = "Tea"), null))
        assertEquals(TileAnswered.Added, asks.answer("t", "pick", FieldValue(choice = "tea"), null))

        assertEquals(listOf(mapOf("ml" to FieldValue(number = 100.0), "kind" to FieldValue(choice = "tea"))), journal.records)
    }

    @Test
    fun anAddCountsWithTheSettingsOfThePersonAndNotOfTheProgram() = runTest {
        val code = """
            tile({ api: 2, name: 'Water',
              settings: {
                glass: { type: 'number', label: 'Glass', value: 250 },
                cups: { type: 'number', label: 'Cups', value: 1 },
                secret: { type: 'key', label: 'Key' },
              },
              record: { ml: { type: 'number', label: 'Volume' }, note: { type: 'text', label: 'Note' } },
              on: { pour: { label: '+ glass', add: t => ({ ml: t.settings.glass * t.settings.cups, note: String('secret' in t.settings) }) } },
              render: () => [],
            });
        """.trimIndent()
        val chosen = mapOf("glass" to FieldValue(number = 400.0), "secret" to FieldValue(key = "k-1"))
        val own = TileAsks({ code }, { null }, journal, { NOW }, { TimeZone.UTC }, newApi = true, settings = { chosen })

        assertIs<OwnAct.Added>(own.tap("t", "pour", null))

        assertEquals(listOf(mapOf("ml" to FieldValue(number = 400.0), "note" to FieldValue(text = "false"))), journal.records)
    }

    @Test
    fun anActWithoutAskAsksNothing() = runTest {
        assertNull(asks.ask("t", "plain"))
        assertNull(asks.ask("t", "gone"))
        assertEquals(TileAnswered.Unavailable, asks.answer("t", "plain", FieldValue(text = "x"), null))
    }

    @Test
    fun theCheckRefusesAnAskThatNamesNoFieldOfTheRecord() = runTest {
        val code = "tile({ api: 2, name: 'T', record: { said: { type: 'text', label: 'S' } }, " +
            "on: { note: { label: 'n', ask: 'sad', add: () => ({}) } }, render: () => [] });"

        val refused = assertIs<TileResult.Failed>(TileRunner("t", code, newApi = true).describe(NOW.toEpochMilliseconds()))

        assertContains(refused.problem.describe(), "\"sad\" is not a field of record")
    }
}
