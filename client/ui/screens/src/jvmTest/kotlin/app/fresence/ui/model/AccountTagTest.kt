package app.fresence.ui.model

import app.fresence.model.AccountId
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AccountTagTest {
    private fun account(key: String) = AccountId(checkNotNull(key.decodeBase64()))

    @Test
    fun tagIsTheKeyHeadInCrockfordBase32() {
        assertEquals("RM89B6", accountTag(account("xRCVmXF5tPP86SIy1jiTO5A9SnVRdc9kbUinc560BiQ")))
        assertEquals("K8A9XK", accountTag(account("mhSezF0WTy--FOpxKPdk5pSUIuF4QrKmlqEgnEjEUfU")))
    }

    @Test
    fun aKeyShorterThanFourBytesHasNoTag() {
        assertNull(accountTag(AccountId(byteArrayOf(1, 2, 3).toByteString())))
    }
}
