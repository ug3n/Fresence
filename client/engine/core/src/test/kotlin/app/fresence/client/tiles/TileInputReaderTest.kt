package app.fresence.client.tiles

import app.fresence.model.InputReading
import app.fresence.model.leavingAt
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.InputProblem
import fresence.content.v1.InputValue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import fresence.content.v1.TileInput as InputObject

private val START = Instant.parse("2027-01-01T10:00:00Z")
private val RATING = InputKey("chess", "rating")
private val WEATHER = InputKey("chess", "weather")

private val AT_HAND = ReadingDevice(present = true, powered = true)
private val POWERED = ReadingDevice(present = false, powered = true)
private val POCKET = ReadingDevice(present = false, powered = false, phone = true)

@OptIn(ExperimentalCoroutinesApi::class)
class TileInputReaderTest {
    private class World(val scope: TestScope) {
        var site: InputRead = InputRead.Value(1500.0)
        val reads = mutableListOf<Pair<String, Duration>>()
        val writes = mutableListOf<InputObject>()
        private val log = linkedMapOf<Triple<ByteString, String, String>, InputObject>()
        private val devices = mutableListOf<Device>()

        val elapsed: Duration get() = scope.testScheduler.currentTime.milliseconds

        fun now(): Instant = START + elapsed

        fun pass(time: Duration) {
            scope.advanceTimeBy(time)
            scope.runCurrent()
        }

        fun device(name: String, state: ReadingDevice, vararg asked: AskedInput = arrayOf(rating())) =
            Device(name, state, asked.toList()).also { devices += it }

        fun rating(every: Duration = 1.hours, asked: Long = 1, key: InputKey = RATING, address: Boolean = true, mayRead: Boolean = true) =
            AskedInput(key, asked, every, address, read = if (mayRead) ({ site }) else null)

        /** A device of the account. Without a link to the server its writes wait in a queue and nothing reaches it. */
        inner class Device(val name: String, state: ReadingDevice, asked: List<AskedInput>) {
            private val id = name.encodeUtf8()
            val state = MutableStateFlow(state)
            val incognito = MutableStateFlow(false)
            val sends = MutableSharedFlow<Unit>()
            val inputs = MutableStateFlow(asked)
            private val held = MutableStateFlow(emptyList<InputObject>())
            private val queue = mutableListOf<InputObject>()
            var readings = emptyMap<InputKey, InputReading>()
                private set
            private var awake: Job? = null
            var readTakes = Duration.ZERO

            fun wake(): Device {
                sync()
                awake = scope.backgroundScope.launch {
                    val named = inputs.value
                    val counted = named.map { input ->
                        val source = input.read
                        AskedInput(
                            input.key,
                            input.asked,
                            input.every,
                            input.address,
                            read = source?.let {
                                {
                                    reads += name to elapsed
                                    delay(readTakes)
                                    it()
                                }
                            },
                        )
                    }
                    val reader = TileInputReader(id, MutableStateFlow(counted), held, state, incognito, sends, ::now, ::write, Random(name.hashCode()))
                    reader.readings.onEach { readings = it }.launchIn(this)
                    reader.run()
                }
                scope.runCurrent()
                return this
            }

            fun sleep() {
                awake?.cancel()
                scope.runCurrent()
            }

            fun disconnect() = state.update { it.copy(online = false) }

            fun connect() {
                state.update { it.copy(online = true) }
                queue.forEach { publish(it.leavingAt(now())) }
                queue.clear()
                sync()
                scope.runCurrent()
            }

            /** Sends a section, as a phone in a pocket does now and then. */
            fun send() {
                scope.backgroundScope.launch { sends.emit(Unit) }
                scope.runCurrent()
            }

            fun rating(): Any? = readings[RATING]?.value?.data_

            fun sync() {
                if (state.value.online) held.value = log.values.toList()
            }

            private fun write(written: InputObject) {
                writes += written
                held.update { all -> all.filterNot { it.slot() == written.slot() } + written }
                if (state.value.online) publish(written.leavingAt(now())) else queue += written
            }

            private fun publish(written: InputObject) {
                log[written.slot()] = written
                devices.forEach { it.sync() }
            }

            private fun InputObject.slot() = Triple(device, tile, input)
        }
    }

    private fun world(test: World.() -> Unit) = runTest { World(this).test() }

    private fun World.readers() = reads.map { it.first }

    @Test
    fun theDeviceInUseReadsAndTheOthersFindAYoungValue() = world {
        val laptop = device("laptop", AT_HAND).wake()
        val desktop = device("desktop", POWERED).wake()
        val phone = device("phone", POCKET).wake()

        repeat(36) {
            pass(5.minutes)
            phone.send()
        }

        assertEquals(setOf("laptop"), readers().toSet())
        reads.zipWithNext { a, b -> assertTrue(b.second - a.second in 1.hours..66.minutes, "${b.second - a.second}") }
        assertEquals(listOf<Any?>(1500.0, 1500.0, 1500.0), listOf(laptop, desktop, phone).map { it.rating() })
    }

    @Test
    fun aPoweredDeviceReadsWhenTheOneInUseSleeps() = world {
        val laptop = device("laptop", AT_HAND).wake()
        device("desktop", POWERED).wake()
        laptop.sleep()

        pass(85.minutes)

        assertEquals(listOf("laptop", "desktop"), readers())
        assertTrue(reads.last().second in 72.minutes..84.minutes, "${reads.last().second}")
        laptop.wake()
        pass(30.minutes)
        assertEquals(2, reads.size)
    }

    @Test
    fun aPhoneInThePocketReadsAWholePaceLateAndOnlyWithSomethingItSends() = world {
        val laptop = device("laptop", AT_HAND).wake()
        val phone = device("phone", POCKET).wake()
        laptop.sleep()

        pass(3.hours)
        assertEquals(listOf("laptop"), readers())

        phone.send()
        assertEquals(listOf("laptop", "phone"), readers())
    }

    @Test
    fun aPhoneInThePocketReadsAllItsAddressesInOneBatchAtMostOnceAnHour() = world {
        val phone = device("phone", POCKET, rating(every = 5.minutes), rating(every = 8.minutes, key = WEATHER)).wake()

        repeat(180) {
            pass(1.minutes)
            phone.send()
        }

        assertEquals(listOf(1, 61, 121).flatMap { listOf(it.minutes, it.minutes) }, reads.map { it.second })
    }

    @Test
    fun aPhoneInBatterySaverAsksNoAddress() = world {
        val phone = device("phone", POCKET.copy(batterySaver = true)).wake()

        repeat(30) {
            pass(10.minutes)
            phone.send()
        }

        assertEquals(emptyList(), reads)
    }

    @Test
    fun aWriteFromAQueueDoesNotWinOverALaterRead() = world {
        val laptop = device("laptop", AT_HAND.copy(online = false)).wake()
        val phone = device("phone", AT_HAND)
        val desktop = device("desktop", POWERED)
        laptop.sleep()

        pass(1.hours)
        site = InputRead.Value(1520.0)
        phone.wake()
        desktop.wake()
        pass(20.minutes)
        laptop.connect()
        laptop.wake()

        assertEquals(listOf<Any?>(1520.0, 1520.0, 1520.0), listOf(laptop, phone, desktop).map { it.rating() })
    }

    @Test
    fun aFailureKeepsTheGoodValueAndSaysSinceWhenOnEveryDevice() = world {
        val laptop = device("laptop", AT_HAND).wake()
        val desktop = device("desktop", POWERED).wake()
        val phone = device("phone", POCKET).wake()
        site = InputRead.Failed(InputProblem.INPUT_PROBLEM_STATUS, status = 502)

        pass(3.hours)

        listOf(laptop, desktop, phone).forEach { device ->
            val rating = device.readings.getValue(RATING)
            assertEquals(1500.0, rating.value?.data_)
            assertTrue(rating.failed)
            assertEquals(502, rating.failure?.status)
            assertEquals(reads[1].second, rating.failure?.since?.let { it.toInstant() - START })
        }
        site = InputRead.Value(1530.0)
        pass(2.hours)
        assertEquals(false, phone.readings.getValue(RATING).failed)
        assertEquals(1530.0, phone.rating())
    }

    @Test
    fun aDeviceWithoutANetworkDoesNotCallTheSiteDown() = world {
        val phone = device("phone", AT_HAND).wake()
        val laptop = device("laptop", POWERED).wake()
        val tablet = device("tablet", POCKET).wake()
        laptop.sleep()
        phone.disconnect()
        site = InputRead.Failed(InputProblem.INPUT_PROBLEM_UNREACHABLE)

        pass(5.hours)

        listOf(phone, tablet).forEach { device ->
            assertEquals(false, device.readings.getValue(RATING).failed)
            assertNull(device.readings.getValue(RATING).failure)
            assertEquals(1500.0, device.rating())
        }
        assertEquals(1, writes.size)
        assertTrue(reads.size <= 6, "${reads.size} reads in 5 hours at a pace of one")
    }

    @Test
    fun aLineOfASleepingComputerIsReadByNoOther() = world {
        val computer = device("desktop", AT_HAND, rating(address = false)).wake()
        val laptop = device("laptop", AT_HAND, rating(address = false, mayRead = false)).wake()
        computer.sleep()

        pass(10.hours)

        assertEquals(listOf("desktop"), readers())
        assertEquals(1500.0, laptop.rating())
    }

    @Test
    fun aValueReadForAnOldNickDoesNotCount() = world {
        val phone = device("phone", AT_HAND, rating(asked = 2)).wake()
        pass(1.minutes)
        site = InputRead.Value(900.0)

        val laptop = device("laptop", AT_HAND, rating(asked = 1)).wake()

        assertEquals(listOf("phone", "laptop"), readers())
        assertEquals(1500.0, phone.rating())
        assertEquals(900.0, laptop.rating())
    }

    @Test
    fun incognitoCancelsAReadAndNothingOfItIsSent() = world {
        val phone = device("phone", AT_HAND)
        phone.readTakes = 10.seconds
        phone.wake()
        pass(5.seconds)

        phone.incognito.value = true
        pass(5.hours)

        assertEquals(1, reads.size)
        assertEquals(emptyList(), writes)
        assertNull(phone.rating())
        phone.incognito.value = false
        pass(1.minutes)
        assertEquals(1500.0, phone.rating())
    }

    @Test
    fun anUnchangedLineIsStampedAgainAtHalfOfItsValidity() = world {
        device("laptop", AT_HAND, rating(every = 1.minutes, address = false)).wake()

        pass(35.minutes)

        assertTrue(reads.size > 30)
        assertEquals(3, writes.size)
    }

    @Test
    fun aChangingValueIsWrittenAtMostOnceAMinuteAndShownAtOnce() = world {
        var rating = 0.0
        val counting = AskedInput(RATING, asked = 1, every = 10.seconds, address = false) { InputRead.Value(rating++) }
        val laptop = device("laptop", AT_HAND, counting).wake()

        pass(5.minutes)

        assertTrue(writes.size in 5..6, "${writes.size}")
        assertEquals(rating - 1, laptop.rating())
    }

    @Test
    fun aTimeAheadOfTheServerIsLoweredWhenTheWriteLeaves() {
        val ahead = START + 8760.hours
        val written = InputObject(value_ = InputValue(data_ = 1.0, at = ahead.toWire()))

        assertEquals(START, written.leavingAt(START).value_?.at?.toInstant())
    }
}
