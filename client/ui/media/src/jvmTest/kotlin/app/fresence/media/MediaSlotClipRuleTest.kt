package app.fresence.media

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

// Rule MEDIA_CLIP_ONLY_IN_MEDIA_SLOT: a host of media (tile, ringed tile, posts-row thumb, pill, tileless, viewer) clips the
// media through `mediaSlot` only, so the shape drawn at rest is the shape the flight reads. A `clip(` in a host file is
// either allowlisted below as a non-media surface or a violation.
class MediaSlotClipRuleTest {
    private val card = "../../ui/card/src/commonMain/kotlin/app/fresence/card/tile"
    private val media = "../../ui/card/src/commonMain/kotlin/app/fresence/card/media"
    private val ui = "../../ui/screens/src/commonMain/kotlin/app/fresence/ui"

    private val hosts = listOf(
        "$media/MediaStage.kt",
        "$media/MediaScreenHost.kt",
        "$media/MediaFlight.kt",
        "$media/OpenMediaViewer.kt",
        "$card/PhotoTile.kt",
        "$card/StageRim.kt",
        "$card/Tiles.kt",
        "$ui/media/PostMenu.kt",
        "$ui/media/PostLayer.kt",
        "$ui/rooms/FreshPill.kt",
        "$ui/rooms/PersonCard.kt",
        "$ui/rooms/TilelessViewer.kt",
    )

    private val notMedia = mapOf(
        "Tiles.kt" to listOf("matchParentSize().clip(shape.outline()).opensTile("),
        "PostMenu.kt" to listOf("modifier.clip(PostThumbSlot).background(colors.errorContainer)"),
        "FreshPill.kt" to listOf(".clip(CircleShape)"),
    )

    private val clipCall = Regex("""\.clip\(""")

    @Test
    fun aHostClipsItsMediaOnlyThroughMediaSlot() {
        val offenders = hosts.flatMap { path ->
            val file = File(path)
            val allowed = notMedia[file.name].orEmpty()
            file.readLines().withIndex().filter { (_, line) ->
                !line.trimStart().startsWith("//") && clipCall.containsMatchIn(line) && allowed.none { line.contains(it) }
            }.map { "${file.name}:${it.index + 1}: ${it.value.trim()}" }
        }
        assertTrue(offenders.isEmpty(), "MEDIA_CLIP_ONLY_IN_MEDIA_SLOT: clip the media with Modifier.mediaSlot, not clip(): $offenders")
    }

    @Test
    fun theScanSeesTheHostFilesAndTheirSlots() {
        hosts.forEach { assertTrue(File(it).isFile, "$it is not a file: the working directory of the test is not the module") }
        assertTrue(hosts.count { File(it).readText().contains("mediaSlot(") } >= 5, "the hosts no longer declare their shapes by mediaSlot")
    }
}
