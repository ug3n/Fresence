package app.fresence.ui.app

import app.fresence.model.ClientError
import app.fresence.model.GoneReason
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.uikit.describe
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DescribeTest {
    private val rawDetail = "RAW-DETAIL-9f3a"

    @Test
    fun everyClientErrorHasSafeText() = runBlocking {
        val errors = listOf(
            ClientError.Offline,
            ClientError.NotSent,
            ClientError.UpgradeRequired(rawDetail),
            ClientError.Gone(GoneReason.DeviceRevoked),
            ClientError.NotFound(rawDetail),
            ClientError.NotAllowed(rawDetail),
            ClientError.Limit(rawDetail, null),
            ClientError.InvalidCode(rawDetail),
            ClientError.Failed(rawDetail),
        )
        assertEquals(ClientError::class.java.permittedSubclasses.toSet(), errors.map { it.javaClass }.toSet())
        for (error in errors) {
            val text = describe(error)
            assertTrue(text.isNotBlank(), "$error has no text")
            assertFalse(rawDetail in text, "$error leaks the reason: $text")
        }
        assertFalse(rawDetail in describe(IllegalStateException(rawDetail)))
    }

    @Test
    fun clientReasonsKeepTheirUserFacingText() = runBlocking {
        val cases = listOf(
            ClientError.NotFound(REASON_ROOM_NOT_FOUND) to "You are no longer in this room",
            ClientError.NotFound("invite_gone") to "Not found, the code may have expired",
            ClientError.NotAllowed("camera_denied") to "Taking a photo needs access to the camera",
            ClientError.NotAllowed("not_admin") to "Only a room admin can do this",
            ClientError.NotAllowed("no_admin") to "The room needs at least one admin",
            ClientError.Failed("already_member") to "You are already in this room",
            ClientError.NotAllowed("invite_expired") to "The invite is used or expired, ask for a new one",
            ClientError.Failed("invite_used") to "The invite is used or expired, ask for a new one",
            ClientError.Limit("media_too_large", null) to "The file is too big",
            ClientError.Limit("pack_quota", null) to "No room left for packs, and packs cannot be removed",
            ClientError.InvalidCode("other_server") to "This code does not fit: it is for another server or another action",
            ClientError.Failed("no_account") to "This device is not linked to an account yet",
            ClientError.Failed("account_exists") to "This device is already linked to an account",
            ClientError.Failed("photo_unreadable") to "Unreadable picture, use JPEG, PNG or WebP",
            ClientError.Failed("clip_unreadable") to "Could not read the video",
            ClientError.Failed("conflict") to "The settings kept changing elsewhere, try again",
        )
        for ((error, text) in cases) assertEquals(text, describe(error), error.toString())
    }
}
