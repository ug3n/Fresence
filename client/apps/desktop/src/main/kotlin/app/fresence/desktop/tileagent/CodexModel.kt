package app.fresence.desktop.tileagent

import app.fresence.desktop.killTree
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.readText

private const val CATALOG_SECONDS = 10L
private const val FAMILY = "-sol"
private val catalogFormat = Json { ignoreUnknownKeys = true }

@Serializable
private class Catalog(val models: List<Model>)

@Serializable
private class Model(val slug: String, val priority: Int, val visibility: String)

/** The newest model of the family a run takes, from the catalog Codex itself keeps; the lowest `priority` is the newest. */
internal fun codexModel(program: Path, directory: Path): String? {
    val printed = createTempFile(directory, "catalog")
    return try {
        val process = ProcessBuilder(program.toString(), "debug", "models")
            .directory(directory.toFile())
            .redirectOutput(printed.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        process.outputStream.close()
        if (!process.waitFor(CATALOG_SECONDS, TimeUnit.SECONDS)) {
            killTree(process)
            return null
        }
        catalogFormat.decodeFromString<Catalog>(printed.readText()).models
            .filter { it.visibility == "list" && it.slug.endsWith(FAMILY) }
            .minByOrNull { it.priority }
            ?.slug
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    } finally {
        printed.deleteIfExists()
    }
}
