package cloud.nalet.chino.mobile.data.play

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.requestLog
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.feedback.BugReporter
import cloud.nalet.chino.mobile.feedback.PendingReportFile
import cloud.nalet.chino.mobile.feedback.PendingReportStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A session's pass is in no log and no report. */
class PassesTest {
    private val link = "https://media.example.com/api/v1/items/m1/play/master.m3u8?caps=aac&stream=SECRET.pass-1_x&q=high"

    @Test
    fun aLinkKeepsAllButWhatSignsIt() {
        assertEquals(
            "at https://media.example.com/api/v1/items/m1/play/master.m3u8?caps=aac&stream=…&q=high) and ?stream=… done",
            withoutPasses("at $link) and ?stream=other done"),
        )
    }

    @Test
    fun theRequestLogOfABetaBuildLeavesThePassOut() = runTest {
        val lines = mutableListOf<String>()
        val http = HttpClient(MockEngine { respond("", HttpStatusCode.OK) }) {
            requestLog(beta = true, sink = object : Logger {
                override fun log(message: String) {
                    lines += message
                }
            })
        }

        http.get(link)

        val logged = lines.joinToString("\n")
        assertTrue("master.m3u8" in logged, logged)
        assertTrue("SECRET" !in logged, logged)
    }

    @Test
    fun theRequestLogOfABetaBuildLeavesTheSessionsIdOut() = runTest {
        val lines = mutableListOf<String>()
        val http = HttpClient(MockEngine { respond("", HttpStatusCode.NoContent) }) {
            requestLog(beta = true, sink = object : Logger {
                override fun log(message: String) {
                    lines += message
                }
            })
        }

        http.get("https://media.example.com/api/v1/play/sessions/SECRET-id-1/beat")
        http.get("https://media.example.com/api/v1/play/sessions/SECRET-id-2")

        val logged = lines.joinToString("\n")
        assertTrue("play/sessions/…/beat" in logged, logged)
        assertTrue("SECRET" !in logged, logged)
    }

    @Test
    fun noReportCarriesAPass() = runTest {
        val sent = mutableListOf<String>()
        val server = FakeServer { request ->
            sent += request.body.toByteArray().decodeToString()
            respondJson("""{"id":1}""", HttpStatusCode.Created)
        }
        val store = object : PendingReportStore {
            override suspend fun list() = listOf(PendingReportFile("crash-1.json", """{"kind":"crash","description":"at $link"}"""))
            override suspend fun delete(name: String) = Unit
        }
        val reporter = BugReporter(server.api, staticContext = emptyMap(), account = { null }, pendingStore = store)

        reporter.reportManual(description = "stops at $link", context = mapOf("url" to link))
        reporter.report(kind = "player", title = "at $link", description = "stops at $link")
        reporter.reportsEnded()
        reporter.flushPending()

        assertEquals(3, sent.size)
        assertTrue(sent.none { "SECRET" in it }, sent.joinToString("\n"))
    }
}
