package app.fresence.desktop.tileagent

import app.fresence.desktop.killTree
import app.fresence.model.scene.TileAgentModel
import app.fresence.model.scene.TileAgentModels
import kotlinx.serialization.SerialName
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
private const val FAMILY = "sol"
private const val EFFORT = "high"
private val EFFORTS = listOf("low", "medium", EFFORT, "xhigh", "max")
private val catalogFormat = Json { ignoreUnknownKeys = true }

@Serializable
private class Catalog(val models: List<Model>)

@Serializable
private class Level(val effort: String)

@Serializable
private class Model(
    val slug: String,
    val priority: Int,
    val visibility: String,
    @SerialName("display_name") val name: String = slug,
    @SerialName("supported_reasoning_levels") val levels: List<Level> = emptyList(),
)

/** From the catalog Codex itself keeps, where the lowest `priority` is the newest; only the effort when it cannot be read. */
internal fun codexModels(program: Path): TileAgentModels {
    val listed = readCatalog(program).filter { it.visibility == "list" }.sortedBy { it.priority }
    val newest = listed.distinctBy { it.slug.substringAfterLast('-') }.toSet()
    val models = listed.map { model ->
        val efforts = model.levels.map { it.effort }.filter { it in EFFORTS }.ifEmpty { EFFORTS }
        TileAgentModel(model.slug, model.name, efforts, more = model !in newest)
    }
    return TileAgentModels(models, listed.firstOrNull { it.slug.substringAfterLast('-') == FAMILY }?.slug, EFFORT)
}

private fun readCatalog(program: Path): List<Model> {
    val printed = createTempFile("catalog")
    return try {
        val process = ProcessBuilder(program.toString(), "debug", "models")
            .directory(printed.parent.toFile())
            .redirectOutput(printed.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        process.outputStream.close()
        if (!process.waitFor(CATALOG_SECONDS, TimeUnit.SECONDS)) {
            killTree(process)
            return emptyList()
        }
        catalogFormat.decodeFromString<Catalog>(printed.readText()).models
    } catch (_: IOException) {
        emptyList()
    } catch (_: SerializationException) {
        emptyList()
    } finally {
        printed.deleteIfExists()
    }
}
