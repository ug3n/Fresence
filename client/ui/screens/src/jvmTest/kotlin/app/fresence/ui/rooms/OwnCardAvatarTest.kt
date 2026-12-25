package app.fresence.ui.rooms

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.CropRect
import app.fresence.model.withAvatar
import app.fresence.ui.onboarding.sample.Sample
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals

class OwnCardAvatarTest {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    @Test
    fun theHomeCardShowsAnAvatarQueuedOfflineBeforeTheFeedCarriesIt() {
        val avatar = runBlocking { agent.avatar("sample", CropRect(0, 0, 32)) }.toByteString()
        val model = agent.model.value
        val me = checkNotNull(model.me)
        val queued = model.copy(me = me.copy(content = me.content.withAvatar(null, avatar)))

        assertEquals(avatar, ownCardUi(queued, Sample.friends, clock.now()).card.avatar?.bytes)
    }
}
