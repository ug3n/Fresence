package app.fresence.desktop.journey

import kotlin.test.Test

private const val APPEND_LINK = "/fresence.identity.v1.AccountService/AppendLink"

class DeleteAccountJourneyTest {
    @Test
    fun aDeletionLostOnTheWayIsSentAgainAndDeletesTheAccount() = journey("a deletion lost on the way", computer("ann")) { (ann) ->
        ann.opensTheApp()
        ann.asksToDeleteItsAccount()
        ann.showsNoNoticeWhile {
            ann.losesTheNetworkForAMomentAsItSends(APPEND_LINK) { ann.confirmsTheDeletion() }
            ann.sees("Account deleted")
        }
    }
}
