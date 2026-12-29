package app.fresence.client.rooms

import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.client.tempDir
import app.fresence.mls.Leaf
import app.fresence.mls.Processed
import app.fresence.mls.WelcomeView
import fresence.local.v1.GroupRow
import fresence.local.v1.OpenJoin
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

private val GROUP_ID = "room".encodeUtf8()
private const val REPLACED_AT = 7L

private fun welcomeAt(epoch: Long): WelcomeView {
    val leaf = Leaf(0u, ByteArray(32), ByteArray(32))
    return WelcomeView(GROUP_ID.toByteArray(), epoch.toULong(), leaf, leaf, listOf(leaf), emptyList(), emptyList())
}

private fun replaced() = LogEvent(1, Instant.fromEpochSeconds(1), Processed.EpochTooOld, leafReplacedAt = REPLACED_AT)

class ReplacedLeavesTest {
    private val key = aesKey()
    private val store = MlsStore(File(tempDir(), "mls.db"), AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, RecordingLogger())
    private val leaves = ReplacedLeaves(store)

    @Test
    fun onlyTheWelcomeOfTheReplacingCommitGoesOnLeaving() {
        store.writeRows(leaves.rows(GROUP_ID, GroupRow(leaving = true), replaced()))

        assertTrue(leaves.goesOn(GROUP_ID, welcomeAt(REPLACED_AT), open = null))
        assertFalse(leaves.goesOn(GROUP_ID, welcomeAt(REPLACED_AT + 1), open = null))
    }

    @Test
    fun aLinkOpenedAfterTheLeaveKeepsThePersonIn() {
        store.writeRows(leaves.rows(GROUP_ID, GroupRow(leaving = true), replaced()))

        assertFalse(leaves.goesOn(GROUP_ID, welcomeAt(REPLACED_AT), OpenJoin(group_id = GROUP_ID)))
    }

    @Test
    fun aLeafReplacedWithoutALeaveLeavesNothing() {
        assertEquals(emptyList(), leaves.rows(GROUP_ID, GroupRow(), replaced()))
    }

    @Test
    fun aJoinTakenBackDoesNotStopTheLeaveAndAWelcomeClearsIt() {
        store.writeRows(leaves.rows(GROUP_ID, GroupRow(leaving = true), replaced()))
        assertTrue(leaves.goesOn(GROUP_ID, welcomeAt(REPLACED_AT), OpenJoin(group_id = GROUP_ID, withdrawn = true)))

        store.writeRows(listOf(leaves.cleared(GROUP_ID)))

        assertFalse(leaves.goesOn(GROUP_ID, welcomeAt(REPLACED_AT), open = null))
    }
}
