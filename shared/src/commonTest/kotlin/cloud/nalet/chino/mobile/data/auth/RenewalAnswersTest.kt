package cloud.nalet.chino.mobile.data.auth

import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.data.api.loadFailure
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * What a renewal of the sign-in comes to, by the sign-in service's answer
 * (issue 20). Refused - null, and the person signs in again - only where the
 * service says the grant no longer holds: a 401, or a 400 `invalid_grant`.
 * Every other answer without tokens is no answer, thrown as one that did not
 * reach the server: a server error, a timeout, too many requests, a success
 * with a page in place of the tokens, any other status or another error.
 */
class RenewalAnswersTest {
    /** A sign-in service whose token endpoint gives every renewal [status]
     *  with [body], of the type [contentType]. */
    private fun client(status: Int, body: String, contentType: String = "application/json") = OidcDeviceClient(
        http = HttpClient(
            MockEngine { respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, contentType)) },
        ),
        tokenEndpoint = "https://sign-in.example.org/token",
        userinfoEndpoint = "https://sign-in.example.org/userinfo",
        clientId = "chino",
    )

    /** A gateway's page, as one in front of a sign-in service that restarts answers. */
    private val gatewayPage = "<html><body>The service is unavailable.</body></html>"

    @Test
    fun issue20_aServerErrorOfTheSignInServiceIsNoAnswer() = runTest {
        for (status in listOf(500, 502, 503, 504)) {
            val failure = assertFailsWith<SignInNotAnswered>("HTTP $status") { client(status, gatewayPage, "text/html").refresh("refresh-1") }
            // The screens say "Can't reach the server." of it.
            assertEquals(LoadFailure.NoAnswer, failure.loadFailure(singleThing = false), "HTTP $status")
        }
    }

    @Test
    fun issue20_aTimeoutAndTooManyRequestsAreNoAnswer() = runTest {
        assertFailsWith<SignInNotAnswered> { client(408, "").refresh("refresh-1") }
        assertFailsWith<SignInNotAnswered> { client(429, """{"error":"slow_down"}""").refresh("refresh-1") }
    }

    @Test
    fun issue20_aSuccessWithAPageInPlaceOfTheTokensIsNoAnswer() = runTest {
        val failure = assertFailsWith<IOException> { client(200, "<html>sign in to this network</html>", "text/html").refresh("refresh-1") }
        assertEquals(LoadFailure.NoAnswer, failure.loadFailure(singleThing = false))
        // JSON without tokens is none either.
        assertFailsWith<SignInNotAnswered> { client(200, """{"status":"ok"}""").refresh("refresh-1") }
    }

    @Test
    fun issue20_anAnswerThatRefusesNoGrantIsNoAnswer() = runTest {
        assertFailsWith<SignInNotAnswered> { client(403, gatewayPage, "text/html").refresh("refresh-1") }
        assertFailsWith<SignInNotAnswered> { client(404, gatewayPage, "text/html").refresh("refresh-1") }
        assertFailsWith<SignInNotAnswered> { client(400, """{"error":"invalid_request"}""").refresh("refresh-1") }
        assertFailsWith<SignInNotAnswered> { client(400, gatewayPage, "text/html").refresh("refresh-1") }
    }

    @Test
    fun issue20_aRefusedGrantIsARefusal() = runTest {
        assertNull(client(400, """{"error":"invalid_grant","error_description":"Token is not active"}""").refresh("refresh-1"))
        assertNull(client(401, """{"error":"invalid_client"}""").refresh("refresh-1"))
        assertNull(client(401, "").refresh("refresh-1"))
    }

    @Test
    fun aRenewalGivesTheTokensAndKeepsTheRefreshTokenWhereNoNewOneComes() = runTest {
        val renewed = client(200, """{"access_token":"access-2","refresh_token":"refresh-2","expires_in":300}""").refresh("refresh-1")
        assertEquals("access-2", renewed?.accessToken)
        assertEquals("refresh-2", renewed?.refreshToken)
        val kept = client(200, """{"access_token":"access-2","expires_in":300}""").refresh("refresh-1")
        assertEquals("refresh-1", kept?.refreshToken)
    }
}
