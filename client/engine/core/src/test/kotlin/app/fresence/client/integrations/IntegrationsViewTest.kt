package app.fresence.client.integrations

import app.fresence.model.AccountContent
import app.fresence.model.IQAIR
import fresence.content.v1.IntegrationKey
import kotlin.test.Test
import kotlin.test.assertNull

class IntegrationsViewTest {
    @Test
    fun aKeyStoredWithoutATimeShowsNoDateInsteadOf1970() {
        val content = AccountContent(keys = listOf(IntegrationKey(provider = IQAIR, key = "a-long-enough-key")))

        val view = viewOf(content)

        assertNull(view.own.single().addedAt)
    }
}
