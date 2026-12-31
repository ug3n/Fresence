package app.fresence.model.scene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TileLinkTest {
    private fun opens(vararg addresses: String) = addresses.forEach { assertTrue(opensLink(it), it) }

    private fun refuses(vararg addresses: String) = addresses.forEach { assertFalse(opensLink(it), it) }

    @Test
    fun anHttpsAddressWithAPunycodeHostOpens() = opens(
        "https://example.com",
        "https://xn--e1afmkfd.xn--p1ai/path?q=%D0%B0&mail=a@b.c#part",
        "https://example.com:8443/",
        "https://127.0.0.1",
    )

    @Test
    fun otherSchemesAreRefused() = refuses(
        "",
        "http://example.com",
        "HTTPS://example.com",
        "https:example.com",
        "//example.com",
        "example.com",
        "intent://example.com",
        "file:///etc/passwd",
        "javascript:alert(1)",
        "mailto:a@example.com",
        "sms:+15550100",
    )

    @Test
    fun aHostNotInPunycodeIsRefused() = refuses(
        "https://пример.рф",
        "https://exam%70le.com",
        "https://",
        "https:///path",
        "https://example..com",
        "https://-example.com",
        "https://[::1]/",
        "https://example.com:port",
        "https://${"a.".repeat(127)}com",
    )

    @Test
    fun aUserPartIsRefused() = refuses(
        "https://user@example.com",
        "https://example.com:443@evil.example",
        "https://@example.com",
    )

    @Test
    fun whatAViewerCannotShowAsWrittenIsRefused() = refuses(
        "https://example.com\\@evil.example",
        "https://example.com/a b",
        " https://example.com",
        "https://example.com/\n",
        "https://example.com/‮gpj.exe",
        "https://example.com/<a>",
        "https://example.com/100%",
        "https://example.com/${"a".repeat(2048)}",
    )

    @Test
    fun aTelNumberTakesAPlusAndDigitsOnly() {
        opens("tel:+15550100")
        refuses("tel:15550100", "tel:+", "tel:+1 555 0100", "tel:+1-555-0100", "tel:+15550100;ext=1", "tel:*100#", "tel:++1555", "tel:+1555,,123")
    }

    @Test
    fun theHostNamedIsTheOneTheAddressLeadsTo() {
        assertEquals("example.com", linkHost("https://Example.COM:8443/a?b=c#d"))
        assertEquals("evil.example", linkHost("https://evil.example/https://bank.example"))
        assertEquals("evil.example", linkHost("https://evil.example?@bank.example"))
        assertEquals("+15550100", linkHost("tel:+15550100"))
    }
}
