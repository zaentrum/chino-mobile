package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.play.SessionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a player does with no screen drawn: it loads, recovers and stops by
 *  itself. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerDriveTest {
    private val done = mutableListOf<String>()

    private fun TestScope.drive() = PlayerDrive<String>(
        scope = backgroundScope,
        stop = { done += "stop" },
        load = { done += "load" },
        recover = { trouble ->
            done += "recover $trouble"
            try {
                awaitCancellation()
            } finally {
                done += "left $trouble"
            }
        },
    )

    private val open = SessionState.Open("s1", "pass-1", 0)

    @Test
    fun eachItemIsLoadedOnceAsItIsLookedAt() = runTest {
        val drive = drive()

        drive.look(open, loadKey = 0)
        drive.look(open, loadKey = 0)
        drive.look(SessionState.None, loadKey = 1)
        drive.look(null, loadKey = 1)

        assertEquals(listOf("load", "load"), done)
    }

    /** An item that fails of the refused link its token is being renewed
     *  for: the player's own recovery, which leaves a trouble of an item
     *  that was loaded anew meanwhile. */
    @Test
    fun aSecondTroubleWaitsForTheFirstWhichIsNotCutOff() = runTest {
        var loadKey = 0
        val recovery = PlayerRecovery { testScheduler.currentTime }
        val drive = PlayerDrive<Pair<Int, Int>>(backgroundScope, stop = {}, load = {}, recover = { (load, status) ->
            if (load == loadKey) {
                when (val next = recovery.of(status, null, passChanged = false)) {
                    Recovery.SignAnew -> {
                        delay(500)
                        done += "loaded again"
                        loadKey += 1
                    }
                    is Recovery.Stop -> done += "gave up: ${next.failure}"
                    else -> done += next.toString()
                }
            }
        })
        val troubles = ItemTroubles()

        if (troubles.take(0, 401, failed = false)) drive.recoverFrom(0 to 401)
        advanceTimeBy(200)
        if (troubles.take(0, 401, failed = true)) drive.recoverFrom(0 to 401)
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(listOf("loaded again"), done)
    }

    @Test
    fun aStoppedPlayerThatIsSetPlayingAgainFromOutsideIsStoppedAgain() = runTest {
        val drive = drive()
        drive.look(SessionState.Stopped("admin"), loadKey = 0)
        done.clear()

        drive.look(SessionState.Stopped("admin"), loadKey = 0)
        assertEquals(emptyList(), done)

        // The play button of the picture in picture window.
        drive.look(SessionState.Stopped("admin"), loadKey = 0, playing = true)
        assertEquals(listOf("stop"), done)
    }

    @Test
    fun aPlayerThatFailedPlaysNothingEvenWhereItIsSetToPlay() {
        assertEquals(false, saysPaused(playWhenReady = true, ended = false, failed = false))
        assertEquals(true, saysPaused(playWhenReady = false, ended = false, failed = false))
        assertEquals(true, saysPaused(playWhenReady = true, ended = true, failed = false))
        // With the screen not drawn, no panel is there to say it.
        assertEquals(true, saysPaused(playWhenReady = true, ended = false, failed = true))
    }

    @Test
    fun aStoppedStreamStopsThePlayerItselfAndNothingStartsItAgain() = runTest {
        val drive = drive()
        drive.look(open, loadKey = 0)
        drive.recoverFrom("link")
        runCurrent()
        done.clear()

        drive.look(SessionState.Stopped("admin"), loadKey = 0)
        drive.look(SessionState.Stopped("admin"), loadKey = 1)
        drive.recoverFrom("again")
        runCurrent()

        assertEquals(listOf("stop", "left link"), done)
        assertEquals(true, drive.stopped)
    }
}
