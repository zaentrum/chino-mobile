package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** #121: what counts as the server's word on whether it keeps dated viewings. */
@OptIn(ExperimentalCoroutinesApi::class)
class DatedViewingsTest {
    private fun status(code: Int) = ApiStatusException(code, "/api/v1/me/viewings/months")

    /** The server: what each question is answered with, null for an answer. */
    private var failing: Throwable? = null

    /** While set, a question waits for it. */
    private var held: CompletableDeferred<Unit>? = null
    private var asked = 0

    private val dated = DatedViewings {
        asked++
        held?.await()
        failing?.let { throw it }
    }

    @Test
    fun issue121_aServerWithoutTheRouteIsNo() = runTest {
        failing = status(404)
        assertNull(dated.kept.value)
        assertEquals(false, dated.check())
        assertEquals(false, dated.kept.value)
        assertEquals(1, asked)
    }

    @Test
    fun issue121_aNoIsAskedAgainAndTheServersYesThenStands() = runTest {
        failing = status(404)
        assertEquals(false, dated.check())
        assertEquals(false, dated.check())
        assertEquals(2, asked)
        // The server was updated.
        failing = null
        assertEquals(true, dated.check())
        assertEquals(true, dated.kept.value)
        assertEquals(true, dated.check())
        assertEquals(3, asked)
    }

    @Test
    fun issue121_aNoStandsWhereAskingAgainFails() = runTest {
        failing = status(404)
        assertEquals(false, dated.check())
        for (failure in listOf(status(500), kotlinx.io.IOException("unreachable"))) {
            failing = failure
            assertEquals(false, dated.check(), "after $failure")
        }
        assertEquals(3, asked)
    }

    @Test
    fun issue121_aServerThatAnswersIsYesAndIsAskedOnce() = runTest {
        assertEquals(true, dated.check())
        assertEquals(true, dated.check())
        assertEquals(1, asked)
    }

    @Test
    fun issue121_noAnswerIsNotANoAndIsAskedAgain() = runTest {
        failing = kotlinx.io.IOException("unreachable")
        assertNull(dated.check())
        assertNull(dated.kept.value)
        failing = status(404)
        assertEquals(false, dated.check())
        assertEquals(2, asked)
    }

    @Test
    fun issue121_anErrorOtherThan404IsNotANoAndIsAskedAgain() = runTest {
        for (code in listOf(500, 502, 503, 401, 403, 400)) {
            failing = status(code)
            assertNull(dated.check(), "after $code")
        }
        failing = null
        assertEquals(true, dated.check())
        assertEquals(7, asked)
    }

    @Test
    fun issue121_aQuestionAskedByTheHistoryCountsAndItsFailureIsThrownOn() = runTest {
        assertFailsWith<ApiStatusException> { dated.asked { throw status(404) } }
        assertEquals(false, dated.kept.value)
        assertEquals(0, asked)
    }

    @Test
    fun issue121_aYesStandsForThisStart() = runTest {
        assertEquals(true, dated.check())
        assertFailsWith<ApiStatusException> { dated.asked { throw status(404) } }
        assertEquals(true, dated.kept.value)
    }

    @Test
    fun issue121_twoWhoAskAtOnceAskTheServerOnce() = runTest {
        held = CompletableDeferred()
        val first = async(start = CoroutineStart.UNDISPATCHED) { dated.check() }
        val second = async(start = CoroutineStart.UNDISPATCHED) { dated.check() }
        held?.complete(Unit)
        assertEquals(true, first.await())
        assertEquals(true, second.await())
        assertEquals(1, asked)
    }

    @Test
    fun issue121_aPressWithANoWaitsForNothing() = runTest {
        failing = status(404)
        assertEquals(false, dated.check())
        held = CompletableDeferred()
        assertEquals(false, dated.checkForAPress())
        assertEquals(0L, currentTime)
        assertEquals(1, asked)
    }

    @Test
    fun issue121_aPressWaitsTwoSecondsInAllForAServerThatSaysNothing() = runTest {
        held = CompletableDeferred()
        // The page's own question is under way, and stays so.
        val page = async(start = CoroutineStart.UNDISPATCHED) { dated.check() }
        assertNull(dated.checkForAPress())
        assertEquals(PRESS_WAIT_MS, currentTime)
        assertEquals(2_000L, PRESS_WAIT_MS)
        page.cancel()
    }

    @Test
    fun issue121_aPressTakesTheAnswerThatComesInTime() = runTest {
        val slow = DatedViewings { delay(1_500) }
        assertEquals(true, slow.checkForAPress())
        assertEquals(1_500L, currentTime)
    }
}
