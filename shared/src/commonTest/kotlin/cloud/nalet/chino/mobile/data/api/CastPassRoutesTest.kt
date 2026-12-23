package cloud.nalet.chino.mobile.data.api

import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Change 14.C7: the phone asks the server for a cast pass for each title it
 * loads on the TV, and tells it when it stops casting (chino-api, "Casting to
 * the TV app"). Against a fake server.
 */
class CastPassRoutesTest {
    @Test
    fun change14_C7_aCastPassIsAskedForTheTitleWithTheAccountsBearer() = runTest {
        val server = FakeServer(accessToken = { "access-a" }) {
            respondJson(
                """{"cast_pass":"cpass_q3Vexample","item_id":"e3","expires_at":"2026-12-13T20:01:00Z"}""",
                HttpStatusCode.Created,
            )
        }

        val pass = server.api.castPass("e3")

        assertEquals("cpass_q3Vexample", pass.castPass)
        val sent = server.requests.single()
        assertEquals(HttpMethod.Post, sent.method)
        assertEquals("/api/v1/me/items/e3/cast-pass", sent.url.encodedPath)
        assertEquals("Bearer access-a", sent.headers["Authorization"])
    }

    @Test
    fun change14_C7_aPassTheServerWontGiveIsItsStatus() = runTest {
        val server = FakeServer(accessToken = { "access-a" }) {
            respondJson("""{"error":"cast_pass_limit"}""", HttpStatusCode.TooManyRequests)
        }

        val e = assertFailsWith<ApiStatusException> { server.api.castPass("e3") }

        assertEquals(429, e.status)
    }

    @Test
    fun change14_C7_stopCastingEndsTheTitlesSessionsOnTheServer() = runTest {
        val server = FakeServer(accessToken = { "access-a" }) { respondJson("", HttpStatusCode.NoContent) }

        server.api.endCastSessions("e3", bearer = "access-b")

        val sent = server.requests.single()
        assertEquals(HttpMethod.Delete, sent.method)
        assertEquals("/api/v1/me/cast-sessions", sent.url.encodedPath)
        assertEquals("e3", sent.url.parameters["item"])
        assertEquals("Bearer access-b", sent.headers["Authorization"])
    }
}
