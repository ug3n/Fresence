package app.fresence.client.delivery.publish

import app.fresence.client.crypto.ChainState
import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.crypto.SigningKey
import app.fresence.client.crypto.accountIdOf
import app.fresence.client.crypto.signLink
import app.fresence.client.delivery.Written
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import fresence.content.v1.Content
import fresence.identity.v1.Device
import fresence.identity.v1.Genesis
import fresence.identity.v1.Link
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class SectionIntakeVisibilityTest {
    private val key = SigningKey.generate(SecureRandomSource())
    private val genesis = signLink(Link(seq = 0, genesis = Genesis(device = Device(sign_key = key.publicKey))), key)
    private val account = accountIdOf(genesis)
    private val chain = ChainState.empty().replay(genesis)
    private val listed = DeviceId(key.publicKey)
    private val unlisted = DeviceId(SigningKey.generate(SecureRandomSource()).publicKey)

    private fun section(device: DeviceId) = Written(ByteString.EMPTY, account, device, "section", 1, Instant.fromEpochSeconds(1), Content())

    @Test
    fun aSectionOfAnAccountWithNoHeldChainIsHiddenAndShownOnceTheChainArrives() {
        val sections = listOf(section(listed))
        assertEquals(emptyList(), sections.fromListedDevices(emptyMap()))
        assertEquals(sections, sections.fromListedDevices(mapOf<AccountId, ChainState>(account to chain)))
    }

    @Test
    fun aSectionOfADeviceTheChainDoesNotListIsHidden() {
        assertEquals(emptyList(), listOf(section(unlisted)).fromListedDevices(mapOf(account to chain)))
    }
}
