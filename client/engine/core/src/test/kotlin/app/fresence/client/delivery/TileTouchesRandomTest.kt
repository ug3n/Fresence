package app.fresence.client.delivery

import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

private const val SEEDS = 12
private const val STEPS = 160
private val UNDO_WINDOW = 6.seconds

class TileTouchesRandomTest {
    @Test
    fun devicesThatSleepRewriteFoldAndResetAgreeAndCountEveryTouchOnce() {
        for (seed in 0 until SEEDS) runTest { play(seed) }
    }

    private suspend fun play(seed: Int) {
        val random = Random(seed)
        val room = SimRoom()
        val owners = listOf(room.device(MAYA, "maya-phone"), room.device(MAYA, "maya-desk"))
        val all = owners + listOf(room.device(SASHA, "sasha-phone"), room.device(SASHA, "sasha-laptop"), room.device(DEN, "den-phone"))
        owners[0].publish()
        owners[0].send()
        all.forEach { it.read() }

        val rounds = HashMap<String, Int>()
        val taps = HashMap<SimDevice, Pair<String, kotlin.time.Instant>>()
        var made = 0
        repeat(STEPS) {
            room.pass(random.nextInt(1, 5).seconds)
            val device = all.random(random)
            when (random.nextInt(20)) {
                in 0..4 -> device.read(random.nextLong(device.cursor, room.head + 1))

                in 5..10 -> {
                    val id = "t${made++}"
                    val round = device.held().snapshot?.round
                    if (round != null && device.touch("feed", id)) {
                        rounds[id] = round
                        taps[device] = id to room.now
                    }
                }

                in 11..14 -> device.send(readBack = random.nextInt(4) > 0)

                15, 16 -> owners.random(random).fold()

                17 -> if (random.nextInt(3) == 0) owners.random(random).reset()

                else -> {
                    val owner = owners.random(random)
                    val (id, at) = taps[owner] ?: return@repeat
                    val tap = owner.mine().touches.firstOrNull { it.text == id }
                    if (tap != null && room.now - at < UNDO_WINDOW) {
                        owner.undo(tap.n)
                        owner.send()
                        rounds.remove(id)
                    }
                }
            }
        }
        settle(room, owners, all)

        val round = checkNotNull(all[0].held().snapshot).round
        val expected = rounds.filterValues { it == round }.keys.sorted()
        val views = all.map { it.shown() }
        views.forEach { assertEquals(views[0], it, "seed $seed") }
        assertEquals(expected, views[0].fed().sorted(), "seed $seed, round $round")
        assertEquals(views[0].fed(), checkNotNull(all[0].held().snapshot).state.orEmpty().fed(), "seed $seed: left unfolded")
    }

    private suspend fun settle(room: SimRoom, owners: List<SimDevice>, all: List<SimDevice>) {
        repeat(2) {
            all.forEach { it.send(readBack = false) }
            all.forEach { it.read() }
            room.minute()
            all.last().stir()
            owners[0].read()
            owners[0].fold()
        }
        all.forEach { it.send(readBack = false) }
        all.forEach { it.read() }
    }
}
