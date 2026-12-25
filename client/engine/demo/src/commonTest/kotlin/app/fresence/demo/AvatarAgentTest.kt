package app.fresence.demo

import app.fresence.model.JoinResult
import app.fresence.model.avatarIn
import app.fresence.model.ownAvatar
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleAvatar
import app.fresence.ui.onboarding.sample.newcomer
import app.fresence.ui.onboarding.sample.sampleModel
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

class AvatarAgentTest {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val model get() = agent.model.value

    @Test
    fun mainAndRoomAvatarsPublishThroughTheFeedWithoutChangingCards() = runTest {
        val before = model
        val roomImage = (SampleAvatar.toByteArray() + byteArrayOf(0)).toByteString()
        agent.setAvatar(null, SampleAvatar)
        agent.setAvatar(Sample.weekend, roomImage)
        agent.setAvatar(null, ByteString.EMPTY)

        assertEquals(before.cards, model.cards)
        assertEquals(before.me!!.contentSeq, model.me!!.contentSeq)
        assertEquals(roomImage, model.me!!.content.ownAvatar(Sample.weekend))
        assertEquals(roomImage, model.avatarIn(Sample.weekend, Sample.me)?.bytes)
        assertNull(model.avatarIn(Sample.friends, Sample.me))
        assertTrue(model.feed.getValue(Sample.friends).none { it.author == Sample.me && it.content.avatar != null })

        agent.setAvatar(Sample.weekend, ByteString.EMPTY)

        assertNull(model.avatarIn(Sample.weekend, Sample.me))
        assertTrue(model.feed.getValue(Sample.weekend).none { it.author == Sample.me && it.content.avatar != null })
    }

    @Test
    fun removingARoomOverridePublishesTheMainAvatar() = runTest {
        agent.setAvatar(null, SampleAvatar)
        agent.setAvatar(Sample.weekend, (SampleAvatar.toByteArray() + byteArrayOf(0)).toByteString())
        agent.setAvatar(Sample.weekend, ByteString.EMPTY)

        assertEquals(ByteString.EMPTY, model.me!!.content.ownAvatar(Sample.weekend))
        assertEquals(SampleAvatar, model.avatarIn(Sample.weekend, Sample.me)?.bytes)
        assertEquals(1, model.feed.getValue(Sample.weekend).count { it.author == Sample.me && it.content.avatar != null })
    }

    @Test
    fun joiningPublishesTheOwnAvatarAndLeavingDropsTheFeed() = runTest {
        val link = agent.invite(Sample.friends, 1, 1.days)
        val newcomer = OnboardingAgent(DemoClock())
        newcomer.createAccount("Zed")
        newcomer.setAvatar(null, SampleAvatar)
        val room = (newcomer.join(link) as JoinResult.Joined).room
        newcomer.advance(3.seconds)
        val joined = newcomer.model.value
        val own = assertNotNull(joined.me).account

        assertEquals(SampleAvatar, joined.avatarIn(room, own)?.bytes)

        newcomer.leave(room)

        assertTrue(room !in newcomer.model.value.feed)
    }

    @Test
    fun kickingAMemberDropsTheirAvatarOp() = runTest {
        val withAvatar = SampleAgent(clock, sampleModel(clock.now()).withFriendAvatar(Sample.friends, Sample.theo, SampleAvatar, clock.now()))
        assertNotNull(withAvatar.model.value.avatarIn(Sample.friends, Sample.theo))

        withAvatar.kick(Sample.friends, Sample.theo)

        assertNull(withAvatar.model.value.avatarIn(Sample.friends, Sample.theo))
        assertTrue(withAvatar.model.value.feed.getValue(Sample.friends).none { it.author == Sample.theo })
    }

    @Test
    fun noSampleFriendHasAPhotoAvatarSoTheyAllShowALetter() {
        val friends = model.rooms.flatMap { room -> room.members.map { room.id to it.account } }.filter { (_, account) -> account != Sample.me }
        assertTrue(friends.isNotEmpty())
        assertTrue(friends.all { (room, account) -> model.avatarIn(room, account) == null })
    }
}
