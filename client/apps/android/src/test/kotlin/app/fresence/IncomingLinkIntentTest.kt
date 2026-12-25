package app.fresence

import app.fresence.ui.app.IncomingLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IncomingLinkIntentTest {
    private val view = "android.intent.action.VIEW"

    @Test
    fun aViewIntentCarriesTheInvitePackOrDeviceLinkItWasOpenedWith() {
        assertEquals(IncomingLink.Invite("https://fresence.ug3n.com/join#AAAA"), linkOf(view, "https://fresence.ug3n.com/join#AAAA"))
        assertEquals(IncomingLink.Invite("fresence://join#AAAA"), linkOf(view, "fresence://join#AAAA"))
        assertEquals(IncomingLink.Pack("https://fresence.ug3n.com/p#abc"), linkOf(view, "https://fresence.ug3n.com/p#abc"))
        assertEquals(IncomingLink.Pack("fresence://pack/abc"), linkOf(view, "fresence://pack/abc"))
        assertEquals(IncomingLink.Device("https://fresence.ug3n.com/link#AAAA"), linkOf(view, "https://fresence.ug3n.com/link#AAAA"))
    }

    @Test
    fun sharedTextOpensOnlyInviteAndPackLinks() {
        val send = "android.intent.action.SEND"
        assertEquals(IncomingLink.Invite("https://fresence.ug3n.com/join#AAAA"), sharedTextOf(send, "text/plain", "https://fresence.ug3n.com/join#AAAA"))
        assertNull(sharedTextOf(send, "text/plain", "https://maps.app.goo.gl/x7PqLm2"))
        assertNull(sharedTextOf(send, "image/jpeg", "https://fresence.ug3n.com/join#AAAA"))
        assertNull(sharedTextOf(view, "text/plain", "https://fresence.ug3n.com/join#AAAA"))
        assertNull(sharedTextOf(send, "text/plain", " "))
    }

    @Test
    fun otherIntentsAndOtherLinksOpenNothing() {
        assertNull(linkOf("android.intent.action.MAIN", "fresence://join#AAAA"))
        assertNull(linkOf(view, null))
        assertNull(linkOf(view, "https://fresence.ug3n.com/privacy"))
    }
}
