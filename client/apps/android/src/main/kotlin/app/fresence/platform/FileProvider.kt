package app.fresence.platform

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.days

private const val OUTGOING_DIR = "outgoing"
private val OUTGOING_KEPT_FOR = 1.days

fun fileProviderAuthority(context: Context): String = "${context.packageName}.files"

// A take is held in memory only, so a file a screen may still hold was made by this process.
private val madeByThisProcess: MutableSet<File> = ConcurrentHashMap.newKeySet()

fun outgoingDir(context: Context): File = File(context.cacheDir, OUTGOING_DIR)

fun newOutgoingFile(context: Context, prefix: String, suffix: String): File = createOutgoingFile(outgoingDir(context), prefix, suffix)

internal fun createOutgoingFile(dir: File, prefix: String, suffix: String): File {
    dir.mkdirs()
    val stale = System.currentTimeMillis() - OUTGOING_KEPT_FOR.inWholeMilliseconds
    dir.listFiles()?.filter { it !in madeByThisProcess && it.lastModified() < stale }?.forEach { it.delete() }
    return File.createTempFile(prefix, suffix, dir).also(madeByThisProcess::add)
}
