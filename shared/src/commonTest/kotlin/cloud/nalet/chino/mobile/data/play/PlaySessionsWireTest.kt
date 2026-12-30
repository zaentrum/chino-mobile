package cloud.nalet.chino.mobile.data.play

import cloud.nalet.chino.mobile.data.api.ChinoJson
import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import io.ktor.client.request.HttpRequestData
import io.ktor.content.TextContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The requests of a play session as chino-api takes them, over the app's
 *  client: the paths, the bodies, whose sign-in, and the refusals read back. */
class PlaySessionsWireTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var signedIn = "anna"
    private var refusal: Pair<HttpStatusCode, String>? = null

    private val server = FakeServer(accessToken = { "annas-token" }) { request ->
        val refused = refusal
        if (refused != null) {
            respondJson(refused.second, refused.first)
        } else {
            respondJson(
                """{"id":"s1","stream":"pass","expiresAt":"2026-12-22T23:00:00Z","beatSeconds":30,"maxHeight":null}""",
                HttpStatusCode.Created,
            )
        }
    }

    private val sessions = PlaySessions(
        api = server.api,
        scope = scope,
        accountNow = { signedIn },
        bearerOf = { "$it-own-token" },
        installationId = { "0123456789abcdef0123456789abcdef" },
        screen = { PlayScreenName("Pocket", "phone") },
        client = "chino-mobile-android",
    )

    @AfterTest
    fun stop() = scope.cancel()

    private fun HttpRequestData.json() = Json.parseToJsonElement((body as TextContent).text)

    private fun HttpRequestData.line() = "${method.value} ${url.encodedPath}"

    @Test
    fun theOpeningNamesTheKindTheTitleAndThisDevice() = runTest {
        sessions.play("film", "trailer-1").state.first { it is SessionState.Open }

        val sent = server.requests.single()
        assertEquals("POST /api/v1/play/sessions", sent.line())
        assertEquals("Bearer annas-token", sent.headers[HttpHeaders.Authorization])
        assertEquals(
            Json.parseToJsonElement(
                """{"kind":"play","itemId":"film","extraId":"trailer-1","client":"chino-mobile-android",
                "device":{"id":"0123456789abcdef0123456789abcdef","name":"Pocket","kind":"phone"}}""",
            ),
            sent.json(),
        )
    }

    @Test
    fun aBeatSaysNoneByNullAndLeavesOutWhatIsNotKnown() = runTest {
        val devices = PlaySessions(
            api = server.api,
            scope = scope,
            accountNow = { signedIn },
            bearerOf = { "$it-own-token" },
            installationId = { "0123456789abcdef0123456789abcdef" },
            screen = { PlayScreenName("Pocket", "phone") },
            client = "chino-mobile-android",
            tellsMore = { true },
        )
        val session = devices.play("film")
        session.state.first { it is SessionState.Open }
        session.report(
            PlayReport(
                positionSec = 5,
                shows = PlayerShows(durationSec = 100, rate = 1.0, audio = "audio/1", subtitle = Shown(null), volume = 80, muted = false),
            ),
        )
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (server.requests.size < 2) delay(10) } }

        assertEquals("POST /api/v1/play/sessions/s1/beat", server.requests.last().line())
        assertEquals(
            Json.parseToJsonElement(
                """{"state":"playing","itemId":"film","positionSec":5,"durationSec":100,"rate":1.0,
                "audio":"audio/1","subtitle":null,"volume":80,"muted":false}""",
            ),
            server.requests.last().json(),
        )
    }

    @Test
    fun theSessionAPassIsOfIsFoundForTheImagesThatCarryIt() = runTest {
        val session = sessions.play("film")
        session.state.first { it is SessionState.Open }

        assertEquals(session, sessions.holding("pass"))
        assertNull(sessions.holding("the-stream-token"))
    }

    @Test
    fun aCastIsAScreenOfItsOwn() = runTest {
        sessions.cast("film", null, "Living Room TV").state.first { it is SessionState.Open }

        assertEquals(
            PlayDevice("0123456789abcdef0123456789abcdef/cast", "Living Room TV", "tv"),
            ChinoJson.decodeFromString<OpenPlaySession>((server.requests.single().body as TextContent).text).device,
        )
    }

    @Test
    fun aVisitToZapIsAKindOfItsOwn() = runTest {
        sessions.zap("film").state.first { it is SessionState.Open }

        assertEquals("zap", ChinoJson.decodeFromString<OpenPlaySession>((server.requests.single().body as TextContent).text).kind)
    }

    @Test
    fun itEndsWithItsOpenersSignInOnceAnotherAccountIsSignedIn() = runTest {
        val session = sessions.play("film")
        session.state.first { it is SessionState.Open }
        signedIn = "ben"

        session.close().join()

        val end = server.requests.last()
        assertEquals(HttpMethod.Delete, end.method)
        assertEquals("/api/v1/play/sessions/s1", end.url.encodedPath)
        assertEquals("Bearer anna-own-token", end.headers[HttpHeaders.Authorization])
    }

    @Test
    fun theLimitIsReadFromTheRefusalsBody() = runTest {
        refusal = HttpStatusCode.Conflict to
            """{"error":"too_many_streams","maxStreams":1,"sessions":[{"id":"a","device":{"name":"Desk","kind":"computer"},"startedAt":"2026-12-22T17:50:00.5Z"}],"detail":"x"}"""

        val busy = sessions.play("film").state.first { it !is SessionState.Opening }

        assertEquals(
            SessionState.Busy(1, listOf(OtherPlaySession("a", OtherPlaySession.Screen("Desk", "computer"), startedAt = "2026-12-22T17:50:00.5Z"))),
            busy,
        )
    }
}
