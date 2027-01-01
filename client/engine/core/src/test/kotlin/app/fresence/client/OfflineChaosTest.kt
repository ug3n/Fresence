package app.fresence.client

import app.fresence.client.delivery.Network
import app.fresence.client.identity.IdentityState
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.JoinResult
import app.fresence.model.LocalFile
import app.fresence.model.MAX_POSTS
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.REASON_POST_LIMIT
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.cardFor
import app.fresence.model.ownAvatar
import app.fresence.model.stickerStacks
import app.fresence.model.withAvatar
import fresence.content.v1.Card
import fresence.content.v1.HideSettings
import fresence.content.v1.Incognito
import fresence.content.v1.Ink
import fresence.content.v1.Layout
import fresence.content.v1.Pack
import fresence.content.v1.Paper
import fresence.content.v1.PersonSettings
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.content.v1.WeatherPlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.buffer
import org.junit.ClassRule
import java.io.File
import kotlin.properties.Delegates
import kotlin.random.Random
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val SEED = 20261127
private const val STEPS = 240
private const val STICKERS_LIVE_MAX = 8
private val SLOW = 120.seconds

private fun jpeg(size: Int, width: Int, height: Int, seed: Int): ByteArray {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8,
        (height shr 8).toByte(), height.toByte(), (width shr 8).toByte(), width.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    return head + Random(seed).nextBytes(size - head.size)
}

private fun file(bytes: ByteArray): LocalFile =
    LocalFile(File.createTempFile("fresence-chaos", ".jpg").apply { deleteOnExit() }.also { it.writeBytes(bytes) }.path)

private fun note(text: String) = Sticker(paper = Paper.PAPER_YELLOW, items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(text, 100, 400, 150))))

private fun ByteArray.digest(): String = toByteString().sha256().hex()

private fun RoomId.hex(): String = bytes.hex()

private fun Any?.brief(): String = when (this) {
    null -> "absent"
    is Card -> name
    is ByteString -> "image$size"
    else -> toString().take(60)
}

private enum class FieldKind { MainCard, RoomCard, Packs, Settings, Hide, Avatar }

// A whole value of the account content that one edit writes. An absent value reads as null.
private data class Field(val kind: FieldKind, val room: RoomId?) {
    fun read(content: AccountContent): Any? = when (kind) {
        FieldKind.MainCard -> content.main_card
        FieldKind.RoomCard -> content.room_cards[room!!.hex()]
        FieldKind.Packs -> content.packs
        FieldKind.Settings -> content.settings
        FieldKind.Hide -> content.hide
        FieldKind.Avatar -> content.ownAvatar(room).takeIf { it.size > 0 }
    }

    fun write(content: AccountContent, value: Any?): AccountContent = when (kind) {
        FieldKind.MainCard -> content.copy(main_card = value as Card?)
        FieldKind.RoomCard -> {
            val key = room!!.hex()
            content.copy(room_cards = if (value == null) content.room_cards - key else content.room_cards + (key to value as Card))
        }
        FieldKind.Packs -> content.copy(packs = value as List<Pack>)
        FieldKind.Settings -> content.copy(settings = value as PersonSettings?)
        FieldKind.Hide -> content.copy(hide = value as HideSettings?)
        FieldKind.Avatar -> content.withAvatar(room, value as ByteString)
    }

    override fun toString() = "${kind.name}${room?.let { "/" + it.hex().take(6) }.orEmpty()}"
}

private class Edit(val device: String, val field: Field, val value: Any?, val step: Int, val base: Any?, val stored: Any?) {
    var seen = false
}

private class IncognitoEdit(val device: String, val value: Incognito, val step: Int) {
    var cancelled = false
}

private enum class PostState { Live, Cancelled, Deleted, Unknown }

private class Post(val digest: String, val rooms: Set<RoomId>, val device: String, val upload: UploadId, val step: Int) {
    var state = PostState.Live
    var media: MediaId? = null
}

private class Sticked(val device: String, val room: RoomId, val id: ByteString, val step: Int) {
    var state = PostState.Live
}

private fun PendingWrite.refusedAtPostLimit() = ((state as? PendingState.Failed)?.error as? ClientError.Limit)?.reason == REASON_POST_LIMIT

private enum class JoinState { Done, Waiting, Cancelled, Unknown }

private class Invite(val room: RoomId, val link: String) {
    var state: JoinState? = null
    var attempted = false
    var device: String? = null
}

private class Chaos(private val harness: NextHarness) {
    private val random = Random(SEED)
    private val trail = mutableListOf<String>()
    private var step = 0

    private val devices = mutableMapOf<String, TestDevice>()
    private lateinit var friend: TestDevice
    private var annId: AccountId by Delegates.notNull()
    private var friendId: AccountId by Delegates.notNull()
    private var home: RoomId by Delegates.notNull()
    private var cut = false

    private val edits = mutableListOf<Edit>()
    private val runBase = mutableMapOf<Pair<String, Field>, Any?>()
    private val incognitos = mutableListOf<IncognitoEdit>()
    private val posts = mutableListOf<Post>()
    private var refused = 0
    private val stickers = mutableListOf<Sticked>()
    private val invites = mutableListOf<Invite>()
    private var friendCard = "Bob"
    private lateinit var initial: AccountContent
    private var fresh: TestDevice? = null
    private val digests = mutableMapOf<MediaId, String>()

    private fun dev(name: String) = devices.getValue(name)

    private fun roomsOf(d: TestDevice): List<RoomId> = d.model.value.rooms.filter { !it.joining }.map { it.id }

    private fun say(text: String) {
        trail += "step $step: $text"
    }

    suspend fun run() {
        try {
            setup()
            while (step < STEPS) {
                step++
                var done = false
                var tries = 0
                while (!done) {
                    check(tries++ < 40) { "no step applies" }
                    val (_, action) = pick()
                    done = action()
                }
                if (random.nextInt(4) == 0) change(random.nextLong(50, 900).milliseconds)
            }
            step++
            say("settle and check")
            settle()
            oracle()
        } catch (e: TimeoutCancellationException) {
            throw failedAt(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw failedAt(e)
        }
    }

    private fun failedAt(e: Throwable) = AssertionError(
        "seed=$SEED step=$step: ${e.message}\nlast steps:\n${trail.takeLast(20).joinToString("\n")}\n${freshAccount()}\n${harness.problems()}",
        e,
    )

    // name_secret stays out of the report: only whether it matches.
    private fun freshAccount(): String {
        val own = fresh?.model?.value?.me?.content ?: return "no fresh device content"
        fun avatars(content: AccountContent) = content.avatars.entries.joinToString { "${it.key.hex()}=${it.value.size} bytes" }
        return "fresh name_secret matches initial: ${own.name_secret == initial.name_secret}\n" +
            "avatars fresh: ${avatars(own)}\navatars initial: ${avatars(initial)}"
    }

    private suspend fun setup() {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        devices["phone"] = phone
        friend = harness.device("friend").also { it.createAccount("Bob") }
        home = phone.createRoom("Home")
        friend.join(phone.invite(home, maxUses = 1, ttl = 1.days))
        annId = checkNotNull(phone.awaitModel { it.me != null }.me).account
        friendId = checkNotNull(friend.awaitModel { it.me != null }.me).account
        for (d in listOf(phone, friend)) d.awaitModel(SLOW) { m -> m.rooms.any { it.id == home && !it.joining && it.members.size == 2 } }
        phone.setAvatar(null, avatar(0).toByteString())
        val first = phone.stick(home, friendId, note("setup"))
        phone.awaitModel(SLOW) { m -> m.stickerStacks(home)[friendId]?.shown.orEmpty().any { it.sticker.id == first.id } }
        phone.tear(home, friendId, StickerId(first.id))
        quiet(phone)
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel(SLOW) { it.me?.devices?.size == 2 && it.me?.content?.main_card?.name == "Ann" }
        devices["desktop"] = desktop
        quiet(phone)
        quiet(desktop)
        initial = checkNotNull(phone.model.value.me).content
        say("setup: phone, desktop, friend in Home")
    }

    private fun avatar(n: Int): ByteArray = jpeg(3_000 + n, 256, 256, n)

    private suspend fun change(limit: Duration) {
        val models = (devices.values + friend).map { it.model.drop(1) }
        withTimeoutOrNull(limit) { merge(*models.toTypedArray()).first() }
    }

    private suspend fun quiet(d: TestDevice, settled: (PendingWrite) -> Boolean = { false }) {
        d.awaitModel(SLOW) { it.pending.all(settled) && it.connection == Connection.Connected }
    }

    private val actions: List<Pair<Int, suspend () -> Boolean>> = listOf(
        6 to { cardEdit() },
        4 to { roomCardEdit() },
        2 to { useMainCard() },
        2 to { packsEdit() },
        2 to { settingsEdit() },
        2 to { hideEdit() },
        2 to { avatarEdit() },
        3 to { incognitoEdit() },
        9 to { post() },
        3 to { cancelUpload() },
        3 to { cancelAccountRow() },
        4 to { deleteMedia() },
        6 to { stick() },
        4 to { tear() },
        6 to { friendInvite() },
        8 to { join() },
        5 to { cancelJoin() },
        6 to { toggleCut() },
        3 to { deviceNetwork() },
        3 to { kill() },
        2 to { restart() },
        2 to { friendCardEdit() },
    )

    private fun pick(): Pair<Int, suspend () -> Boolean> {
        var at = random.nextInt(actions.sumOf { it.first })
        for (action in actions) {
            at -= action.first
            if (at < 0) return action
        }
        error("unreachable")
    }

    private fun anyDevice(): String = if (random.nextBoolean()) "phone" else "desktop"

    private suspend fun edit(name: String, field: Field, value: Any?, label: String): Boolean {
        val d = dev(name)
        val shown = d.model.value.me?.content ?: return false
        if (field.read(shown) == value) return false
        val rowPending = d.model.value.pending.any { it.kind == PendingKind.Account || it.kind == PendingKind.Avatar }
        // An edit replaces what the core holds when it runs, which the model shows a moment later.
        var before = field.read(shown)
        if (field.kind == FieldKind.Avatar) {
            (d.identity.state.value as? IdentityState.Ready)?.let { before = field.read(it.shown) }
            d.setAvatar(field.room, value as ByteString)
        } else {
            d.editAccount(null) {
                before = field.read(it)
                field.write(it, value)
            }
        }
        edits.lastOrNull { it.device != name && it.field == field && it.value == before }?.seen = true
        val key = name to field
        val ownLast = edits.lastOrNull { it.device == name && it.field == field }?.value
        // A rebase moves the core's base to the stored value while the row stays pending; the shown value then differs
        // from this device's last edit.
        if (!rowPending || key !in runBase || ownLast != before) runBase[key] = before
        val base = runBase.getValue(key)
        val stored = (d.identity.state.value as? IdentityState.Ready)?.content?.let(field::read)
        edits += Edit(name, field, value, step, base, stored)
        say("$name $label $field: shown=${before.brief()} stored=${stored.brief()} pending=$rowPending")
        return true
    }

    private suspend fun cardEdit() = edit(anyDevice(), Field(FieldKind.MainCard, null), Card(name = "mc$step"), "edits")

    private suspend fun roomCardEdit(): Boolean {
        val name = anyDevice()
        val room = roomsOf(dev(name)).randomOrNull(random) ?: return false
        return edit(name, Field(FieldKind.RoomCard, room), Card(name = "rc$step"), "edits")
    }

    private suspend fun useMainCard(): Boolean {
        val name = anyDevice()
        val shown = dev(name).model.value.me?.content ?: return false
        val room = roomsOf(dev(name)).filter { it.hex() in shown.room_cards }.randomOrNull(random) ?: return false
        return edit(name, Field(FieldKind.RoomCard, room), null, "uses main card on")
    }

    private suspend fun packsEdit(): Boolean {
        val packs = listOf(Pack(id = "p$step", name = "pack$step", layout = Layout()))
        return edit(anyDevice(), Field(FieldKind.Packs, null), packs, "edits")
    }

    private suspend fun settingsEdit() =
        edit(anyDevice(), Field(FieldKind.Settings, null), PersonSettings(weather_place = WeatherPlace(name = "w$step")), "edits")

    private suspend fun hideEdit() = edit(anyDevice(), Field(FieldKind.Hide, null), HideSettings(rules = listOf("r$step")), "edits")

    private suspend fun avatarEdit(): Boolean {
        val name = anyDevice()
        val room = if (random.nextBoolean()) null else roomsOf(dev(name)).randomOrNull(random)
        return edit(name, Field(FieldKind.Avatar, room), avatar(step).toByteString(), "sets")
    }

    private suspend fun incognitoEdit(): Boolean {
        val name = anyDevice()
        val value = Incognito(note = "i$step")
        dev(name).editAccount(null) { it.copy(incognito = value) }
        incognitos += IncognitoEdit(name, value, step)
        say("$name sets incognito i$step")
        return true
    }

    private suspend fun post(): Boolean {
        val name = anyDevice()
        val d = dev(name)
        val known = roomsOf(d)
        if (known.isEmpty()) return false
        // The screens offer no eleventh post, so the person deletes one first. Two devices can still pass the limit together.
        val sending = d.model.value.media.uploads.count { it.status !is UploadStatus.Failed }
        if (ownPosts(d).size + sending >= MAX_POSTS && !deleteMedia(name)) return false
        val rooms = known.shuffled(random).take(random.nextInt(1, 3)).toSet()
        val bytes = jpeg(20_000 + step, 640, 480, step)
        val upload = try {
            d.post(file(bytes), MediaKind.KIND_PHOTO, rooms, 1.hours, notify = false)
        } catch (e: ClientError.Limit) {
            return false
        }
        posts += Post(bytes.digest(), rooms, name, upload, step)
        say("$name posts ${bytes.digest().take(6)} to ${rooms.size} rooms")
        return true
    }

    private suspend fun cancelUpload(): Boolean {
        if (!cut) return false
        val name = anyDevice()
        val d = dev(name)
        val open = d.model.value.media.uploads.map { it.id }.toSet()
        val post = posts.filter { it.device == name && it.state == PostState.Live && it.upload in open }.randomOrNull(random) ?: return false
        try {
            d.cancelUpload(post.upload)
            post.state = PostState.Cancelled
        } catch (e: ClientError) {
            post.state = PostState.Unknown
        }
        say("$name cancels the upload of ${post.digest.take(6)}: ${post.state}")
        return true
    }

    private suspend fun cancelAccountRow(): Boolean {
        val name = anyDevice()
        val d = dev(name)
        val row = d.model.value.pending.filter { it.kind == PendingKind.Account || it.kind == PendingKind.Avatar }.randomOrNull(random) ?: return false
        try {
            d.cancelPending(row)
        } catch (e: ClientError.NotFound) {
            return false
        } catch (e: ClientError.NotAllowed) {
            if (e.reason != "pending_sent") throw e
            return false
        }
        incognitos.lastOrNull { it.device == name }?.cancelled = true
        say("$name cancels its ${row.kind} row")
        return true
    }

    private suspend fun ownDigest(d: TestDevice, id: MediaId, item: MediaItem): String? = digests[id] ?: try {
        withContext(Dispatchers.IO) { d.openMedia(item.ref).source.buffer().readByteArray() }.digest().also { digests[id] = it }
    } catch (e: ClientError) {
        null
    }

    private suspend fun deleteMedia(name: String = anyDevice()): Boolean {
        val d = dev(name)
        val own = d.model.value.media.items.values.flatten().filter { it.owner == annId }.distinctBy { it.ref.id }
        val candidates = posts.filter { it.device == name && it.state == PostState.Live }
        if (candidates.isEmpty() || own.isEmpty()) return false
        val post = candidates.random(random)
        for (item in own) {
            if (ownDigest(d, item.ref.id, item) == post.digest) {
                try {
                    d.deleteMedia(item.ref.id)
                } catch (e: ClientError) {
                    return false
                }
                post.state = PostState.Deleted
                say("$name deletes ${post.digest.take(6)}")
                return true
            }
        }
        return false
    }

    private suspend fun stick(): Boolean {
        val name = anyDevice()
        val d = dev(name)
        val room = roomsOf(d).randomOrNull(random) ?: return false
        if (stickers.count { it.room == room && it.state == PostState.Live } >= STICKERS_LIVE_MAX) return false
        val made = d.stick(room, friendId, note("s$step"))
        stickers += Sticked(name, room, made.id, step)
        say("$name sticks ${made.id.hex().take(6)} in ${room.hex().take(6)}")
        return true
    }

    private suspend fun tear(): Boolean {
        val name = anyDevice()
        val d = dev(name)
        val sticker = stickers.filter { it.device == name && it.state == PostState.Live }.randomOrNull(random) ?: return false
        val stack = d.model.value.stickerStacks(sticker.room)[friendId] ?: return false
        if (stack.shown.lastOrNull()?.sticker?.id != sticker.id) return false
        try {
            d.tear(sticker.room, friendId, StickerId(sticker.id))
        } catch (e: ClientError.NotAllowed) {
            if (e.reason != "sticker_not_top") throw e
            return false
        }
        sticker.state = PostState.Deleted
        say("$name tears ${sticker.id.hex().take(6)}")
        return true
    }

    private suspend fun friendInvite(): Boolean {
        if (cut) return false
        val room = friend.createRoom("R$step")
        invites += Invite(room, friend.invite(room, maxUses = 1, ttl = 1.days))
        say("friend makes room ${room.hex().take(6)} and an invite")
        return true
    }

    private suspend fun join(): Boolean {
        val invite = invites.filter { it.state == null }.randomOrNull(random) ?: return false
        val name = anyDevice()
        when (dev(name).join(invite.link)) {
            is JoinResult.Joined -> invite.state = JoinState.Done
            JoinResult.Remembered -> invite.state = JoinState.Waiting
        }
        invite.device = name
        say("$name joins ${invite.room.hex().take(6)}: ${invite.state}")
        return true
    }

    private suspend fun cancelJoin(): Boolean {
        if (!cut) return false
        val invite = invites.filter { it.state == JoinState.Waiting }.randomOrNull(random) ?: return false
        val d = dev(checkNotNull(invite.device))
        val waiting = d.model.value.pending.any { (it.target as? PendingTarget.Join)?.link == invite.link }
        if (!waiting) {
            invite.state = JoinState.Done
            say("${invite.device} finds the join of ${invite.room.hex().take(6)} done")
            return true
        }
        d.cancelJoin(invite.link)
        invite.state = if (invite.attempted) JoinState.Unknown else JoinState.Cancelled
        say("${invite.device} cancels the join of ${invite.room.hex().take(6)}: ${invite.state}")
        return true
    }

    private suspend fun toggleCut(): Boolean {
        cut = !cut
        harness.setOffline(cut)
        if (!cut) {
            for (d in devices.values + friend) {
                d.core.setNetwork(Network(available = false, metered = false))
                d.core.setNetwork(Network(available = true, metered = false))
            }
            invites.forEach { it.attempted = true }
        }
        say(if (cut) "network cut" else "network back")
        return true
    }

    private suspend fun deviceNetwork(): Boolean {
        val name = anyDevice()
        val up = dev(name).model.value.connection == Connection.NoNetwork
        dev(name).core.setNetwork(Network(available = up, metered = false))
        say("$name network ${if (up) "up" else "down"}")
        return true
    }

    // A kill loses what sync.pb did not hold yet (SYNC_WRITE_DELAY), so with no file the rooms come back only from
    // ListRooms, which an offline device cannot call.
    private suspend fun reopen(name: String, old: TestDevice, roomsOnDisk: Boolean = true) {
        val fresh = harness.device(name, home = old.home)
        devices[name] = fresh
        fresh.awaitModel(30.seconds) { it.me != null && (it.rooms.isNotEmpty() || !roomsOnDisk) }
    }

    private suspend fun kill(): Boolean {
        val name = anyDevice()
        val old = dev(name)
        old.kill()
        reopen(name, old, roomsOnDisk = File(old.home.dir, "sync.pb").exists())
        say("$name killed and started again")
        return true
    }

    private suspend fun restart(): Boolean {
        val name = anyDevice()
        val old = dev(name)
        old.stop()
        reopen(name, old)
        say("$name restarted")
        return true
    }

    private suspend fun friendCardEdit(): Boolean {
        friendCard = "fr$step"
        friend.editAccount(null) { it.copy(main_card = Card(name = friendCard)) }
        say("friend edits its card")
        return true
    }

    private suspend fun settle() {
        if (cut) {
            cut = false
            harness.setOffline(false)
        }
        for (d in devices.values + friend) d.core.setNetwork(Network(available = true, metered = false))
        for (name in devices.keys) giveUpRefusedPosts(name)
        for (d in devices.values + friend) quietOrReport(d)
    }

    // A post refused with all places taken stays as a failed row until the person acts on it.
    private suspend fun giveUpRefusedPosts(name: String) {
        val d = dev(name)
        quietOrReport(d) { it.refusedAtPostLimit() }
        for (row in d.model.value.pending.filter { it.refusedAtPostLimit() }) {
            val id = (row.target as PendingTarget.Upload).id
            val post = posts.single { it.device == name && it.upload == id }
            d.cancelUpload(id)
            post.state = PostState.Cancelled
            refused++
            say("$name gives up the refused ${post.digest.take(6)}")
        }
    }

    private suspend fun quietOrReport(d: TestDevice, settled: (PendingWrite) -> Boolean = { false }) {
        try {
            quiet(d, settled)
        } catch (e: TimeoutCancellationException) {
            val model = d.model.value
            throw AssertionError("device never settled: connection=${model.connection} pending=${model.pending}", e)
        }
    }

    private suspend fun eventually(what: String, timeout: Duration = 90.seconds, check: suspend () -> List<String>) {
        var problems = check()
        try {
            withTimeout(timeout) {
                while (problems.isNotEmpty()) {
                    change(1.seconds)
                    problems = check()
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError("$what:\n" + problems.joinToString("\n"), e)
        }
    }

    private suspend fun oracle() {
        val fresh = harness.device("fresh").also { this.fresh = it }
        fresh.joinAccountOf(dev("phone"))
        fresh.awaitModel(SLOW) { it.me?.devices?.size == 3 && it.me?.content != null }
        for (d in devices.values + friend) quietOrReport(d)
        quiet(fresh)
        var server = checkNotNull(fresh.model.value.me).content
        eventually("account values", 30.seconds) {
            fieldProblems(server, fresh).also { if (it.isNotEmpty()) server = checkNotNull(fresh.model.value.me).content }
        }
        eventually("incognito") { incognitoProblems(server) }
        eventually("cards") { cardProblems(server) }
        eventually("posts") { postProblems(fresh) }
        postAfterPairing(fresh)
        eventually("stickers") { stickerProblems() }
        eventually("joins") { joinProblems() }
        val postStates = posts.groupingBy { it.state }.eachCount()
        val stickerStates = stickers.groupingBy { it.state }.eachCount()
        val joinStates = invites.groupingBy { it.state }.eachCount()
        println("chaos seed=$SEED steps=$STEPS edits=${edits.size} posts=$postStates refused=$refused stickers=$stickerStates joins=$joinStates")
    }

    private fun fieldProblems(server: AccountContent, fresh: TestDevice): List<String> {
        val problems = mutableListOf<String>()
        for (field in edits.map { it.field }.distinct()) {
            val stored = field.read(server)
            val written = edits.filter { it.field == field }
            if (stored != initial.let(field::read) && written.none { it.value == stored }) problems += "$field: the server holds a value nobody wrote"
            for (name in devices.keys) {
                val last = written.lastOrNull { it.device == name } ?: continue
                val landedOverIt = edits.any { it.device != name }
                if (last.value != stored && !last.seen && !landedOverIt && last.value != last.base) {
                    val ledger = written.map { "${it.device}@${it.step}=${it.value.brief()} over ${it.stored.brief()}${if (it.seen) "(seen)" else ""}" }
                    val history = trail.filter { Regex("$field|Account row|killed|restarted|network").containsMatchIn(it) }.takeLast(30)
                    problems += "$field: last edit of $name (step ${last.step}) is not on the server and nobody overwrote it knowingly; " +
                        "server=${stored.brief()} last=${last.value.brief()} edits=$ledger\nhistory:\n${history.joinToString("\n")}"
                }
                val shown = checkNotNull(dev(name).model.value.me).content
                if (field.read(shown) != stored) problems += "$field: $name shows another value than the server holds"
            }
            val own = checkNotNull(fresh.model.value.me).content
            if (field.read(own) != stored) problems += "$field: the fresh device reads another value"
        }
        return problems
    }

    private fun incognitoProblems(server: AccountContent): List<String> {
        if (incognitos.isEmpty()) return emptyList()
        val last = if (incognitos.any { it.cancelled }) {
            incognitos.map { it.value }
        } else {
            devices.keys.mapNotNull { name -> incognitos.lastOrNull { it.device == name }?.value }
        }
        val problems = mutableListOf<String>()
        if (server.incognito !in last && server.incognito != initial.incognito) {
            val history = trail.filter { Regex("incognito|Account row|killed|restarted|network").containsMatchIn(it) }.takeLast(40)
            problems += "incognito ${server.incognito} is no device's last edit $last; history:\n${history.joinToString("\n")}"
        }
        for (name in devices.keys) {
            val shown = checkNotNull(dev(name).model.value.me).content.incognito
            if (shown != server.incognito) problems += "$name shows incognito $shown, the server holds ${server.incognito}"
        }
        return problems
    }

    private fun cardProblems(server: AccountContent): List<String> {
        val problems = mutableListOf<String>()
        val rooms = (listOf(home) + invites.filter { it.state == JoinState.Done || it.state == JoinState.Waiting }.map { it.room }).distinct()
        for (room in rooms) {
            val wanted = cardFor(server, room)
            val seen = friend.model.value.cards[room]?.get(annId)?.card
            if (seen?.name != wanted.name) problems += "friend sees the card name ${seen?.name} of ${room.hex().take(6)}, the server holds ${wanted.name}"
            if (seen?.incognito != wanted.incognito) {
                problems += "friend sees incognito ${seen?.incognito} in ${room.hex().take(6)}, the server holds ${wanted.incognito}"
            }
            for (name in devices.keys) {
                val card = dev(name).model.value.cards[room]?.get(friendId)?.card
                if (room == home && card?.name != friendCard) problems += "$name sees the friend's card ${card?.name}, it holds $friendCard"
            }
        }
        return problems
    }

    private val seenDigests = mutableMapOf<MediaId, String>()

    private suspend fun postProblems(fresh: TestDevice): List<String> {
        val problems = mutableListOf<String>()
        val rooms = (listOf(home) + invites.filter { it.state == JoinState.Done || it.state == JoinState.Waiting }.map { it.room }).distinct()
        for (room in rooms) {
            val items = friend.model.value.media.items[room].orEmpty().filter { it.owner == annId }
            val actual = mutableSetOf<String>()
            for (item in items) {
                val digest = seenDigests[item.ref.id] ?: try {
                    withContext(Dispatchers.IO) { friend.openMedia(item.ref).source.buffer().readByteArray() }.digest().also { seenDigests[item.ref.id] = it }
                } catch (e: ClientError) {
                    problems += "friend cannot open ${item.ref.id}: $e"
                    continue
                }
                actual += digest
            }
            val here = posts.filter { room in it.rooms }
            val live = here.filter { it.state == PostState.Live }.map { it.digest }.toSet()
            val maybe = here.filter { it.state == PostState.Unknown }.map { it.digest }.toSet()
            val gone = here.filter { it.state == PostState.Cancelled || it.state == PostState.Deleted }.map { it.digest }.toSet()
            for (missing in live - actual) problems += "post $missing is not in ${room.hex().take(6)} for the friend"
            for (extra in actual.intersect(gone)) problems += "cancelled or deleted post $extra is in ${room.hex().take(6)}"
            for (stray in actual - live - maybe - gone) problems += "unknown post $stray is in ${room.hex().take(6)}"
            if (fresh.model.value.rooms.none { it.id == room && !it.joining }) problems += "the fresh device has not got ${room.hex().take(6)}"
            val own = fresh.model.value.media.items[room].orEmpty().filter { it.owner == annId }.map { it.ref.id }.toSet()
            val stray = own - items.map { it.ref.id }.toSet()
            if (stray.isNotEmpty()) problems += "the fresh device lists ${stray.size} posts in ${room.hex().take(6)} that the friend does not"
        }
        return problems
    }

    private fun ownPosts(d: TestDevice): Set<MediaId> =
        d.model.value.media.items.values.flatten().filter { it.owner == annId }.mapTo(mutableSetOf()) { it.ref.id }

    private suspend fun freeAPlace(fresh: TestDevice) {
        val phone = dev("phone")
        val extra = ownPosts(phone).drop(MAX_POSTS - 1).toSet()
        for (id in extra) phone.deleteMedia(id)
        eventually("a place for one more post") {
            listOf("phone" to phone, "fresh" to fresh)
                .filter { (_, d) -> ownPosts(d).any { it in extra } }
                .map { (who, _) -> "$who still lists a deleted post" }
        }
    }

    private suspend fun postAfterPairing(fresh: TestDevice) {
        freeAPlace(fresh)
        val rooms = roomsOf(dev("phone")).filter { room -> fresh.model.value.rooms.any { it.id == room && !it.joining } }.toSet()
        fun count(room: RoomId) = fresh.model.value.media.items[room].orEmpty().count { it.owner == annId }
        val before = rooms.associateWith(::count)
        dev("phone").post(file(jpeg(40_000, 640, 480, 7)), MediaKind.KIND_PHOTO, rooms, 1.hours, notify = false)
        eventually("a post made after the pairing") {
            rooms.filter { count(it) <= before.getValue(it) }.map { "the fresh device lists ${count(it)} own posts in ${it.hex().take(6)}, as before the post" }
        }
    }

    private fun stickerProblems(): List<String> {
        val problems = mutableListOf<String>()
        val rooms = (listOf(home) + invites.filter { it.state == JoinState.Done || it.state == JoinState.Waiting }.map { it.room }).distinct()
        for (room in rooms) {
            val here = stickers.filter { it.room == room }
            val live = here.filter { it.state == PostState.Live }.map { it.id }.toSet()
            val gone = here.filter { it.state == PostState.Deleted }.map { it.id }.toSet()
            val maybe = here.filter { it.state == PostState.Unknown }.map { it.id }.toSet()
            val viewers = mapOf("friend" to friend) + devices
            for ((who, viewer) in viewers) {
                val stack = viewer.model.value.stickerStacks(room)[friendId]
                val actual = (stack?.shown.orEmpty() + stack?.waiting.orEmpty()).filter { it.author == annId }.map { it.sticker.id }.toSet()
                for (missing in live - actual) problems += "$who misses sticker ${missing.hex().take(6)} in ${room.hex().take(6)}"
                for (extra in actual.intersect(gone)) problems += "$who still shows torn sticker ${extra.hex().take(6)} in ${room.hex().take(6)}"
                for (stray in actual - live - maybe - gone) problems += "$who shows unknown sticker ${stray.hex().take(6)} in ${room.hex().take(6)}"
            }
        }
        return problems
    }

    private fun joinProblems(): List<String> {
        val problems = mutableListOf<String>()
        for (invite in invites) {
            val expected = invite.state == JoinState.Done || invite.state == JoinState.Waiting
            val unused = invite.state == null
            if (unused || invite.state == JoinState.Unknown) continue
            val tag = "${invite.room.hex().take(6)} (${invite.state} on ${invite.device})"
            for ((who, d) in devices) {
                val joined = invite.room in roomsOf(d)
                if (joined != expected) problems += "$who ${if (joined) "joined" else "is not in"} $tag"
            }
            val members = friend.model.value.rooms.firstOrNull { it.id == invite.room }?.members.orEmpty().filter { !it.gone }.map { it.account }
            if ((annId in members) != expected) problems += "the friend's room $tag ${if (annId in members) "holds" else "lacks"} the person"
        }
        if (problems.isNotEmpty()) problems += "history:\n" + trail.filter { Regex("join|network|killed|restarted").containsMatchIn(it) }.joinToString("\n")
        return problems
    }
}

class OfflineChaosTest {
    @Test
    fun twoDevicesAndAFriendLoseNothingToCutsKillsAndCancels() = scenario(25.minutes) {
        withContext(Dispatchers.Default) { Chaos(harness).run() }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
