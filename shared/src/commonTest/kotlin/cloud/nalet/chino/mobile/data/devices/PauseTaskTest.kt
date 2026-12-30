@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PauseTaskTest {
    /** The app around the task: what happened, in the order it did. */
    private class App(test: TestScope) {
        var inFront = false
        var playing = false
        var expire: () -> Unit = {}
        val did = mutableListOf<String>()

        val task = PauseTask(
            scope = test,
            tasks = { expired ->
                did += "begin"
                expire = expired
                ({ did += "end" })
            },
            inFront = { inFront },
            playing = { playing },
            close = { did += "close" },
        )
    }

    private fun app(block: suspend TestScope.(App) -> Unit) = runTest { block(App(this)) }

    @Test
    fun theConnectionIsClosedBeforeTheTaskEnds() = app { app ->
        app.task.paused()
        assertTrue(app.task.held.value)
        advanceTimeBy(22_999)
        runCurrent()
        assertEquals(listOf("begin"), app.did)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("begin", "close"), app.did)
        assertFalse(app.task.held.value)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("begin", "close", "end"), app.did)
    }

    @Test
    fun takenBackByTheSystemItClosesAndEndsAtOnce() = app { app ->
        app.task.paused()
        app.expire()
        assertEquals(listOf("begin", "close", "end"), app.did)
        advanceTimeBy(60_000)
        assertEquals(listOf("begin", "close", "end"), app.did)
    }

    @Test
    fun playedAgainInItNothingIsClosed() = app { app ->
        app.task.paused()
        app.playing = true
        advanceTimeBy(23_000)
        runCurrent()
        assertEquals(listOf("begin", "end"), app.did)
    }

    @Test
    fun inFrontAgainItEndsAndNothingIsClosed() = app { app ->
        app.task.paused()
        app.inFront = true
        app.task.front()
        assertEquals(listOf("begin", "end"), app.did)
        advanceTimeBy(60_000)
        assertEquals(listOf("begin", "end"), app.did)
        assertFalse(app.task.held.value)
    }

    @Test
    fun aPauseInFrontTakesNoTaskAndASecondPauseNoSecond() = app { app ->
        app.inFront = true
        app.task.paused()
        assertEquals(emptyList(), app.did)
        app.inFront = false
        app.task.paused()
        app.task.paused()
        assertEquals(listOf("begin"), app.did)
    }

    @Test
    fun theNextPauseTakesTheNextTask() = app { app ->
        app.task.paused()
        app.expire()
        app.task.paused()
        assertEquals(listOf("begin", "close", "end", "begin"), app.did)
        assertTrue(app.task.held.value)
        app.expire()
    }
}
