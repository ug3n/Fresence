package app.fresence.ui.media

import app.fresence.ui.platform.TakenMedia
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull

class PostLineTest {
    private val line = PostLine()

    private fun add(media: TakenMedia) = PostRequest.Share(media).also(line::add)

    private fun drain() = generateSequence { line.head?.also(line::handled) }.map { (it as PostRequest.Share).media }.toList()

    @Test
    fun filesDroppedTogetherAreTakenInTheirOrder() {
        val files = List(4) { TakenMedia.Photo("/tmp/${it % 2}.jpg", inLine = true) }

        files.forEach(::add)

        assertEquals<List<TakenMedia>>(files, drain())
    }

    @Test
    fun aSecondDropOntoAWaitingLineGoesToItsEnd() {
        add(TakenMedia.Photo("/tmp/a.jpg", inLine = true))
        add(TakenMedia.Photo("/tmp/b.jpg", inLine = true))

        add(TakenMedia.Photo("/tmp/later.jpg"))

        assertEquals(TakenMedia.Photo("/tmp/later.jpg"), drain().last())
    }

    @Test
    fun theSamePhotoSharedAgainWaitsOnceAsANewRequest() {
        val first = add(TakenMedia.Photo("/tmp/a.jpg"))

        add(TakenMedia.Photo("/tmp/a.jpg"))

        assertNotSame<PostRequest?>(first, line.head)
        assertEquals(1, drain().size)
    }

    @Test
    fun aCameraRequestThatCouldNotStartDoesNotHoldADroppedPhoto() {
        line.add(PostRequest.TakePhoto)

        val photo = add(TakenMedia.Photo("/tmp/a.jpg"))

        assertEquals<PostRequest?>(photo, line.head)
    }

    @Test
    fun aRequestReplacedWhileItWasTakenRemovesNoOther() {
        line.add(PostRequest.TakePhoto)
        val photo = add(TakenMedia.Photo("/tmp/a.jpg"))

        line.handled(PostRequest.TakePhoto)

        assertEquals<PostRequest?>(photo, line.head)
    }

    @Test
    fun givingUpLeavesNothingWaiting() {
        repeat(3) { add(TakenMedia.Photo("/tmp/$it.jpg", inLine = true)) }

        line.giveUp()

        assertNull(line.head)
    }
}
