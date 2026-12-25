package app.fresence.card.builtin

import app.fresence.card.media.RESTING_ARM_TURN
import app.fresence.card.scene.NodeKind
import app.fresence.card.scene.Num
import app.fresence.card.scene.Scene
import app.fresence.card.scene.SceneNode
import app.fresence.card.scene.sceneSpan
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.MUTED_ALPHA
import app.fresence.card.tile.idleMedia
import app.fresence.model.DeviceId
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toWire
import fresence.content.v1.Background
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.Place
import fresence.content.v1.Widget
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val CHAR_WIDTH = 0.55f
private const val EDGE = 0.01f
private const val ANGLE_EDGE = 0.01f
private const val SINCE = 1_000_000_000L
private const val COVER = "https://covers/one.jpg"
private const val NARROW_CELL = 62f
private const val NARROW_GAP = 8f
private const val BAR_GAP = 4f

private val Sizes = listOf(1 to 1, 2 to 1, 3 to 1, 4 to 1, 2 to 2, 3 to 2, 4 to 2, 2 to 4, 3 to 4, 4 to 4)

private fun track(title: String = "Song", art: String = COVER, playing: Boolean = true, timed: Boolean = true) = Media(
    art_url = art,
    artist = "Band",
    kind = MediaKind.MEDIA_KIND_MUSIC,
    playing = playing,
    title = title,
    length = 200.seconds.takeIf { timed }?.toWire(),
    position = 50.seconds.takeIf { timed }?.toWire(),
    position_at = Instant.fromEpochMilliseconds(SINCE).takeIf { timed }?.toWire(),
)

private fun scene(media: Media, cols: Int, rows: Int, textScale: Float = 1f, rtl: Boolean = false) = musicScene(
    media,
    MusicSpace(cols, rows, sceneSpan(cols), sceneSpan(rows), textScale, rtl, candidates = candidates(media, cols, rows, Form.FORM_PLAYER)),
    MusicInks("surfaceContainerHighest", "onSurface"),
    MusicStrings("3:20"),
) { text, _ -> text.length * CHAR_WIDTH }

private fun candidates(media: Media, cols: Int, rows: Int, form: Form) = musicCandidates(
    Widget(place = Place(cols = cols, rows = rows), forms = listOf(form), media = MediaTile(ref = ElementRef(element = MEDIA_ELEMENT))),
    media,
    Instant.fromEpochMilliseconds(SINCE),
)

private fun narrowSpace(media: Media, cols: Int, rows: Int, form: Form = Form.FORM_PLAYER) = MusicSpace(
    cols,
    rows,
    NARROW_CELL * cols + NARROW_GAP * (cols - 1),
    NARROW_CELL * rows + NARROW_GAP * (rows - 1),
    1f,
    candidates = candidates(media, cols, rows, form),
)

private fun narrow(media: Media, cols: Int, rows: Int) = musicScene(
    media,
    narrowSpace(media, cols, rows),
    MusicInks("surfaceContainerHighest", "onSurface"),
    MusicStrings("3:20"),
) { text, _ -> text.length * CHAR_WIDTH }

private fun built(cols: Int, rows: Int, form: Form? = null, coverPath: (url: String) -> String? = { "/cache/${it.substringAfterLast('/')}" }): Scene {
    val element = ResolvedElement(DeviceId(ByteString.EMPTY), Element(id = MEDIA_ELEMENT, media = track()), Instant.fromEpochMilliseconds(SINCE), false)
    val widget = Widget(
        place = Place(cols = cols, rows = rows),
        background = Background(url = "https://walls/dunes.jpg"),
        forms = listOfNotNull(form),
        media = MediaTile(ref = ElementRef(element = MEDIA_ELEMENT)),
    )
    val view = WidgetView(widget, WidgetState.Shown(mapOf(MEDIA_ELEMENT to element), null, offline = false), null)
    val strings = SceneStrings(emptyMap(), "Nothing playing") { "" }
    return builtinMusicScene(view, coverPath, strings, { text, _ -> text.length * CHAR_WIDTH }, Instant.fromEpochMilliseconds(SINCE))!!
}

private fun Scene.find(id: String): SceneNode? {
    fun walk(node: SceneNode): SceneNode? = node.takeIf { it.id == id } ?: node.children.firstNotNullOfOrNull(::walk)
    return nodes.firstNotNullOfOrNull(::walk)
}

private fun SceneNode.rest(key: String) = (nums.getValue(key) as Num.Rest).value

class MusicSceneTest {
    @Test
    fun theBuiltTileDrawsItsCustomBackgroundWhereTheNativeTileDoes() {
        for (scene in listOf(built(2, 1), built(2, 4), built(2, 2, Form.FORM_VINYL))) {
            assertEquals(listOf("backdrop", "backdropScrim"), scene.nodes.take(2).map { it.id })
            assertEquals("/cache/dunes.jpg", scene.find("backdrop")?.file)
            assertEquals(scene.width to scene.height, scene.find("backdrop")?.let { it.rest("w") to it.rest("h") })
            assertEquals("#000000@0.55", scene.find("backdropScrim")?.words?.get("fill"))
        }
        assertEquals("#ffffff", built(2, 1).find("title")?.words?.get("fill"))
        assertEquals("#ffffff", built(2, 2, Form.FORM_VINYL).find("title")?.words?.get("fill"))
        assertNull(built(2, 2).find("backdrop"))
        val unloaded = built(2, 1, coverPath = { null })
        assertNull(unloaded.find("backdrop"))
        assertEquals("onSurface", unloaded.find("title")?.words?.get("fill"))
    }

    @Test
    fun everySizeShowsTheCoverAndKeepsTextInsideTheTile() {
        for ((cols, rows) in Sizes) {
            for (textScale in listOf(1f, 1.3f)) {
                for (rtl in listOf(false, true)) {
                    val scene = scene(track(), cols, rows, textScale, rtl)
                    val case = "${cols}x$rows at $textScale, rtl $rtl"
                    assertEquals(COVER, scene.find("cover")?.file, case)
                    assertEquals(1f, scene.find("cover")?.rest("saturation"), case)
                    val texts = scene.nodes.filter { it.kind == NodeKind.TEXT }
                    assertEquals(cols == 1 && rows == 1, texts.isEmpty(), "$case: ${texts.size} texts")
                    for (node in texts) {
                        assertTrue(node.rest("x") in -EDGE..scene.width + EDGE, "$case: ${node.id} at x ${node.rest("x")}")
                        assertTrue(node.rest("y") in 0f..scene.height, "$case: ${node.id} at y ${node.rest("y")}")
                    }
                }
            }
        }
    }

    @Test
    fun theLinesOfBuiltMusicStand1Point2OfTheirSizeApartAtALargerFont() {
        val scenes = listOf(scene(track(), 2, 4, 1.25f), scene(track(), 4, 2, 1.25f))
        val drawn = scenes.flatMap { listOf(it.find("title")?.lineHeight, it.find("artist")?.lineHeight) }
        val native = listOf(14f * 1.25f, 12f * 1.25f, 22f * 1.25f, 12f * 1.25f).map { it * 1.2f }
        native.zip(drawn).forEach { (expected, line) -> assertEquals(expected, line!!, 0.01f) }
    }

    @Test
    fun builtMusicBarHasNoSquareEndOnTheRestAfterTheGap() {
        val scene = scene(track(playing = false), 4, 1)
        val played = scene.find("fill")!!
        val rest = scene.find("trackBar")!!
        assertEquals(played.words["shape"], rest.words["shape"])
        assertEquals(BAR_GAP, rest.rest("x") - rest.rest("w") / 2 - (played.rest("x") + played.rest("w") / 2), 0.01f)
        val clip = scene.find("track")!!.clip!!
        assertEquals(rest.words["shape"], clip.words["shape"])
    }

    @Test
    fun aSmallSquareIsTheCoverAlone() {
        val scene = scene(track(), 1, 1)
        assertNull(scene.find("title"))
        assertNull(scene.find("fill"))
        assertEquals(scene.width, scene.find("cover")?.rest("w"))
    }

    @Test
    fun aLargeSquarePutsTheTitleOnAChipOverTheCover() {
        val scene = scene(track(), 2, 2)
        assertEquals(scene.height, scene.find("cover")?.rest("h"))
        assertTrue(scene.find("chip") != null)
        assertEquals("Song", scene.find("title")?.words?.get("text"))
        assertNull(scene.find("length"))
    }

    @Test
    fun aLongTitleTakesTwoLinesWhereThereIsRoom() {
        val long = track(title = "A very long title of a song that does not fit one line")
        assertEquals(2, scene(long, 2, 2).find("title")?.lines)
        assertEquals(1, scene(track(), 2, 2).find("title")?.lines)
    }

    @Test
    fun aLongTitleOfTheLargeBuiltPlayerIsNotCutAfterTwoLines() {
        val scene = scene(track(title = "Paper Lanterns Over The Harbour"), 4, 2)
        assertEquals(3, scene.find("title")?.lines)
        assertTrue(scene.find("artist") != null)
    }

    @Test
    fun aLongTitleOfTheLargeBuiltRecordShrinksOnOneLine() {
        val title = record(track(title = "A long song title"), 4, 2).find("title")!!
        assertEquals(1, title.lines)
        assertTrue(title.rest("size") < record(track(), 4, 2).find("title")!!.rest("size"))
    }

    @Test
    fun aBuiltBarShowsNoPlayedDotAtTheStartOfATrack() {
        val scene = scene(track(playing = false).copy(position = 0.seconds.toWire()), 4, 1)
        val played = scene.find("fill")!!
        val clip = scene.find("played")!!.clip!!
        assertEquals(clip.rest("x") - clip.rest("w") / 2, played.rest("x") + played.rest("w") / 2, 0.01f)
    }

    @Test
    fun aTwoCellRowGivesTheArtistLineToATitleThatWouldBeCut() {
        val long = scene(track(title = "A long song title"), 2, 1)
        assertEquals(2, long.find("title")?.lines)
        assertNull(long.find("artist"))
        assertTrue(scene(track(), 2, 1).find("artist") != null)
        assertTrue(scene(track(title = "A long song title"), 4, 1).find("artist") != null)
        val suffixed = scene(track(title = "Song - Remastered 2011"), 2, 1)
        assertEquals("Song", suffixed.find("title")?.words?.get("text"))
        assertTrue(suffixed.find("artist") != null)
    }

    @Test
    fun aNarrowRowShrinksTheTitleToKeepItsWordsWhole() {
        for (media in listOf(track(title = "Paperback Lantern"), track(title = "Paperback Lantern", playing = false, timed = false))) {
            val title = narrow(media, 2, 1).find("title")!!
            assertEquals(2, title.lines)
            assertEquals(12f, title.rest("size"))
        }
    }

    @Test
    fun aThreeCellRowShrinksTheTitleToKeepItOnOneLine() {
        for (media in listOf(track(title = "Paperback Lantern"), track(title = "Paperback Lantern", playing = false, timed = false))) {
            val title = narrow(media, 3, 1).find("title")!!
            assertEquals(1, title.lines)
            assertEquals(13f, title.rest("size"))
        }
    }

    @Test
    fun aLongArtistTakesTwoLinesOnASquareAndLeavesARowItDoesNotFit() {
        val long = track().copy(artist = "Glasswing Orchestra")
        assertEquals(2, narrow(long, 2, 2).find("artist")?.lines)
        val played = track(playing = false, timed = false).copy(artist = long.artist)
        assertNull(narrow(played, 2, 1).find("artist"))
        assertEquals(1, narrow(track(), 2, 2).find("artist")?.lines)
    }

    @Test
    fun aSquareKeepsTheAlbumOnASecondLine() {
        val artist = narrow(track().copy(artist = "Mothwick", album = "Quiet Harbour"), 2, 2).find("artist")!!
        assertEquals("Mothwick · Quiet Harbour", artist.words["text"])
        assertEquals(2, artist.lines)
    }

    @Test
    fun aPausedBarPaintsNoPixelTwice() {
        fun painted(node: SceneNode): List<SceneNode> = node.children.flatMap(::painted) +
            listOfNotNull(node.takeIf { it.kind == NodeKind.SHAPE && it.words["fill"] == "onSurface@$MUTED_ALPHA" })
        val spans = scene(track(playing = false), 4, 1).nodes.flatMap(::painted)
            .map { it.rest("x") - it.rest("w") / 2 to it.rest("x") + it.rest("w") / 2 }
            .sortedBy { it.first }
        assertTrue(spans.isNotEmpty())
        assertTrue(spans.zipWithNext().all { (before, after) -> before.second <= after.first + EDGE }, "$spans")
    }

    @Test
    fun theIdleStripShrinksItsWordsToFitTwoLines() {
        val idle = idleMedia("Ничего не играет")
        val title = recordScene(idle, false, narrowSpace(idle, 2, 1, Form.FORM_VINYL), MusicInks("surfaceContainerHighest", "onSurface")) { text, _ ->
            text.length * CHAR_WIDTH
        }.find("title")!!
        assertEquals(2, title.lines)
        assertEquals(12f, title.rest("size"))
    }

    @Test
    fun theProgressOfAPlayingTrackRunsOnTheViewersClock() {
        val scene = scene(track(), 4, 1)
        val x = scene.find("fill")?.nums?.get("x") as Num.Span
        val bar = scene.find("played")!!.clip!!
        assertEquals(SINCE - 50_000, x.startMs)
        assertEquals(SINCE + 150_000, x.endMs)
        assertEquals(0f, x.from + bar.rest("w") / 2 - (bar.rest("x") - bar.rest("w") / 2), EDGE)
        assertEquals(bar.rest("x"), x.to, EDGE)
    }

    @Test
    fun aPausedTrackStandsStillWithAMutedBar() {
        val paused = scene(track(playing = false), 4, 1)
        val start = (scene(track(), 4, 1).find("fill")?.nums?.get("x") as Num.Span).from
        assertTrue(paused.find("fill")!!.rest("x") > start)
        assertEquals("onSurface@$MUTED_ALPHA", paused.find("fill")?.words?.get("fill"))
        assertEquals("onSurface", scene(track(), 4, 1).find("fill")?.words?.get("fill"))
        assertEquals(1f, paused.find("cover")?.rest("saturation"))
    }

    @Test
    fun aTrackWithoutALengthHasNoBarAndCentresItsTitle() {
        val scene = scene(track(timed = false), 4, 1)
        assertNull(scene.find("fill"))
        assertNull(scene.find("length"))
        assertTrue(scene.find("title")!!.rest("y") > scene(track(), 4, 1).find("title")!!.rest("y"))
    }

    @Test
    fun theLengthStandsOnlyWhereTheTileHasRoomForIt() {
        assertTrue(scene(track(), 3, 1).find("length") != null)
        assertNull(scene(track(), 2, 1).find("length"))
        assertTrue(scene(track(), 4, 2).find("length") != null)
    }

    @Test
    fun theNextTrackKeepsThePictureNodeSoTheOldCoverStaysUntilTheNewOneLoads() {
        val first = scene(track(), 2, 2).find("cover")
        val next = scene(track(title = "Next", art = "https://covers/two.jpg"), 2, 2).find("cover")
        assertEquals(first?.id, next?.id)
        assertEquals("https://covers/two.jpg", next?.file)
    }

    @Test
    fun nothingPlayingShowsItsWordsAndANoteWithNoFileToLoad() {
        for ((cols, rows) in Sizes) {
            val scene = scene(idleMedia("Nothing playing"), cols, rows)
            val case = "${cols}x$rows"
            assertNull(scene.find("cover")?.file, case)
            assertTrue(scene.find("note") != null, case)
            assertNull(scene.find("fill"), case)
            scene.find("title")?.let { assertEquals("Nothing playing", it.words["text"], case) }
        }
    }

    @Test
    fun aRightToLeftTileMirrorsTheCover() {
        val left = scene(track(), 4, 1).find("cover")!!
        val right = scene(track(), 4, 1, rtl = true).find("cover")!!
        assertEquals(sceneSpan(4) - left.rest("x"), right.rest("x"), EDGE)
    }

    @Test
    fun everyRecordLayoutHasTheRecordWithTheCoverOnItsLabel() {
        for ((cols, rows) in RecordLayouts) {
            val scene = record(track(), cols, rows)
            val case = "${cols}x$rows"
            assertEquals(1f, scene.find("record")?.rest("alpha"), case)
            assertEquals(1f, scene.find("record")?.rest("scale"), case)
            assertEquals(COVER, scene.find("cover")?.file, case)
            assertEquals(1f, scene.find("cover")?.rest("saturation"), case)
        }
    }

    @Test
    fun theRecordTurnsWithTheTrackWhilePlaying() {
        for ((cols, rows) in RecordLayouts) {
            val label = record(track(), cols, rows).label()
            val turn = label.nums["rotate"] as Num.Span
            assertEquals(30f, (turn.to - turn.from) / ((turn.endMs - turn.startMs) / 1000f), EDGE, "${cols}x$rows")
            assertTrue(label.nums["alpha"] is Num.Loop, "${cols}x$rows draws every frame")
        }
    }

    @Test
    fun aPausedRecordStandsAtTheAngleOfItsPosition() {
        for ((cols, rows) in RecordLayouts) {
            val label = record(track(playing = false), cols, rows).label()
            assertEquals(1500f, label.rest("rotate"), "${cols}x$rows")
            assertEquals(1f, label.rest("alpha"), "${cols}x$rows")
        }
    }

    @Test
    fun pausingBetweenWholeSecondsDoesNotNudgeTheRecord() {
        val between = 50_700.milliseconds.toWire()
        val playing = record(track().copy(position = between), 2, 2).label().nums["rotate"] as Num.Span
        val paused = record(track(playing = false).copy(position = between), 2, 2).label().rest("rotate")
        val share = (SINCE - playing.startMs).toFloat() / (playing.endMs - playing.startMs)
        assertEquals(paused, playing.from + (playing.to - playing.from) * share, ANGLE_EDGE)
    }

    @Test
    fun aPlayingTrackWithoutALengthStillTurns() {
        assertTrue(record(track(timed = false), 2, 2).label().nums["rotate"] is Num.Loop)
        assertTrue(record(track(timed = false, playing = false), 2, 2).label().nums["rotate"] is Num.Rest)
    }

    @Test
    fun theArmFollowsTheTrackInwardsOnEveryLayoutButTheCell() {
        assertNull(record(track(), 1, 1).find("arm"))
        for ((cols, rows) in RecordLayouts.drop(1)) {
            val case = "${cols}x$rows"
            val playing = record(track(), cols, rows).find("arm")!!.nums["rotate"] as Num.Span
            val paused = record(track(playing = false), cols, rows).find("arm")!!.rest("rotate")
            assertTrue(playing.to > playing.from, "$case: $playing")
            assertTrue(paused in playing.from..playing.to, "$case: $paused")
        }
    }

    @Test
    fun theArmRestsOffTheRecordOfTheLastPlayedTrack() {
        val scene = record(track(playing = false), 4, 1, onRecord = false)
        assertEquals(RESTING_ARM_TURN, scene.find("arm")?.rest("rotate"))
        assertEquals(1f, scene.find("record")?.rest("alpha"))
    }

    @Test
    fun nothingPlayingTakesTheRecordOffAndParksTheArm() {
        for ((cols, rows) in RecordLayouts) {
            val scene = record(idleMedia("Nothing playing"), cols, rows)
            val case = "${cols}x$rows"
            assertEquals(0f, scene.find("record")?.rest("alpha"), case)
            assertTrue(scene.find("record")!!.rest("scale") > 1f, case)
            assertNull(scene.find("cover"), case)
            scene.find("arm")?.let { assertEquals(RESTING_ARM_TURN, it.rest("rotate"), case) }
            scene.find("title")?.let { assertEquals("Nothing playing", it.words["text"], case) }
            assertNull(scene.find("artist"), case)
        }
    }

    @Test
    fun theNextTrackSwapsTheLabelOnTheSameRecord() {
        for ((cols, rows) in RecordLayouts) {
            val first = record(track(), cols, rows)
            val next = record(track(title = "Next", art = "https://covers/two.jpg"), cols, rows)
            val case = "${cols}x$rows"
            assertNotEquals(first.label().id, next.label().id, case)
            assertEquals(first.find("record")?.id, next.find("record")?.id, case)
            assertEquals("https://covers/two.jpg", next.find("cover")?.file, case)
        }
    }

    @Test
    fun theRecordFormNamesTheTrackEverywhereButInTheCell() {
        assertNull(record(track(), 1, 1).find("title"))
        for ((cols, rows) in RecordLayouts.drop(1)) {
            assertEquals("Song", record(track(), cols, rows).find("title")?.words?.get("text"), "${cols}x$rows")
        }
    }

    @Test
    fun aLongTitleOnTheStripTakesTwoLinesInPlaceOfTheArtist() {
        val scene = record(track(title = "A very long title of a song"), 2, 1)
        assertEquals(2, scene.find("title")?.lines)
        assertNull(scene.find("artist"))
        assertTrue(record(track(), 2, 1).find("artist") != null)
    }

    @Test
    fun aRightToLeftRecordStandsOnTheOtherSide() {
        val left = record(track(), 4, 1).find("record")!!.rest("x")
        val right = record(track(), 4, 1, rtl = true).find("record")!!.rest("x")
        assertTrue(left < sceneSpan(4) / 2 && right > sceneSpan(4) / 2, "$left and $right")
    }
}

private val RecordLayouts = listOf(1 to 1, 2 to 1, 4 to 1, 2 to 2, 4 to 2)

private fun record(media: Media, cols: Int, rows: Int, onRecord: Boolean = true, rtl: Boolean = false) = recordScene(
    media,
    onRecord,
    MusicSpace(cols, rows, sceneSpan(cols), sceneSpan(rows), 1f, rtl, candidates = candidates(media, cols, rows, Form.FORM_VINYL)),
    MusicInks("surfaceContainerHighest", "onSurface"),
) { text, _ -> text.length * CHAR_WIDTH }

private fun Scene.label(): SceneNode = find("record")!!.children.single { it.id.startsWith("label:") }
