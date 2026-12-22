package cloud.nalet.chino.mobile.feedback

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.auth.OidcDeviceClient
import cloud.nalet.chino.mobile.data.telemetry.Telemetry
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * No report and no telemetry event carries what an answer that could not be
 * read said: not a report of the dialog's, not an automatic one, not a crash's
 * kept from before.
 *
 * What is sent is looked at whole, and it holds a boundary of hexadecimal
 * digits between its parts: the value here has letters no such digit has.
 */
class ReportQuotedAnswerTest {
    private val secret = "the-pass"

    /** A stream token's answer that cannot be read, and one long enough that
     *  the decoder quotes a piece of it: from within a value, without its
     *  field's name. */
    private val short = """{"stream_token":"$secret","expires_at":12}"""
    private val long = """{"stream_token":"${"x".repeat(300)}$secret","expires_at":12}"""

    private var answer = short

    private val server = FakeServer { request ->
        if (request.url.encodedPath.endsWith("/stream-token")) {
            respondJson(answer)
        } else {
            respondJson("""{"id":1}""", HttpStatusCode.Created)
        }
    }

    /** What was thrown of [body]: its words quote it. */
    private suspend fun unreadable(body: String): Throwable {
        answer = body
        val e = runCatching { server.api.mintStreamToken() }.exceptionOrNull()
        assertTrue(e != null && secret in e.message.orEmpty(), "the decoder quotes nothing")
        return e
    }

    /** The requests to [path], as text, once there is one: the reporter and
     *  the telemetry send on scopes of their own. */
    private suspend fun sent(path: String): String {
        fun found(): List<HttpRequestData> = server.requests.filter { it.url.encodedPath.endsWith(path) }
        withContext(Dispatchers.Default) { withTimeout(10_000) { while (found().isEmpty()) delay(10) } }
        return found().map { it.body.toByteArray().decodeToString() }.joinToString("\n")
    }

    /** Named without the text: a build's log is no place for it either. */
    private fun noSecret(where: String, text: String) =
        assertFalse(secret in text, "what the answer said is in $where")

    private fun reporter(store: PendingReportStore? = null) =
        BugReporter(api = server.api, staticContext = mapOf("client" to "test"), pendingStore = store)

    @Test
    fun aReportFiledFromTheDialog() = runTest {
        val words = unreadable(short).message.orEmpty()

        reporter().reportManual(description = "--- technical details ---\n$words", context = mapOf("last" to words))

        val report = sent("/feedback")
        noSecret("the filed report", report)
        assertTrue("technical details" in report && "expires_at" in report, "what could not be read is not said")
    }

    @Test
    fun anAutomaticReportWithAPieceOfALongAnswer() = runTest {
        val e = unreadable(long)
        assertFalse("stream_token" in e.message.orEmpty(), "the field's name is quoted")
        val stack = IllegalStateException("crashed", e).stackTraceToString()

        reporter().report(kind = "error", title = e.message, description = stack, context = mapOf("last" to stack))

        val report = sent("/feedback")
        noSecret("the automatic report", report)
        // Its frames stay, and what caused it after the quoted answer.
        assertTrue("Caused by" in report, "the stack after the quoted answer is gone")
    }

    @Test
    fun aCrashReportKeptWithAQuotedAnswerIsSentWithoutIt() = runTest {
        val words = unreadable(short).message.orEmpty()
        val kept = pendingReportJson.encodeToString(
            PendingReport.serializer(),
            PendingReport(kind = "crash", description = "crashed: $words\n\tat a.Frame", context = mapOf("last" to words)),
        )
        val store = object : PendingReportStore {
            override suspend fun list() = listOf(PendingReportFile("1.json", kept))
            override suspend fun delete(name: String) = Unit
        }

        reporter(store).flushPending()

        val report = sent("/feedback")
        noSecret("the crash report", report)
        assertTrue("a.Frame" in report, "the stack after the quoted answer is gone")
    }

    @Test
    fun aSignInAnswerThatCouldNotBeReadIsNotQuotedToTelemetry() = runTest {
        val signIn = OidcDeviceClient(
            http = HttpClient(
                MockEngine {
                    respond(
                        """{"access_token":"$secret","refresh_token":"$secret","expires_in":"soon"}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                },
            ),
            tokenEndpoint = "https://sign-in.example.org/token",
            userinfoEndpoint = "https://sign-in.example.org/userinfo",
            clientId = "chino",
        )
        val e = runCatching { signIn.exchangeAuthorizationCode("code", "verifier", "app:/callback") }.exceptionOrNull()
        val words = e?.message.orEmpty()
        assertTrue(secret in words, "the decoder quotes nothing")

        Telemetry(server.api, emptyMap(), this).event("auth_signin_failed", extra = mapOf("error" to words))

        val event = sent("/events")
        noSecret("the telemetry event", event)
        assertTrue("expires_in" in event, "what could not be read is not said")
    }
}
