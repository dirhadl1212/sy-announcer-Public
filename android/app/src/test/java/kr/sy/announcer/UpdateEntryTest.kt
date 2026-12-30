package kr.sy.announcer

import kr.sy.announcer.UpdateEntry.Next
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

class UpdateEntryTest {
    @Test fun reopeningImmediatelyAfterAnEarlierCheckSeesNewRelease() {
        val scope = UpdateEntry()
        assertTrue(scope.begin())
        assertEquals(Next.CURRENT, UpdateEntry.decide(20112, 20112, false, true, false))
        scope.finish()
        assertTrue(scope.begin())
        assertEquals(Next.FETCH, UpdateEntry.decide(20112, 20113, false, true, false))
    }

    @Test fun switchingWindowsMidDownloadAndRepeatedTapsShareOneTask() {
        val scope = UpdateEntry()
        assertTrue(scope.begin())
        repeat(25) { assertFalse(scope.begin()) }
        scope.finish()
        assertTrue(scope.begin())
        assertEquals(Next.READY, UpdateEntry.decide(20112, 20113, true, true, false))
    }

    @Test fun offlineFailureDoesNotThrottleNextEntry() {
        val scope = UpdateEntry()
        repeat(3) { assertTrue(scope.begin()); scope.finish() }
    }

    @Test fun optOutOffersDownloadAndTapStartsImmediately() {
        assertEquals(Next.OFFER, UpdateEntry.decide(20112, 20113, false, false, false))
        assertEquals(Next.FETCH, UpdateEntry.decide(20112, 20113, false, false, true))
        assertEquals(Next.READY, UpdateEntry.decide(20112, 20113, true, false, false))
    }

    @Test fun neverDownloadSameOrOlder() {
        for (v in listOf(20111L, 20112L)) for (enabled in listOf(true, false))
            assertEquals(Next.CURRENT, UpdateEntry.decide(20112, v, false, enabled, true))
    }

    private fun digest(text: String) = "sha256:" + MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }

    @Test fun normalReleaseTakesOneMetadataRequest() {
        assertEquals(20113L, ReleaseChecks.androidCode(20113, digest("20113\n")) { error("unexpected extra request") })
    }

    @Test fun pcOnlyReleaseRespectsActualAndroidVersionAndRejectsBadMetadata() {
        val d = digest("20112\n")
        assertEquals(20112L, ReleaseChecks.androidCode(20113, d) { "20112\n" })
        assertNull(ReleaseChecks.androidCode(20113, d) { "20113\n" })
        assertNull(ReleaseChecks.androidCode(20113, d) { null })
        assertNull(ReleaseChecks.androidCode(20113, "") { "20113\n" })
        assertNull(ReleaseChecks.androidCode(20113, digest("20114\n")) { "20114\n" })
    }
}
