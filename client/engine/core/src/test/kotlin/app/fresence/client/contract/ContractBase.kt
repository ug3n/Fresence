package app.fresence.client.contract

import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.model.StickerId
import fresence.content.v1.Pack
import org.junit.Rule
import org.junit.rules.TestName
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.lang.reflect.UndeclaredThrowableException
import java.util.Collections
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resumeWithException
import kotlin.random.Random
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class Covers(vararg val members: String)

val SLOW = 60.seconds

data class Scene(
    val me: Agent,
    val room: RoomId,
    val friend: AccountId,
    val friendSticksOnMe: suspend () -> Pair<RoomId, StickerId>,
    val recipientMedia: suspend (until: (Set<MediaId>) -> Boolean) -> Set<MediaId>,
)

interface Backend {
    val agentsShareAServer: Boolean

    fun agent(): Agent

    suspend fun scene(): Scene

    fun timePasses(by: Duration)

    fun holdUploads(on: Boolean)

    suspend fun publishPack(pack: Pack): String

    suspend fun close()
}

fun memberName(method: Method): String {
    val name = method.name.substringBefore('-')
    return if (method.parameterCount == 0 && name.length > 3 && name.startsWith("get") && name[3].isUpperCase()) {
        name.substring(3).replaceFirstChar { it.lowercase() }
    } else {
        name
    }
}

abstract class ContractBase {
    protected abstract fun backend(): Backend

    private var built: Backend? = null
    private val called: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    @get:Rule
    val caseName = TestName()

    protected val world: Backend get() = built ?: backend().also { built = it }

    private suspend fun closeWorld() {
        built?.close()
    }

    protected fun contract(block: suspend Agent.() -> Unit) = scenario(180.seconds) {
        try {
            fresh().block()
            verifyCovers()
        } finally {
            closeWorld()
        }
    }

    protected fun sceneCase(block: suspend Scene.() -> Unit) = scenario(240.seconds) {
        try {
            scene().block()
            verifyCovers()
        } finally {
            closeWorld()
        }
    }

    protected fun fresh(): Agent = recorded(world.agent())

    protected suspend fun scene(): Scene = world.scene().let { it.copy(me = recorded(it.me)) }

    protected fun <T> unwrapped(block: () -> T): T = try {
        block()
    } catch (e: UndeclaredThrowableException) {
        throw e.undeclaredThrowable
    }

    protected fun timePasses(by: Duration) = world.timePasses(by)

    private fun recorded(agent: Agent): Agent = Proxy.newProxyInstance(Agent::class.java.classLoader, arrayOf(Agent::class.java)) { _, method, args ->
        called += memberName(method)
        val arguments = args ?: emptyArray()
        try {
            method.invoke(agent, *arguments)
        } catch (e: InvocationTargetException) {
            val continuation = arguments.lastOrNull() as? Continuation<*> ?: throw e.targetException
            @Suppress("UNCHECKED_CAST")
            (continuation as Continuation<Any?>).resumeWithException(e.targetException)
            COROUTINE_SUSPENDED
        }
    } as Agent

    private fun verifyCovers() {
        val declared = javaClass.getMethod(caseName.methodName).getAnnotation(Covers::class.java)?.members?.toSet()
        assertTrue(declared != null, "case ${caseName.methodName} has no @Covers")
        val missed = declared - called
        assertTrue(missed.isEmpty(), "case ${caseName.methodName} declares $missed but never calls them")
    }

    protected suspend fun Agent.signUp(name: String = "Ann") {
        createAccount(name)
        awaitModel(SLOW) { it.session == SessionState.Online && it.me?.content?.main_card?.name == name }
    }

    protected suspend fun Agent.roomNamed(name: String): RoomId {
        val room = createRoom(name)
        awaitModel(SLOW) { m -> m.rooms.any { it.id == room && !it.joining } }
        return room
    }

    protected suspend fun Agent.photo(room: RoomId, ttl: Duration): MediaItem {
        val before = model.value.ownPosts(room).map { it.ref.id }.toSet()
        post(jpegFile(), MediaKind.KIND_PHOTO, setOf(room), ttl, notify = false)
        return awaitModel(SLOW) { m -> m.ownPosts(room).any { it.ref.id !in before } }.ownPosts(room).first { it.ref.id !in before }
    }

    protected fun AppModel.ownPosts(room: RoomId): List<MediaItem> = media.items[room].orEmpty().filter { it.owner == me?.account }

    protected fun jpegFile(): LocalFile {
        val width = 640
        val height = 480
        val head = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8,
            (height shr 8).toByte(), height.toByte(), (width shr 8).toByte(), width.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
        )
        val file = File.createTempFile("fresence-contract", ".jpg").apply { deleteOnExit() }
        file.writeBytes(head + Random(1).nextBytes(20_000 - head.size))
        return LocalFile(file.path)
    }
}
