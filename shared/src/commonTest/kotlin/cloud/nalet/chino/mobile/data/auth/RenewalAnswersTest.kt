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
 * (issues 20 and 92). Refused - null, and the person signs in again - only
 * where the service says the grant no longer holds: `invalid_grant`, with a
 * 400 or a 401. Every other answer without tokens is no answer, thrown as one
 * that did not reach the server: a server error, a timeout, too many
 * requests, a success with a page in place of the tokens, any other status or
 * another error, a 401 among them.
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
        val body = """{"error":"invalid_grant","error_description":"Token is not active"}"""
        assertNull(client(400, body).refresh("refresh-1"))
        assertNull(client(401, body).refresh("refresh-1"))
    }

    @Test
    fun issue92_a401ThatSaysNothingOfTheSignInIsNoAnswer() = runTest {
        val answers = listOf(
            """{"error":"invalid_client"}""" to "application/json",
            """{"error":"unauthorized_client"}""" to "application/json",
            """{"message":"invalid_grant"}""" to "application/json",
            "" to "text/plain",
            "invalid_grant" to "text/plain",
            gatewayPage to "text/html",
        )
        for ((body, type) in answers) {
            val failure = assertFailsWith<SignInNotAnswered>("401 $body") { client(401, body, type).refresh("refresh-1") }
            // The screens say "Can't reach the server." of it.
            assertEquals(LoadFailure.NoAnswer, failure.loadFailure(singleThing = false), "401 $body")
        }
    }

    @Test
    fun issue92_aServerErrorThatNamesTheGrantIsNoAnswer() = runTest {
        assertFailsWith<SignInNotAnswered> { client(503, """{"error":"invalid_grant"}""").refresh("refresh-1") }
    }

    @Test
    fun aRenewalGivesTheTokensAndKeepsTheRefreshTokenWhereNoNewOneComes() = runTest {
        val renewed = client(200, """{"access_token":"access-2","refresh_token":"refresh-2","expires_in":300}""").refresh("refresh-1")
        assertEquals("access-2", renewed?.accessToken)
        assertEquals("refresh-2", renewed?.refreshToken)
        val kept = client(200, """{"access_token":"access-2","expires_in":300}""").refresh("refresh-1")
        assertEquals("refresh-1", kept?.refreshToken)
    }

    @Test
    fun aSuccessWithAnEmptyOrNoAccessTokenIsNoAnswer() = runTest {
        for (body in listOf(
            """{"access_token":"","refresh_token":"refresh-2","expires_in":300}""",
            """{"access_token":"  ","refresh_token":"refresh-2","expires_in":300}""",
            """{"access_token":null,"refresh_token":"refresh-2","expires_in":300}""",
            """{"refresh_token":"refresh-2","expires_in":300}""",
        )) {
            val failure = assertFailsWith<SignInNotAnswered>(body) { client(200, body).refresh("refresh-1") }
            assertEquals(LoadFailure.NoAnswer, failure.loadFailure(singleThing = false), body)
        }
    }

    @Test
    fun aRenewalWithAnEmptyRefreshTokenKeepsTheOneItHad() = runTest {
        for (empty in listOf("", " ")) {
            val renewed = client(200, """{"access_token":"access-2","refresh_token":"$empty","expires_in":300}""").refresh("refresh-1")
            assertEquals("access-2", renewed?.accessToken)
            assertEquals("refresh-1", renewed?.refreshToken)
        }
    }
}
