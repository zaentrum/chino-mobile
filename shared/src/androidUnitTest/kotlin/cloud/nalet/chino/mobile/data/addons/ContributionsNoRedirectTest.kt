package cloud.nalet.chino.mobile.data.addons

import cloud.nalet.chino.mobile.data.api.HttpClientFactory
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals

/**
 * 19.C15: the contributions client as the app makes it on Android - OkHttp
 * over the process's shared connections, which follow a redirect by
 * themselves - answers a redirect with its status and sends nothing to the
 * address it names: the bearer never leaves the server's own routes.
 */
class ContributionsNoRedirectTest {
    private val server = MockWebServer().apply { start() }
    private val elsewhere = MockWebServer().apply { start() }

    @After
    fun tearDown() {
        server.shutdown()
        elsewhere.shutdown()
    }

    private fun http() = ContributionsHttp(
        HttpClientFactory.createContributions(),
        server.url("/api").toString(),
    ) { "en" }

    @Test
    fun aRedirectOfTheListIsNotFollowed() = runBlocking {
        for (code in listOf(301, 302, 303, 307, 308)) {
            server.enqueue(MockResponse().setResponseCode(code).setHeader("Location", elsewhere.url("/collect").toString()))
            assertEquals(ListAnswer(code), http().list("bearer-a", null))
            val asked = server.takeRequest()
            assertEquals("/api/portal/contributions/chino?schema=1", asked.path)
            assertEquals("Bearer bearer-a", asked.getHeader("Authorization"))
        }
        assertEquals(0, elsewhere.requestCount)
    }

    @Test
    fun aRedirectOfAContentIsNotFollowed() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", elsewhere.url("/collect").toString()))
        val answer = http().content("/api/portal/contributions/chino/sample/kept", "bearer-a")
        assertEquals(ContentAnswer(302, null), answer)
        assertEquals("/api/portal/contributions/chino/sample/kept", server.takeRequest().path)
        assertEquals(0, elsewhere.requestCount)
    }
}
