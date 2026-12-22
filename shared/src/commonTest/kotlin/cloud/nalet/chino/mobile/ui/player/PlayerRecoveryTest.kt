package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.play.SessionState
import kotlin.test.Test
import kotlin.test.assertEquals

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
        repeat(SESSION_RELOADS) { assertEquals(Recovery.Reload, recovery.of(410, open, passChanged = true)) }
        assertEquals(Recovery.Fail, recovery.of(410, open, passChanged = true))

        recovery.played()

        assertEquals(Recovery.Reload, recovery.of(null, open, passChanged = true))
        assertEquals(Recovery.Reload, recovery.of(410, open, passChanged = false))
    }

    @Test
    fun aServerThatCouldNotCheckTheSessionIsAskedAgain() {
        assertEquals(Recovery.Reload, recovery.of(503, open, passChanged = false))
    }

    @Test
    fun aStoppedStreamIsTheScreensToSayAndAnythingElseThePlayers() {
        assertEquals(Recovery.Wait, recovery.of(410, SessionState.Stopped("admin"), passChanged = false))
        assertEquals(Recovery.Wait, recovery.of(null, SessionState.Busy(1, emptyList()), passChanged = false))
        assertEquals(Recovery.Fail, recovery.of(null, open, passChanged = false))
        assertEquals(Recovery.Fail, recovery.of(404, open, passChanged = false))
    }
}
