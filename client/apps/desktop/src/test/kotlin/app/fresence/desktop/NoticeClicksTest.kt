package app.fresence.desktop

import app.fresence.desktop.windows.BalloonClicks
import app.fresence.ui.rooms.NoticeOpens
import app.fresence.ui.rooms.StickerNotice
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.emptyFlow
import org.freedesktop.dbus.types.UInt32
import java.awt.event.MouseEvent
import kotlin.test.Test
import kotlin.test.assertEquals

private val editorNotice = StickerNotice(null, "ready", "waiting", opens = NoticeOpens.CARD_EDITOR)
private val plainNotice = StickerNotice(null, "sticker", "arrived")

private class FakeBus(private val capabilities: List<String> = listOf("body", "actions")) : NoticeBus {
    val actions = mutableListOf<List<String>>()
    var closed = false
    private var listener: (UInt32, String) -> Unit = { _, _ -> }

    override fun capabilities() = capabilities

    override fun onAction(invoked: (id: UInt32, action: String) -> Unit) {
        listener = invoked
    }

    override fun send(notice: StickerNotice, actions: List<String>): UInt32 {
        this.actions += actions
        return UInt32(this.actions.size.toLong())
    }

    override fun close() {
        closed = true
    }

    fun invoke(id: Long, action: String = "default") = listener(UInt32(id), action)
}

class NoticeClicksTest {
    private val asked = mutableListOf<NoticeOpens>()
    private val plain = mutableListOf<StickerNotice>()
    private val buses = mutableListOf<FakeBus>()

    private fun notices(bus: () -> FakeBus = ::FakeBus) = ClickableNotices(asked::add, plain::add) { bus().also(buses::add) }

    @Test
    fun aClickOnTheEditorNoticeAsksForTheEditorOnce() {
        notices().show(editorNotice)

        buses.single().invoke(1)
        buses.single().invoke(1)

        assertEquals(listOf(NoticeOpens.CARD_EDITOR), asked)
        assertEquals("default", buses.single().actions.single().first())
    }

    @Test
    fun aClickOnTheEditorNoticeReachesTheEditCardLaunch() {
        val requests = LaunchRequests(Launch(LaunchRequest.TRAY))
        requests.launches.tryReceive()
        val notifier = Notifier(emptyFlow(), MainScope(), openEditor = requests::editCard)

        notifier.clicked(NoticeOpens.NOTHING)
        notifier.clicked(NoticeOpens.CARD_EDITOR)

        assertEquals(Launch(LaunchRequest.EDIT_CARD), requests.launches.tryReceive().getOrNull())
        assertEquals(null, requests.launches.tryReceive().getOrNull())
    }

    @Test
    fun aClickOnAnotherNoticeOrAnotherActionDoesNothing() {
        notices().show(editorNotice)

        buses.single().invoke(7)
        buses.single().invoke(1, "reply")

        assertEquals(emptyList(), asked)
    }

    @Test
    fun aNoticeThatOpensNothingNeedsNoConnection() {
        notices().show(plainNotice)

        assertEquals(listOf(plainNotice), plain)
        assertEquals(0, buses.size)
    }

    @Test
    fun aServerWithoutActionsStillShowsTheNotice() {
        notices { FakeBus(listOf("body")) }.show(editorNotice)

        assertEquals(listOf(emptyList<String>()), buses.single().actions)
    }

    @Test
    fun aClickAfterTheNotifierRestartedDoesNothing() {
        val before = notices()
        before.show(editorNotice)
        before.close()
        notices().show(editorNotice.copy(opens = NoticeOpens.NOTHING))

        buses.single().invoke(1)
        before.show(editorNotice)

        assertEquals(emptyList(), asked)
        assertEquals(true, buses.single().closed)
    }

    @Test
    fun aClickOnTheBalloonAsksForTheEditorOnce() {
        val balloon = BalloonClicks(asked::add)
        balloon.shown(editorNotice)

        balloon.action()
        balloon.action()

        assertEquals(listOf(NoticeOpens.CARD_EDITOR, NoticeOpens.NOTHING), asked)
    }

    @Test
    fun aDoubleClickOnTheTrayIconDoesNotAskForTheEditor() {
        val balloon = BalloonClicks(asked::add)
        balloon.shown(editorNotice)

        balloon.pressed(MouseEvent.BUTTON1, 1)
        balloon.pressed(MouseEvent.BUTTON1, 2)
        balloon.action()

        assertEquals(emptyList(), asked)

        balloon.action()

        assertEquals(listOf(NoticeOpens.CARD_EDITOR), asked)
    }

    @Test
    fun aBalloonOfAnotherNoticeAfterTheEditorOneOpensNothing() {
        val balloon = BalloonClicks(asked::add)
        balloon.shown(editorNotice)
        balloon.shown(plainNotice)

        balloon.action()

        assertEquals(listOf(NoticeOpens.NOTHING), asked)
    }
}
