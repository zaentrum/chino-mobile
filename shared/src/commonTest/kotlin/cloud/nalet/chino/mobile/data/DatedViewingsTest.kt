package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** #121: what counts as the server's word on whether it keeps dated viewings. */
class DatedViewingsTest {
    private fun status(code: Int) = ApiStatusException(code, "/api/v1/me/viewings/months")

    /** The server: what each question is answered with, null for an answer. */
    private var failing: Throwable? = null
    private var asked = 0

    private val dated = DatedViewings {
        asked++
        failing?.let { throw it }
    }

    @Test
    fun issue121_aServerWithoutTheRouteIsNoAndIsAskedOnce() = runTest {
        failing = status(404)
        assertNull(dated.kept.value)
        assertEquals(false, dated.check())
        assertEquals(false, dated.check())
        assertEquals(false, dated.kept.value)
        assertEquals(1, asked)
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
        assertEquals(false, dated.check())
        assertEquals(0, asked)
    }

    @Test
    fun issue121_theFirstAnswerStandsForThisStart() = runTest {
        assertEquals(true, dated.check())
        assertFailsWith<ApiStatusException> { dated.asked { throw status(404) } }
        assertEquals(true, dated.kept.value)
    }

    @Test
    fun issue121_twoWhoAskAtOnceAskTheServerOnce() = runTest {
        val answer = CompletableDeferred<Unit>()
        var questions = 0
        val held = DatedViewings {
            questions++
            answer.await()
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { held.check() }
        val second = async(start = CoroutineStart.UNDISPATCHED) { held.check() }
        answer.complete(Unit)
        assertEquals(true, first.await())
        assertEquals(true, second.await())
        assertEquals(1, questions)
    }
}
