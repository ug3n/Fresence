package app.fresence.client

import app.fresence.model.AccountId
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assume.assumeTrue
import org.junit.Before
import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val APP_ID = "app.fresence.dev"
private val NOTICE_TIMEOUT = 120.seconds
private const val SETTLE_SECONDS = 10

// The server sends a device at most one wake per 30 seconds.
private val PUSH_SPACING = 30.seconds

private enum class Away { HOME, LOCKED, KILLED, SWIPED, STOPPED }

private data class Outcome(val away: Away, val kind: String, val seconds: Long?, val pushed: Boolean, val stopped: Boolean)

// The phone of ANDROID_SERIAL driven through tools/run/android, so its lock is respected.
private class Phone(private val repo: File) {
    fun android(vararg args: String): String {
        val process = ProcessBuilder(listOf(File(repo, "tools/run/android").path) + args)
            .directory(repo)
            .redirectErrorStream(true)
            .also { it.environment().remove("TMPDIR") }
            .start()
        val out = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "tools/run/android ${args.joinToString(" ")} failed: $out" }
        return out
    }

    fun shell(command: String): String = android("adb", "shell", command)

    fun open() {
        shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")
        shell("monkey -p $APP_ID -c android.intent.category.LAUNCHER 1")
    }

    fun leave(away: Away) {
        when (away) {
            Away.HOME -> shell("input keyevent HOME")
            Away.LOCKED -> shell("input keyevent HOME; input keyevent KEYCODE_SLEEP")
            Away.KILLED -> {
                shell("input keyevent HOME; su 0 am stop-service -n $APP_ID/app.fresence.service.PresenceService; true")
                shell("sleep 2; su 0 kill -9 $(pidof $APP_ID)")
            }
            Away.SWIPED -> {
                val (w, h) = Regex("""(\d+)x(\d+)""").findAll(shell("wm size")).last().destructured.let { (w, h) -> w.toInt() to h.toInt() }
                shell("input keyevent KEYCODE_APP_SWITCH; sleep 1.5; input swipe ${w / 2} ${h / 2} ${w / 2} ${h / 20} 200; sleep 1.5; input keyevent HOME")
            }
            Away.STOPPED -> shell("input keyevent HOME; am force-stop $APP_ID")
        }
    }

    fun stopped(): Boolean = shell("pidof $APP_ID || true").isBlank()

    fun notified(tag: String): Boolean = shell("dumpsys notification --noredact | grep 'pkg=$APP_ID' | grep -c 'tag=$tag' || true").trim() != "0"

    // push_wake_synced lands only after the sync, often after the notification; a process started for FCM shows sooner.
    // HyperOS adbd logs every shell command, so the brackets keep this grep from matching its own line.
    fun wake(): String = shell("logcat -b all -d | grep -m1 '[p]ush_wake_synced' || true").trim()

    fun pushed(): Boolean = shell("logcat -b all -d | grep -cE '[p]ush_wake_synced|am_proc_start.*[F]irebaseInstanceIdReceiver' || true").trim() != "0"
}

private fun photo(): LocalFile {
    val file = File.createTempFile("push-stand", ".jpg").apply { deleteOnExit() }
    file.writeBytes(byteArrayOf(-1, -40, -1, -64, 0, 17, 8, 1, -32, 2, -128, 3, 1, 34, 0, 2, 17, 1) + ByteArray(10_000))
    return LocalFile(file.path)
}

private fun sticker(text: String) =
    Sticker(paper = Paper.PAPER_YELLOW, items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(text, 100, 400, 150))))

// A sender on a stand posts a notified photo and sticks a sticker while the app on a phone is in the background,
// locked, killed by the system or swiped away, and reads whether the phone showed each notification and whether a push woke it.
// Needs FRESENCE_STAND_URL, FRESENCE_STAND_PROXY and ANDROID_SERIAL.
class PushStandTest {
    @Before
    fun onlyWithAPhone() = assumeTrue(ExternalStand.fromEnv() != null && System.getenv("ANDROID_SERIAL") != null)

    @Test
    fun aNotifiedPhotoAndAStickerReachThePhoneInTheBackground() = scenario(1200.seconds) {
        val harness = NextHarness(stand = ExternalStand.fromEnv())
        harness.start()
        try {
            val run = linked(harness)
            val modes = System.getenv("PUSH_STAND_MODES")?.split(",")?.map { Away.valueOf(it.trim().uppercase()) } ?: Away.entries
            val outcomes = modes.flatMap { away -> listOf("photo", "sticker").map { kind -> run.deliver(away, kind) } }
            for (it in outcomes) {
                val seconds = it.seconds ?: "none"
                println("push_stand_result away=${it.away.name.lowercase()} kind=${it.kind} seconds=$seconds pushed=${it.pushed} stopped=${it.stopped}")
            }
            assertTrue(outcomes.filter { it.away !in setOf(Away.SWIPED, Away.STOPPED) }.all { it.seconds != null }, outcomes.toString())
        } finally {
            harness.close()
        }
    }

    // Hours with the phone locked and untouched; runs outside tools/build/gradle.
    @Test
    fun aDayOfWakes() {
        val hours = System.getenv("PUSH_DAY_HOURS")?.toInt()
        assumeTrue(hours != null)
        val spacing = (System.getenv("PUSH_DAY_MINUTES")?.toInt() ?: 45).minutes
        val log = File(System.getenv("PUSH_DAY_LOG") ?: "push-day.log")
        scenario(checkNotNull(hours).hours + 1.hours) {
            val harness = NextHarness(stand = ExternalStand.fromEnv())
            harness.start()
            try {
                val run = linked(harness)
                withContext(Dispatchers.IO) { run.phone.leave(Away.LOCKED) }
                val until = TimeSource.Monotonic.markNow() + hours.hours
                var posts = 0
                while (until.hasNotPassedNow()) {
                    val next = TimeSource.Monotonic.markNow() + if (posts == 0) PUSH_SPACING else spacing
                    withContext(Dispatchers.IO) { harness.awaitOutside("next post", spacing + 1.minutes, { next.hasPassedNow() }) { it } }
                    val kind = if (posts++ % 2 == 0) "photo" else "sticker"
                    val it = run.observe(Away.LOCKED, kind)
                    val (bucket, wake) = withContext(Dispatchers.IO) {
                        run.phone.shell("am get-standby-bucket $APP_ID").trim() to run.phone.wake()
                    }
                    log.appendText(
                        "push_day_result at=${Instant.now()} kind=$kind seconds=${it.seconds ?: "none"} pushed=${it.pushed} " +
                            "stopped=${it.stopped} bucket=$bucket wake=\"$wake\"\n",
                    )
                }
            } finally {
                harness.close()
            }
        }
    }
}

private suspend fun linked(harness: NextHarness): Delivery {
    val phone = Phone(File(checkNotNull(System.getProperty("fresence.test-env"))).parentFile.parentFile.parentFile)
    val sender = harness.device("Sender").also { it.createAccount("Sender") }
    val room = sender.createRoom("Push ${System.currentTimeMillis()}")
    withContext(Dispatchers.IO) {
        phone.shell("pm grant $APP_ID android.permission.POST_NOTIFICATIONS")
        phone.android("link", sender.invite(room, maxUses = 1, ttl = 1.days))
    }
    val me = checkNotNull(sender.awaitModel { it.me != null }.me).account
    val owner = sender.awaitModel(120.seconds) { m -> m.rooms.single { it.id == room }.members.size == 2 }
        .rooms.single { it.id == room }.members.map { it.account }.single { it != me }
    return Delivery(harness, phone, sender, room, owner)
}

private class Delivery(val harness: NextHarness, val phone: Phone, val sender: TestDevice, val room: RoomId, val owner: AccountId) {
    suspend fun deliver(away: Away, kind: String) = withContext(Dispatchers.IO) {
        phone.open()
        phone.shell("sleep $SETTLE_SECONDS")
        phone.leave(away)
        phone.shell("sleep ${PUSH_SPACING.inWholeSeconds}")
        observe(away, kind)
    }

    suspend fun observe(away: Away, kind: String) = withContext(Dispatchers.IO) {
        val stopped = phone.stopped()
        phone.shell("logcat -b all -c")
        val started = TimeSource.Monotonic.markNow()
        val tag = when (kind) {
            "photo" -> {
                val before = sender.model.value.media.items[room].orEmpty().map { it.ref.id }.toSet()
                sender.post(photo(), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = true)
                sender.awaitModel(60.seconds) { m -> m.media.items[room].orEmpty().any { it.ref.id !in before } }
                    .media.items.getValue(room).first { it.ref.id !in before }.ref.id.bytes.hex()
            }
            else -> sender.stick(room, owner, sticker(away.name)).id.hex()
        }
        val seconds = runCatching { harness.awaitOutside("notification $tag", NOTICE_TIMEOUT, { phone.notified(tag) }) { it } }
            .map { started.elapsedNow().inWholeSeconds }.getOrNull()
        Outcome(away, kind, seconds, phone.pushed(), stopped)
    }
}
