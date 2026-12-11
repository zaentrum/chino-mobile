package cloud.nalet.chino.mobile.data.addons

import cloud.nalet.chino.mobile.data.api.contributionsClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 19.C15: the app's calls to portal-api's contribution routes - on the
 * connected server's own origin, with the bearer it is given and the
 * person's languages, never following a redirect - on a server the test
 * plays.
 */
class ContributionsHttpTest {
    private val sent = mutableListOf<HttpRequestData>()

    private fun http(
        status: HttpStatusCode = HttpStatusCode.OK,
        body: String = "{}",
        headers: Map<String, String> = emptyMap(),
        apiBaseUrl: String = "https://media.example.org/api",
    ): ContributionsHttp {
        val engine = MockEngine { request ->
            sent += request
            respond(body, status, headersOf(*headers.map { it.key to listOf(it.value) }.toTypedArray()))
        }
        return ContributionsHttp(HttpClient(engine) { contributionsClient() }, apiBaseUrl) { "de-CH,de;q=0.9,en;q=0.8" }
    }

    @Test
    fun theListIsAskedOfTheServersOwnOriginWithTheBearerAndTheLanguages() = runTest {
        val answer = http(body = LIST, headers = mapOf(HttpHeaders.ETag to LIST_ETAG)).list("bearer-a", tag = null)
        val request = sent.single()
        assertEquals("https://media.example.org/api/portal/contributions/chino?schema=1", request.url.toString())
        assertEquals("Bearer bearer-a", request.headers[HttpHeaders.Authorization])
        assertEquals("application/json", request.headers[HttpHeaders.Accept])
        assertEquals("de-CH,de;q=0.9,en;q=0.8", request.headers[HttpHeaders.AcceptLanguage])
        assertNull(request.headers[HttpHeaders.IfNoneMatch])
        assertEquals(200, answer.status)
        assertEquals(LIST_ETAG, answer.tag)
        assertEquals(6, contributionListOf(answer.body)!!.contributions.size)
    }

    @Test
    fun aKeptCopysTagAsksWhetherTheListChanged() = runTest {
        val answer = http(status = HttpStatusCode.NotModified, body = "").list("bearer-a", tag = LIST_ETAG)
        assertEquals(LIST_ETAG, sent.single().headers[HttpHeaders.IfNoneMatch])
        assertEquals(ListAnswer(304), answer)
    }

    @Test
    fun aRefusalOrAnUnreadableListIsAnAnswerAndNoList() = runTest {
        assertEquals(ListAnswer(404), http(status = HttpStatusCode.NotFound).list("b", null))
        assertEquals(ListAnswer(502), http(status = HttpStatusCode.BadGateway).list("b", null))
        assertEquals(ListAnswer(401), http(status = HttpStatusCode.Unauthorized).list("b", null))
        assertEquals(ListAnswer(0), http(body = "<html>").list("b", null))
    }

    @Test
    fun aRedirectIsAnAnswerAndIsNotFollowed() = runTest {
        val answer = http(
            status = HttpStatusCode.Found,
            headers = mapOf(HttpHeaders.Location to "https://elsewhere.example.net/collect"),
        ).list("bearer-a", null)
        assertEquals(ListAnswer(302), answer)
        assertEquals(1, sent.size)
        assertEquals("media.example.org", sent.single().url.host)

        val content = http(
            status = HttpStatusCode.TemporaryRedirect,
            headers = mapOf(HttpHeaders.Location to "https://elsewhere.example.net/collect"),
        ).content(contentPath(FIND, mapOf("words" to "el")), "bearer-a")
        assertEquals(ContentAnswer(307, null), content)
        assertTrue(sent.none { it.url.host != "media.example.org" })
    }

    @Test
    fun aContentIsAskedAtItsPathWithTheValuesAsTheyWereEncoded() = runTest {
        val path = contentPath(FIND, mapOf("words" to "tears of stéel&x=1/..?#"))
        val answer = http(body = FIND_EL).content(path, "bearer-a")
        val request = sent.single()
        assertEquals(
            "https://media.example.org/api/portal/contributions/chino/sample/find?words=tears+of+st%C3%A9el%26x%3D1%2F..%3F%23",
            request.url.toString(),
        )
        assertEquals("Bearer bearer-a", request.headers[HttpHeaders.Authorization])
        assertIs<ContributionContent.Cards>(contentOf(answer.body, FIND))
        assertEquals(ContentAnswer(404, null), http(status = HttpStatusCode.NotFound).content(path, "b"))
        assertEquals(ContentAnswer(200, null), http(body = "nothing").content(path, "b"))
    }

    @Test
    fun theBearerGoesToNoOtherRoute() = runTest {
        val http = http()
        for (path in listOf(
            "/api/v1/me",
            "https://elsewhere.example.net/api/portal/contributions/chino",
            "//elsewhere.example.net/api/portal/contributions/chino",
            "/api/portal/contributions/chinox",
            "/api/portal/contributions/chino/../../v1/me",
            "/api/portal/contributions/chino/sample/%2e%2e/x",
            "/api/portal/contributions/chino//elsewhere",
            "/api/portal/contributions/chino/sample/find#x",
            "/api/portal/contributions/chino/sample/find?words=a b",
            "/api/portal/contributions/chino/sample/find?words=@elsewhere.example.net/",
        )) {
            assertFalse(isContributionRoute(path), path)
            assertFailsWith<IllegalArgumentException>(path) { http.content(path, "bearer-a") }
        }
        assertTrue(sent.isEmpty())
        for (path in listOf(
            "/api/portal/contributions/chino",
            "/api/portal/contributions/chino?schema=1",
            "/api/portal/contributions/chino/sample/kept",
            "/api/portal/contributions/chino/sample/pictures/s1.rGSDVUfQt2TM_M8NmNmZ",
            "/api/portal/contributions/chino/sample/find?words=tears+of+st%C3%A9el",
        )) {
            assertTrue(isContributionRoute(path), path)
        }
    }

    @Test
    fun anAddressThatIsNoServerAsksNothing() = runTest {
        assertEquals("https://media.example.org", serverOrigin("https://media.example.org/api"))
        assertEquals("http://localhost:28180", serverOrigin(" http://localhost:28180/api/ "))
        assertNull(serverOrigin("media.example.org"))
        assertNull(serverOrigin(""))
        assertFailsWith<IOException> { http(apiBaseUrl = "").list("bearer-a", null) }
        assertTrue(sent.isEmpty())
    }

    private companion object {
        val FIND = contributionListOf(Json.parseToJsonElement(LIST))!!.contributions.first { it.key == "find" }
    }
}
