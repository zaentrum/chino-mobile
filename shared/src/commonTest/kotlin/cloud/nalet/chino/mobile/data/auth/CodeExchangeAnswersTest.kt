package cloud.nalet.chino.mobile.data.auth

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/**
 * What a code exchange that failed says of the answer: its status and its
 * OAuth error code, or that a success carried no tokens the app can read;
 * never its body. The sign-in screen shows these words and telemetry carries
 * them.
 */
class CodeExchangeAnswersTest {
    private suspend fun words(status: Int, body: String, contentType: String = "application/json"): String? =
        failure(status, body, contentType).message

    private suspend fun failure(status: Int, body: String, contentType: String = "application/json"): Exception {
        val client = OidcDeviceClient(
            http = HttpClient(
                MockEngine { respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, contentType)) },
            ),
            tokenEndpoint = "https://sign-in.example.org/token",
            userinfoEndpoint = "https://sign-in.example.org/userinfo",
            clientId = "chino",
        )
        // A decoder's failure is an IllegalArgumentException: not this one.
        return assertFailsWith<IllegalStateException> {
            client.exchangeAuthorizationCode("code-1", "verifier-1", "app://signed-in")
        }
    }

    @Test
    fun aRefusalSaysTheStatusAndTheErrorCode() = runTest {
        val body = """{"error":"invalid_grant","error_description":"Code code-1 is not valid"}"""
        assertEquals("Code exchange failed: HTTP 400 invalid_grant", words(400, body))
    }

    @Test
    fun anAnswerWithoutAnErrorCodeSaysTheStatusAlone() = runTest {
        assertEquals("Code exchange failed: HTTP 502", words(502, "<html>code-1</html>", "text/html"))
        assertEquals("Code exchange failed: HTTP 500", words(500, ""))
        // What stands where the code would, and is none.
        assertEquals("Code exchange failed: HTTP 400", words(400, """{"error":"no code: code-1"}"""))
    }

    @Test
    fun aSuccessThatCannotBeReadSaysSoAndQuotesNothing() = runTest {
        val said = "Code exchange failed: HTTP 200 without readable tokens"
        assertEquals(said, words(200, """{"access_token":"secret-1","refresh_token":"secret-2","expires_in":"soon"}"""))
        assertEquals(said, words(200, """{"refresh_token":"secret-2"}"""))
        assertEquals(said, words(200, "<html>code-1</html>", "text/html"))
    }

    @Test
    fun aSuccessWithAnEmptyAccessTokenSignsNobodyIn() = runTest {
        val said = "Code exchange failed: HTTP 200 without readable tokens"
        assertEquals(said, words(200, """{"access_token":"","refresh_token":"secret-2","expires_in":300}"""))
        assertEquals(said, words(200, """{"access_token":" ","refresh_token":"secret-2","expires_in":300}"""))
    }

    @Test
    fun aSuccessThatCannotBeReadCarriesNoCauseThatQuotesIt() = runTest {
        val body = """{"access_token":"secret-1","expires_in":"soon"}"""
        assertFalse("secret-1" in failure(200, body).stackTraceToString())
    }
}
