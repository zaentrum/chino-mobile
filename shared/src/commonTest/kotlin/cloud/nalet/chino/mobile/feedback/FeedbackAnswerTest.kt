package cloud.nalet.chino.mobile.feedback

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The answer to a filed report (issue 25): the server leaves the ticket's
 * link out, or empty, when its tracker is not to be named to the app. Such an
 * answer is a filed report all the same, with no link to show.
 */
class FeedbackAnswerTest {
    private fun reporterAnswering(body: String, store: PendingReportStore? = null): BugReporter =
        BugReporter(
            api = FakeServer { respondJson(body, HttpStatusCode.Created) }.api,
            staticContext = mapOf("client" to "test"),
            account = { null },
            pendingStore = store,
        )

    @Test
    fun issue25_anAnswerWithoutALinkIsAFiledReport() = runTest {
        val filed = reporterAnswering("""{"id":7}""").reportManual(description = "the player stops")

        assertEquals(7L, filed.id)
        assertNull(filed.link)
    }

    @Test
    fun issue25_anAnswerWithAnEmptyLinkIsAFiledReportWithNoLink() = runTest {
        val filed = reporterAnswering("""{"id":8,"url":"","duplicate":true}""").reportManual(description = "the player stops")

        assertEquals(8L, filed.id)
        assertTrue(filed.duplicate)
        assertNull(filed.link)
    }

    @Test
    fun issue25_anAnswerWithALinkShowsIt() = runTest {
        val filed = reporterAnswering("""{"id":9,"url":"https://media.example.com/bugs/9"}""")
            .reportManual(description = "the player stops")

        assertEquals("https://media.example.com/bugs/9", filed.link)
    }

    @Test
    fun issue25_aCrashReportAnsweredWithoutALinkIsNotKeptToBeSentAgain() = runTest {
        val store = object : PendingReportStore {
            val files = mutableListOf(
                PendingReportFile("crash-1.json", """{"kind":"crash","description":"a stack"}"""),
            )

            override suspend fun list(): List<PendingReportFile> = files.toList()
            override suspend fun delete(name: String) {
                files.removeAll { it.name == name }
            }
        }

        reporterAnswering("""{"id":10}""", store).flushPending()

        assertEquals(emptyList(), store.files)
    }
}
