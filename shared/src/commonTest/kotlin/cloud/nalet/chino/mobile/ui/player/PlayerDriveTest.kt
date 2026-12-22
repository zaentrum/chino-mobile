package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.play.SessionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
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

    @Test
    fun aTroubleIsRecoveredFromAtOnceAndTheNextOneTakesItsPlace() = runTest {
        val drive = drive()

        drive.recoverFrom("first")
        runCurrent()
        drive.recoverFrom("second")
        runCurrent()

        assertEquals(listOf("recover first", "left first", "recover second"), done)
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
