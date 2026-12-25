package app.fresence.client.identity

import app.fresence.model.AccountId
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals

class AccountGroupIdTest {
    @Test
    fun theAccountGroupIdIsTheHashTheServerRecomputes() {
        val account = AccountId(ByteArray(32) { 1 }.toByteString())

        val id = accountGroupId(account).toByteString().hex()

        assertEquals("8c936bf427a11b282af5207c0efd1946fc8bb81a00c960ffd69c8e4cf854c779", id)
    }
}
