package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.play.SessionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a player that keeps its link does when its media stops. */
class PlayerRecoveryTest {
    private var now = 0L
    private val recovery = PlayerRecovery { now }
    private val open = SessionState.Open("s1", "pass-1", openedAtMs = 0)

    @Test
    fun aRefusedTokenIsSignedAnewOnceAndThenItIsSaid() {
        assertEquals(Recovery.SignAnew, recovery.of(401, SessionState.None, passChanged = false))
        now += 1_000
        assertEquals(Recovery.Stop(PlaybackFailure.SignInNotAccepted), recovery.of(401, SessionState.None, passChanged = false))

        recovery.again()
        assertEquals(Recovery.SignAnew, recovery.of(401, null, passChanged = false))
        now += SIGN_ANEW_WINDOW_MS
        assertEquals(Recovery.SignAnew, recovery.of(401, null, passChanged = false))
    }

    @Test
    fun aNewPassLoadsAgainAndNotForEver() {
        repeat(SESSION_RELOADS) { assertEquals(Recovery.Reload(), recovery.of(410, open, passChanged = true)) }
        assertEquals(Recovery.Fail, recovery.of(410, open, passChanged = true))

        recovery.played()

        assertEquals(Recovery.Reload(), recovery.of(null, open, passChanged = true))
        assertEquals(Recovery.Reload(), recovery.of(410, open, passChanged = false))
    }

    @Test
    fun aLinkRefusedWhileTheSessionStandsIsLoadedOnceAndThenOnly5SecondsLater() {
        assertEquals(Recovery.Reload(), recovery.of(410, open, passChanged = false))
        now += 1_200
        recovery.played()

        assertEquals(Recovery.Reload(afterMs = 3_800), recovery.of(410, open, passChanged = false))
        // A new session's pass is another matter: at once.
        assertEquals(Recovery.Reload(), recovery.of(410, open, passChanged = true))
    }

    @Test
    fun aServerThatCouldNotCheckTheSessionIsAskedAgain() {
        assertEquals(Recovery.Reload(), recovery.of(503, open, passChanged = false))
    }

    @Test
    fun aSessionTheServerCannotCheckIsNeverAFailure() {
        assertEquals(Recovery.Reload(), recovery.of(503, open, passChanged = false, unchecked = true))
        repeat(2 * SESSION_RELOADS) {
            now += 1_000
            assertEquals(Recovery.Reload(afterMs = 4_000), recovery.of(503, open, passChanged = false, unchecked = true))
            now += 4_000
        }
    }

    @Test
    fun aStoppedStreamIsTheScreensToSayAndAnythingElseThePlayers() {
        assertEquals(Recovery.Wait, recovery.of(410, SessionState.Stopped("admin"), passChanged = false))
        assertEquals(Recovery.Wait, recovery.of(null, SessionState.Busy(1, emptyList()), passChanged = false))
        assertEquals(Recovery.Fail, recovery.of(null, open, passChanged = false))
        assertEquals(Recovery.Fail, recovery.of(404, open, passChanged = false))
    }

    @Test
    fun theLoadsThatFollowOneAnotherAreSpaced() {
        val spacing = RebuildSpacing { now }

        assertEquals(0, spacing.next())
        assertEquals(SESSION_REBUILD_GAP_MS, spacing.next())
        // The second is made 5 s from now: the third 5 s after that.
        now += 7_000
        assertEquals(3_000, spacing.next())
        now += 60_000
        assertEquals(0, spacing.next())
    }

    @Test
    fun anItemThatFailsAfterALinkOfItWasTurnedDownIsStillAnswered() {
        val troubles = ItemTroubles()
        assertTrue(troubles.take(load = 0, status = 503, failed = false))
        // Seen at every look: answered once.
        assertFalse(troubles.take(load = 0, status = 503, failed = false))

        // It stops: without this the spinner stayed for ever.
        assertTrue(troubles.take(load = 0, status = 503, failed = true))
        assertFalse(troubles.take(load = 0, status = 503, failed = true))
        assertFalse(troubles.take(load = 0, status = 410, failed = false))

        // The item built again is another one.
        assertTrue(troubles.take(load = 1, status = 410, failed = false))
    }

    @Test
    fun aNewPassIsAnsweredOnceAndAFailureAfterItAsWell() {
        val troubles = ItemTroubles()
        assertTrue(troubles.take(load = 0, status = null, failed = false, newPass = "pass-2"))
        assertFalse(troubles.take(load = 0, status = null, failed = false, newPass = "pass-2"))
        // What the old links are refused meanwhile is the same trouble.
        assertFalse(troubles.take(load = 0, status = 410, failed = false, newPass = "pass-2"))
        assertTrue(troubles.take(load = 0, status = 410, failed = true, newPass = "pass-2"))
    }

    @Test
    fun aPlayerBuiltAgainKeepsItsPlaceAndNothingSaves0() {
        // It was at 300 s: built again from there.
        val goingTo = placeKept(startSeekDone = true, positionMs = 300_000, goingToMs = 0)
        assertEquals(300_000, goingTo)
        // Built again before its seek landed: the new item says 0.
        assertEquals(300_000, placeKept(startSeekDone = false, positionMs = 0, goingToMs = goingTo))

        val saved = ProgressGuard(writable = true)
        saved.expectSeek(goingTo / 1000.0)
        saved.played(0.0)
        saved.played(0.4)
        assertNull(saved.position())
        saved.played(300.2)
        assertEquals(300, saved.position())
    }
}
