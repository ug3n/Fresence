package app.fresence.client.store

import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Logger
import app.fresence.protocol.decodeUntrusted
import fresence.local.v1.Config
import fresence.local.v1.RemovalReason
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.crypto.SecretKey

private val oldFile = Regex("""(config\.json|state|core-state)(\.(new|bak|broken(-\d+)?))?|outbox|photos|clips""")
internal const val UPLOAD_DIR = "uploads"
internal const val JOURNAL = "-journal"
private const val CONFIG_PB = "config.pb"
private const val MOVING_DIR = "lost.moving"

// Every file sealed with the state key. eraseAccount deletes the ones of the account in this order.
internal enum class SealedFile(val fileName: String, val context: String, val ofAccount: Boolean = true) {
    Sync("sync.pb", "fresence/sync/v1"),
    Outbox("outbox.pb", "fresence/outbox/v1"),
    Mls("mls.db", "fresence/mls/v1"),
    Pushed("pushed.pb", "fresence/pushed/v1"),

    // Last of the account's: an erase of a left server's account that dies halfway is redone while the keys name the account.
    Keys("keys.pb", "fresence/keys/v1"),
    Server("server.pb", "fresence/server/v1", ofAccount = false),
}

class Stores(
    val config: ConfigStore,
    val keys: KeyStore,
    val server: ServerStore,
    val sync: SyncStore,
    val outbox: OutboxStore,
    val pushed: PushedStore,
    val mls: MlsStore,
    val dir: File,
) {
    /** The directory is free for the next core once this returns. */
    suspend fun close() = withContext(NonCancellable) {
        config.close()
        server.close()
        sync.close()
        outbox.close()
        pushed.close()
        keys.close()
        mls.close()
    }

    companion object {
        // Throws NewerDataException over the data of a newer release and writes nothing.
        fun requireReadable(dir: File, log: Logger) = MlsStore.requireReadable(File(dir, SealedFile.Mls.fileName), log)

        // key: the state key of the platform (Android Keystore fresence_state, desktop keyring). oldIn: other
        // directories where the old client kept files (Android filesDir and cacheDir, desktop config and cache dirs).
        fun open(
            env: CoreEnv,
            dir: File,
            oldIn: List<File> = emptyList(),
            mediaDir: File? = null,
            copiesDir: File? = null,
            afterMlsWrite: () -> Unit = {},
            key: () -> SecretKey,
        ): Stores {
            requireReadable(dir, env.log)
            ownerDirectory(dir, env.log)
            finishRemoval(dir, mediaDir, copiesDir)
            removeOldFiles(env, listOf(dir) + oldIn)
            fun path(sealed: SealedFile) = File(dir, sealed.fileName)
            fun cipher(sealed: SealedFile) = AesGcmCipher(sealed.context.encodeToByteArray(), key)
            fun store(sealed: SealedFile) = FileStateStore(path(sealed), cipher(sealed), env.log)
            return Stores(
                config = ConfigStore(env, File(dir, CONFIG_PB)),
                keys = KeyStore(env, store(SealedFile.Keys)),
                server = ServerStore(env, store(SealedFile.Server)),
                sync = SyncStore(env, store(SealedFile.Sync)),
                outbox = OutboxStore(env, store(SealedFile.Outbox)),
                pushed = PushedStore(env, store(SealedFile.Pushed)),
                mls = MlsStore(path(SealedFile.Mls), cipher(SealedFile.Mls), env.log, afterMlsWrite),
                dir = dir,
            )
        }

        fun holdsSealedState(dir: File): Boolean = SealedFile.entries.any { File(dir, it.fileName).exists() }

        // The next Core in dir starts with no account while its state key is lost. Nothing is deleted: the files move into a
        // lost-N directory of their own and open again from there with the key back. MOVING_DIR exists from the decision
        // to the last move, and a start that finds it finishes the move before it asks for a key. linking is written before
        // MOVING_DIR, so that start opens on the choice made here.
        fun setAsideSealed(dir: File, log: Logger, linking: Boolean, mediaDir: File? = null, copiesDir: File? = null, afterMove: () -> Unit = {}) {
            rewriteConfig(File(dir, CONFIG_PB)) { it.copy(linking = linking) }
            Files.createDirectories(File(dir, MOVING_DIR).toPath())
            finishSettingAside(dir, log, mediaDir, copiesDir, afterMove)
        }

        // Throws at the first file that does not move and leaves the rest for the next call.
        fun finishSettingAside(dir: File, log: Logger, mediaDir: File? = null, copiesDir: File? = null, afterMove: () -> Unit = {}) {
            val moving = File(dir, MOVING_DIR)
            if (!moving.exists()) return
            finishRemoval(dir, mediaDir, copiesDir)
            rewriteConfig(File(dir, CONFIG_PB)) { it.copy(removed = RemovalReason.REMOVAL_REASON_UNSPECIFIED) }
            forgetAccount(File(dir, CONFIG_PB))
            val sealed = SealedFile.entries.map { it.fileName } + (SealedFile.Mls.fileName + JOURNAL) + UPLOAD_DIR
            sealed.map { File(dir, it) }.filter(File::exists).forEach {
                Files.move(it.toPath(), File(moving, it.name).toPath(), StandardCopyOption.ATOMIC_MOVE)
                afterMove()
            }
            val kept = generateSequence(1) { it + 1 }.map { File(dir, "lost-$it") }.first { !it.exists() }
            Files.move(moving.toPath(), kept.toPath(), StandardCopyOption.ATOMIC_MOVE)
            log.warn("store_sealed_set_aside", "dir" to kept.name)
        }

        // After the account is gone: the next Core in dir starts with no account and keeps the chosen server and the device
        // config, except what forgetAccount clears. mediaDir is the CorePlatform one, copiesDir holds what the host copied
        // out for other apps to read.
        fun eraseAccount(dir: File, mediaDir: File? = null, copiesDir: File? = null) {
            forgetAccount(File(dir, CONFIG_PB))
            File(dir, UPLOAD_DIR).deleteRecursively()
            mediaDir?.deleteRecursively()
            copiesDir?.deleteRecursively()
            val files = dir.listFiles().orEmpty()
            SealedFile.entries.filter { it.ofAccount }.forEach { sealed ->
                files.filter { it.name.isFileOf(sealed) }.forEach { it.delete() }
            }
        }

        private fun finishRemoval(dir: File, mediaDir: File?, copiesDir: File?) {
            val removed = configIn(File(dir, CONFIG_PB))?.removed ?: return
            if (removed != RemovalReason.REMOVAL_REASON_UNSPECIFIED) eraseAccount(dir, mediaDir, copiesDir)
        }

        // Its own name, a pending or set aside copy of it, and the journals of the database.
        private fun String.isFileOf(sealed: SealedFile) = this == sealed.fileName ||
            startsWith("${sealed.fileName}.") ||
            startsWith("${sealed.fileName}-")

        // The next account on this device has not had a friend or a room, and nobody let programs read it.
        private fun forgetAccount(file: File) = rewriteConfig(file) {
            it.copy(local_api = false, samples_gone = false, first_room_made = false, first_room = "", chosen_name = "", chosen_set = 0).withoutAsks()
        }

        private fun Config.withoutAsks() = copy(ask_drafts = emptyMap(), answered_asks = emptyList(), asks_since_ms = 0)

        private fun rewriteConfig(file: File, change: (Config) -> Config) {
            val config = configIn(file) ?: return
            val changed = change(config)
            if (changed != config) AtomicFile(file).write(Config.ADAPTER.encode(changed))
        }

        private fun configIn(file: File): Config? = try {
            AtomicFile(file).read()?.let(Config.ADAPTER::decodeUntrusted) ?: Config()
        } catch (_: IOException) {
            null
        }

        private fun removeOldFiles(env: CoreEnv, dirs: List<File>) {
            val removed = dirs.distinct().flatMap { it.listFiles { f -> oldFile.matches(f.name) }.orEmpty().toList() }
                .filter { it.deleteRecursively() }
            if (removed.isNotEmpty()) env.log.info("store_old_files_removed", "files" to removed.map { it.name }.sorted().joinToString(","))
        }
    }
}
