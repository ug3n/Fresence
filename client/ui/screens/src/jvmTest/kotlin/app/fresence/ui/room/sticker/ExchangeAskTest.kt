package app.fresence.ui.room.sticker

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.sticker.QuestionLobe
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.platform.StillSession
import app.fresence.ui.platform.StillShot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val QUESTION = "what is outside the window?"
private const val LOBE_ROOM = 40

internal class AskFiles : ShotFiles {
    val deleted = mutableListOf<String>()

    override suspend fun picture(file: String): ImageBitmap = ImageBitmap(1, 1)

    override suspend fun delete(file: String) {
        deleted += file
    }
}

internal class AskLens(var grants: Boolean = true) :
    StillCamera,
    StillSession {
    override val permitted get() = grants
    override var camera = ClipCamera.BACK
    override var ready = true
    var shots = 0
    var developing: CompletableDeferred<Unit>? = null

    override suspend fun requestPermission(): Boolean = grants

    @Composable
    override fun rememberSession(): StillSession = this

    @Composable
    override fun Viewfinder(modifier: Modifier) = Unit

    override suspend fun use(camera: ClipCamera): Boolean = true

    override suspend fun shoot(): StillShot {
        val name = "shot-${++shots}"
        developing?.await()
        return StillShot(name)
    }
}

private class Asking(private val test: TestScope) {
    val files = AskFiles()
    val lens = AskLens()
    val draft = draft()
    val camera = AskCamera(ShotTaker(lens, lens, files), draft.ask::take)

    fun draft(kept: KeptSticker? = null, inPlace: Boolean = false) =
        StickerDraft(Sample.friends, Sample.theo, "Theo", inPlace = inPlace, kept = kept, shots = files).apply {
            words.layout = EvenLayout()
            ask.lobe = QuestionLobe { it.length <= LOBE_ROOM }
        }

    fun open() {
        camera.open(test.backgroundScope)
        test.runCurrent()
    }

    fun shoot() {
        camera.shoot()
        test.runCurrent()
    }

    fun settle() = test.runCurrent()

    fun photograph() {
        open()
        shoot()
    }
}

class ExchangeAskTest {
    private fun asking(check: suspend Asking.() -> Unit) = runTest { Asking(this).check() }

    @Test
    fun aQuestionWithoutAPhotoCannotBeStuck() = asking {
        draft.step(camera = true)
        assertTrue(draft.ask.write(QUESTION))
        assertFalse(draft.canStick)
        photograph()
        assertTrue(draft.canStick)
        assertEquals(QUESTION, draft.toStick().items.single().text?.text?.trim())
    }

    @Test
    fun aPhotoWithoutAQuestionCannotBeStuck() = asking {
        draft.step(camera = true)
        photograph()
        assertFalse(draft.canStick)
        draft.ask.write("  ")
        assertFalse(draft.canStick)
    }

    @Test
    fun wordsOfThePlainStickerDoNotMakeAnExchangeReady() = asking {
        draft.write("coffee")
        draft.step(camera = true)
        photograph()
        assertFalse(draft.canStick)
    }

    @Test
    fun steppingToTheExchangeAndBackKeepsBoth() = asking {
        draft.write("coffee")
        draft.step(camera = true)
        draft.ask.write(QUESTION)
        photograph()
        draft.step(camera = true)
        assertEquals(Mechanic.PLAIN, draft.mechanic)
        assertEquals("coffee", draft.toStick().items.single().text?.text?.trim())
        draft.step(camera = true)
        assertEquals(QUESTION, draft.ask.question)
        assertTrue(draft.canStick)
    }

    @Test
    fun theExchangeIsOfferedOnlyWhereItCanBeMade() = asking {
        val plain = listOf(Mechanic.PLAIN)
        assertEquals(Mechanic.entries, draft.mechanics(camera = true))
        assertEquals(plain, draft.mechanics(camera = false))
        assertEquals(plain, draft(inPlace = true).mechanics(camera = true))
    }

    @Test
    fun aQuestionStopsAtItsLobeAndCanStillBeShortened() = asking {
        val longest = "a".repeat(LOBE_ROOM)
        assertTrue(draft.ask.write(longest))
        assertFalse(draft.ask.write(longest + "b"))
        assertEquals(longest, draft.ask.question)
        assertTrue(draft.ask.write(longest.dropLast(1)))
    }

    @Test
    fun aRefusedCameraKeepsTheQuestionAndCanBeAskedAgain() = asking {
        draft.ask.write(QUESTION)
        lens.grants = false
        open()
        assertTrue(camera.refused)
        assertEquals(AskStage.CLOSED, camera.stage)
        assertEquals(QUESTION, draft.ask.question)
        lens.grants = true
        open()
        assertFalse(camera.refused)
        assertEquals(AskStage.FRAMING, camera.stage)
    }

    @Test
    fun aViewfinderThatNeverShowsAPictureCanBeLeft() = asking {
        lens.ready = false
        photograph()
        assertEquals(0, lens.shots)
        assertTrue(camera.covered)
        camera.leave()
        assertEquals(AskStage.CLOSED, camera.stage)
    }

    @Test
    fun aDoubleTapTakesOnePhoto() = asking {
        open()
        camera.shoot()
        camera.shoot()
        shoot()
        assertEquals(1, lens.shots)
        assertEquals("shot-1", draft.ask.shot?.file)
    }

    @Test
    fun backDuringTheShotKeepsNothingAndLeavesNoFile() = asking {
        val developing = CompletableDeferred<Unit>().also { lens.developing = it }
        photograph()
        assertEquals(AskStage.SHOOTING, camera.stage)
        camera.leave()
        open()
        assertEquals(AskStage.FRAMING, camera.stage)
        developing.complete(Unit)
        settle()
        assertNull(draft.ask.shot)
        assertEquals(listOf("shot-1"), files.deleted)
        assertEquals(AskStage.FRAMING, camera.stage)
    }

    @Test
    fun aSecondPhotoReplacesTheFirstAndDeletesItsFile() = asking {
        photograph()
        photograph()
        assertEquals("shot-2", draft.ask.shot?.file)
        assertEquals(listOf("shot-1"), files.deleted)
    }

    @Test
    fun backKeepsTheQuestionAndThePhotoForTheNextEditor() = asking {
        draft.step(camera = true)
        draft.ask.write(QUESTION)
        photograph()
        val shot = draft.ask.shot
        draft.keep()
        val next = draft(kept = draft.kept)
        assertEquals(Mechanic.EXCHANGE, next.mechanic)
        assertEquals(QUESTION, next.ask.question)
        assertSame(shot, next.ask.shot)
        assertTrue(next.canStick)
        assertEquals(emptyList(), files.deleted)
    }
}
