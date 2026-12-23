package cloud.nalet.chino.mobile.feedback

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * What a scope that lives as long as the app does with an exception none of
 * its jobs caught (issue 17): a call that got no answer is reported, as often
 * as the reporter lets it, and nothing is thrown; anything else is thrown on,
 * to the thread's uncaught-exception handler.
 */
class BackgroundFailuresTest {
    /** A chino-api that takes every report. */
    private val server = FakeServer { respondJson("""{"id":1,"url":"https://media.example.com/bugs/1"}""", HttpStatusCode.Created) }
    private val reporter = BugReporter(api = server.api, staticContext = mapOf("client" to "test"), account = { null })

    /** The reports the server got, once [count] of them are in: the
     *  reporter sends on a scope of its own. */
    private suspend fun reports(count: Int): List<String> {
        withContext(Dispatchers.Default) {
            withTimeout(10_000) { while (server.requests.size < count) delay(10) }
            // And a moment for one too many.
            delay(200)
        }
        return server.requests.map { it.url.encodedPath }
    }

    @Test
    fun issue17_anIoFailureAndEachOfKtorsTimeoutsIsACallThatGotNoAnswer() {
        assertTrue(IOException("no route to the host").gotNoAnswer)
        assertTrue(HttpRequestTimeoutException("https://media.example.com/token", 8_000).gotNoAnswer)
        assertTrue(ConnectTimeoutException("no connection within 5 s").gotNoAnswer)
        assertTrue(SocketTimeoutException("no byte within 8 s").gotNoAnswer)
    }

    @Test
    fun issue17_anIoFailureAsACauseIsNoAnswerToo() {
        assertTrue(IllegalStateException("wrapped", IOException("no route to the host")).gotNoAnswer)
        assertTrue(RuntimeException(RuntimeException(SocketTimeoutException("no byte within 8 s"))).gotNoAnswer)
    }

    @Test
    fun issue17_anErrorInTheAppAndARefusalAreNotNoAnswer() {
        assertFalse(IllegalStateException("an error in the app").gotNoAnswer)
        assertFalse(NullPointerException().gotNoAnswer)
        // The server answered: a refusal is an answer.
        assertFalse(ApiStatusException(401, "/api/v1/me/available").gotNoAnswer)
        assertFalse(ApiStatusException(503, "/api/v1/me/available").gotNoAnswer)
    }

    @Test
    fun issue17_aCallThatGotNoAnswerIsReportedOnceAndNothingIsThrown() = runTest {
        val handler = backgroundFailures("AppContainer") { reporter }
        val timeout = SocketTimeoutException("no byte within 8 s")

        // The same failure three times, as a job that runs again meets it.
        repeat(3) { handler.handleException(EmptyCoroutineContext, timeout) }

        assertEquals(listOf("/api/v1/feedback"), reports(1))
    }

    @Test
    fun issue17_anErrorInTheAppIsThrownOnAndNotReported() = runTest {
        val handler = backgroundFailures("AppContainer") { reporter }
        val bug = IllegalStateException("an error in the app")

        // What a handler throws, kotlinx.coroutines hands to the thread's
        // uncaught-exception handler: the same exception, as without one.
        val thrown = assertFailsWith<IllegalStateException> { handler.handleException(EmptyCoroutineContext, bug) }

        assertSame(bug, thrown)
        assertEquals(emptyList(), reports(0))
    }

    @Test
    fun issue17_withoutAReporterOrWithOneThatFailsNothingIsThrownEither() {
        val failure = IOException("no route to the host")
        backgroundFailures("ZapAppStartWarm") { null }.handleException(EmptyCoroutineContext, failure)
        backgroundFailures("AppContainer") { error("no graph yet") }.handleException(EmptyCoroutineContext, failure)
    }

    @Test
    fun issue17_aReportNamesItsScopeAndLeavesOutAUrlsQuery() = runTest {
        val handler = backgroundFailures("DownloadPlanner") { reporter }

        handler.handleException(
            EmptyCoroutineContext,
            HttpRequestTimeoutException("https://media.example.com/api/v1/items/m1/poster?stream=SECRET", 8_000),
        )

        reports(1)
        val body = server.requests.single().body.toByteArray().decodeToString()
        assertTrue("\"kind\":\"error\"" in body, body)
        assertTrue("\"scope\":\"DownloadPlanner\"" in body, body)
        assertTrue("/api/v1/items/m1/poster" in body, body)
        assertFalse("SECRET" in body, body)
    }
}
