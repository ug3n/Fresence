package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import com.squareup.wire.GrpcCall
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val SEEDS = System.getProperty("fresence.chaos.seeds")?.toInt() ?: 5
private const val STEPS = 10
private const val ACCOUNTS = 4
private val LOSE = System.getenv("FRESENCE_ROOMS_LOSE") != null
private const val SEED_ENV = "FRESENCE_ROOMS_SEED"
private val TTL = 1.days
private val SETTLE = 60.seconds
private val RECHECK = 300.milliseconds

private class LostReplies {
    val armed = AtomicInteger()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
            val call = real.SendCommit()
            return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                override suspend fun execute(request: SendCommitRequest): SendCommitResponse {
                    val response = call.execute(request)
                    if (armed.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) throw IOException("reply lost")
                    return response
                }
            }
        }
    }
}

private class Person(val name: String) {
    private var known: AccountId? = null
    var account: AccountId
        get() = checkNotNull(known)
        set(value) {
            known = value
        }
    val devices = mutableListOf<TestDevice>()
    val lost = mutableMapOf<TestDevice, LostReplies>()
}

private fun note(text: String) = Sticker(paper = Paper.PAPER_YELLOW, items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(text, 100, 400, 150))))

// The model is the rule table of the room policy: who may add, remove and rename, and who inherits the admin role.
private class Model(val harness: NextHarness, val seed: Int) {
    private val random = Random(seed)
    private val trail = mutableListOf<String>()
    private var step = 0
    private val people = List(ACCOUNTS) { Person("P$it") }
    private val members = mutableListOf<Person>()
    private val admins = mutableSetOf<Person>()
    private var name = "Room"
    private var spent: String? = null
    private var created: RoomId? = null
    private val room: RoomId get() = checkNotNull(created)

    private fun say(text: String) {
        trail += "step $step: $text"
    }

    private fun dev(person: Person) = person.devices.random(random)

    private suspend fun spawn(person: Person, home: app.fresence.client.TestHome = app.fresence.client.TestHome()): TestDevice {
        val lost = LostReplies()
        val device = harness.device("${person.name}-${person.devices.size}", home = home, wrapRoomService = lost::wrap)
        person.lost[device] = lost
        return device
    }

    suspend fun run() {
        try {
            for (p in people) {
                p.devices += spawn(p).also { it.createAccount(p.name) }
                p.account = checkNotNull(p.devices.single().awaitModel { it.me != null }.me).account
            }
            created = people[0].devices[0].createRoom(name)
            members += people[0]
            admins += people[0]
            say("created by ${people[0].name}")
            converge()
            while (step < STEPS) {
                step++
                var tries = 0
                while (!act()) check(tries++ < 60) { "no step applies" }
                converge()
            }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
            throw AssertionError("seed=$seed step=$step: ${e.message}\nreplay with $SEED_ENV=$seed\nsteps:\n${trail.joinToString("\n")}", e)
        }
    }

    private fun remove(person: Person) {
        members.remove(person)
        admins.remove(person)
        if (admins.isEmpty() && members.isNotEmpty()) admins += members.first()
    }

    private fun maybeLose(device: TestDevice, person: Person) {
        if (LOSE && random.nextInt(4) == 0) {
            person.lost.getValue(device).armed.set(1)
            say("  reply of the next commit of ${device.name()} is lost")
        }
    }

    private fun TestDevice.name() = "dev@${System.identityHashCode(this) % 1000}"

    private suspend fun act(): Boolean {
        val outsiders = people - members.toSet()
        val admin = members.filter { it in admins }
        when (random.nextInt(11)) {
            0, 1 -> {
                val joiner = outsiders.randomOrNull(random) ?: return false
                val inviter = admin.random(random)
                val device = dev(inviter)
                say("${joiner.name} joins by a link of ${inviter.name}")
                maybeLose(device, inviter)
                val link = device.invite(room, 1, TTL)
                say("  invite made")
                if (spent == null) spent = link
                dev(joiner).join(link)
                say("  join sent")
                members += joiner
            }
            2 -> {
                val joiner = outsiders.randomOrNull(random) ?: return false
                val link = spent ?: return false
                say("${joiner.name} joins by a spent link")
                val device = dev(joiner)
                try {
                    device.join(link)
                    refreshAll()
                    device.cancelJoin(link)
                } catch (e: ClientError.NotFound) {
                    say("  refused: ${e.reason}")
                }
            }
            3 -> {
                if (members.size < 2) return false
                val actor = members.random(random)
                val target = (members - actor).random(random)
                val device = dev(actor)
                say("${actor.name} kicks ${target.name}")
                if (actor in admins) {
                    maybeLose(device, actor)
                    device.kick(room, target.account)
                    remove(target)
                } else {
                    assertFailsWith<ClientError.NotAllowed> { device.kick(room, target.account) }
                }
            }
            4, 5 -> {
                if (members.size < 2) return false
                val leaver = members.random(random)
                val device = dev(leaver)
                say("${leaver.name} leaves")
                maybeLose(device, leaver)
                device.leave(room)
                remove(leaver)
            }
            6 -> {
                val actor = members.random(random)
                val device = dev(actor)
                val next = "Room $step"
                say("${actor.name} renames to $next")
                if (actor in admins) {
                    maybeLose(device, actor)
                    device.setRoomName(room, next)
                    name = next
                } else {
                    assertFailsWith<ClientError.NotAllowed> { device.setRoomName(room, next) }
                }
            }
            7 -> {
                if (members.size < 2) return false
                val sender = members.random(random)
                val owner = (members - sender).random(random)
                say("${sender.name} sticks a note on ${owner.name}")
                dev(sender).stick(room, owner.account, note("step $step"))
            }
            8 -> {
                val person = people.random(random)
                val old = dev(person)
                say("${person.name} restarts a device")
                old.stop()
                person.lost.remove(old)
                val index = person.devices.indexOf(old)
                person.devices[index] = spawn(person, old.home).also { it.awaitModel(30.seconds) { m -> m.me != null && m.session == SessionState.Online } }
            }
            9 -> {
                val person = people.filter { it.devices.size < 2 }.randomOrNull(random) ?: return revoke()
                say("${person.name} pairs a second device")
                val added = spawn(person)
                added.joinAccountOf(person.devices[0])
                person.devices += added
            }
            else -> return if (random.nextBoolean()) revoke() else concurrent()
        }
        return true
    }

    private suspend fun revoke(): Boolean {
        val person = people.filter { it.devices.size == 2 }.randomOrNull(random) ?: return false
        val second = person.devices[1]
        say("${person.name} revokes the second device")
        val id = checkNotNull(second.awaitModel { it.me != null }.me).device
        person.devices[0].revokeDevice(id)
        second.stop()
        person.devices.removeAt(1)
        return true
    }

    private suspend fun concurrent(): Boolean {
        if (members.size < 3) return false
        val kicker = members.filter { it in admins }.random(random)
        val others = members - kicker
        val leaver = others.random(random)
        val kicked = (others - leaver).random(random)
        say("${leaver.name} leaves while ${kicker.name} kicks ${kicked.name}")
        coroutineScope {
            listOf(async { dev(leaver).leave(room) }, async { dev(kicker).kick(room, kicked.account) }).awaitAll()
        }
        remove(leaver)
        remove(kicked)
        return true
    }

    private suspend fun refreshAll() {
        for (d in everyone()) {
            try {
                d.core.rooms.refresh()
            } catch (e: ClientError) {
                say("  refresh failed: $e")
            }
        }
    }

    private fun everyone() = people.flatMap { it.devices }

    private suspend fun converge() {
        val start = TimeSource.Monotonic.markNow()
        val watched = everyone().first().model
        while (true) {
            refreshAll()
            val left = problems()
            if (left.isEmpty()) return
            if (start.elapsedNow() > SETTLE) throw AssertionError("not settled in $SETTLE:\n" + left.joinToString("\n"))
            withTimeoutOrNull(RECHECK) { watched.drop(1).first() }
        }
    }

    private suspend fun problems(): List<String> {
        val problems = mutableListOf<String>()
        val epochs = mutableMapOf<String, ULong>()
        var leaves = 0
        for ((person, device) in people.flatMap { p -> p.devices.map { p to it } }) {
            val tag = "${person.name}/${person.devices.indexOf(device)}"
            val view = device.model.value.rooms.firstOrNull { it.id == room }
            if (person !in members) {
                if (view != null && !view.joining) problems += "$tag shows the room though ${person.name} is no member"
                continue
            }
            if (view == null || view.joining) {
                problems += "$tag has no room yet"
                continue
            }
            if (view.broken != null) problems += "$tag shows the room broken: ${view.broken}"
            if (view.name.value != name) problems += "$tag shows name ${view.name.value}, expected $name"
            val shown = view.members.filter { !it.gone }
            val expected = members.map { it.account }
            if (shown.map { it.account }.toSet() != expected.toSet()) problems += "$tag members ${shown.size}, expected ${expected.size}"
            val shownAdmins = shown.filter { it.admin }.map { it.account }.toSet()
            if (shownAdmins != admins.map { it.account }.toSet()) problems += "$tag admins differ from the model"
            if (shown.sortedBy { it.sinceEpoch }.map { it.account } != expected) problems += "$tag join order differs from the model"
            val crypto = device.identity.crypto
            epochs[tag] = crypto.epoch(room.bytes.toByteArray())
            leaves = crypto.members(room.bytes.toByteArray()).size
            val devices = members.sumOf { it.devices.size }
            if (leaves != devices) problems += "$tag holds $leaves leaves, expected $devices"
        }
        if (epochs.values.toSet().size > 1) problems += "epochs differ: $epochs"
        return problems
    }
}

class RoomsModelChaosTest {
    @Test
    fun everyDeviceThatProcessedTheLogAgreesWithTheRuleTableOnMembersRolesAndEpoch() = scenario((SEEDS * 3).minutes) {
        val only = System.getenv(SEED_ENV)?.toInt()
        for (seed in if (only != null) listOf(only) else (1..SEEDS).toList()) {
            try {
                Model(harness, seed).run()
                println("rooms model seed=$seed ok")
            } finally {
                harness.stopDevices()
            }
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
