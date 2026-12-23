package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.auth.StreamTokenManager
import cloud.nalet.chino.mobile.data.downloads.DownloadFailure
import cloud.nalet.chino.mobile.data.downloads.DownloadOffer
import cloud.nalet.chino.mobile.data.downloads.DownloadPlanner
import cloud.nalet.chino.mobile.data.downloads.DownloadStarts
import cloud.nalet.chino.mobile.data.notices.NoticesRepository
import cloud.nalet.chino.mobile.data.telemetry.Telemetry
import cloud.nalet.chino.mobile.feedback.BugReporter
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Another account signed in while something asked for the first one is on its
 * way (issue 102): what is sent in the background still goes as the first,
 * and what is answered for it is not kept for the second.
 */
class AnswerForAnEarlierAccountTest {
    private val dispatcher = StandardTestDispatcher()

    /** The account signed in now. */
    private var account: String? = "first"

    /** The server's answers, held back until it completes; those of the
     *  paths that end in [heldPath] alone. */
    private var held: CompletableDeferred<Unit>? = null
    private var heldPath = ""

    /** Answers on the test's clock. */
    private val server = serverOn(dispatcher)

    /** One for what works on threads of its own: on the test's clock its
     *  time limits could be over at once. */
    private fun serverOnItsOwnThreads() = serverOn(null)

    private fun serverOn(where: CoroutineDispatcher?) = FakeServer(dispatcher = where, signedIn = { account }) { request ->
        val path = request.url.encodedPath
        val who = request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer token-of-")
        if (path.endsWith(heldPath)) held?.await()
        when {
            path.endsWith("/v1/me/stream-token") -> respondJson("""{"stream_token":"stream-of-$who","expires_at":"2026-10-06T22:00:00Z"}""")
            path.endsWith("/v1/me/watchlist") || path.endsWith("/v1/me/likes") -> respondJson("""{"items":["film-of-$who"]}""")
            path.endsWith("/v1/me/watchlists") ->
                respondJson("""{"lists":[{"id":"list-of-$who","name":"Later","itemCount":0,"createdAt":"2026-11-18T10:00:00Z"}]}""")
            path.endsWith("/v1/me/watchlists/memberships") -> respondJson("""{"memberships":{"film":["list-of-$who"]}}""")
            path.endsWith("/v1/notices") -> respondJson(
                """{"notices":[{"id":"n","addon":"example","addonTitle":"Example","addonIcon":"puzzle","title":"Ready","body":"","link":"",""" +
                    """"itemId":"","createdAt":"2026-10-05T07:58:00Z","readAt":null}],"unread":1,"available":true}""",
            )
            path.endsWith("/play/info") -> respondJson("""{"mode":"transcode","duration_ms":7200000}""")
            else -> respondJson("{}")
        }
    }

    private fun bearers(server: FakeServer = this.server) = server.requests.map { it.headers[HttpHeaders.Authorization]?.removePrefix("Bearer token-of-") }

    /** The second account signed in, then the answers let through. */
    private fun switchThenAnswer() {
        account = "second"
        held?.complete(Unit)
        held = null
    }

    @Test
    fun aStreamTokenOfTheFirstGoesToItsCallerAloneAndTheNextIsTheSeconds() = runTest(dispatcher) {
        val tokens = StreamTokenManager(server.api, { account }) { 1_759_700_000_000L }
        held = CompletableDeferred()
        val asked = async { tokens.valid() }
        runCurrent()
        switchThenAnswer()

        assertEquals("stream-of-first", asked.await())
        assertNull(tokens.current.value)
        assertEquals("stream-of-second", tokens.valid())
        assertEquals("stream-of-second", tokens.current.value)
        // Kept, and the second's alone: the first signed in again gets its own.
        assertEquals("stream-of-second", tokens.valid())
        assertEquals(2, server.requests.size)
        account = "first"
        assertEquals("stream-of-first", tokens.valid())
    }

    @Test
    fun theFirstsLikesAndWatchlistAreNotKeptForTheSecond() = runTest(dispatcher) {
        val flags = UserFlagsRepository(server.api, this, accountNow = { account }, bearerOf = { "token-of-$it" })
        for (list in listOf("/watchlist", "/likes")) {
            flags.clear()
            account = "first"
            heldPath = list
            held = CompletableDeferred()
            val asked = launch { flags.warm() }
            runCurrent()
            switchThenAnswer()
            asked.join()
            val kept = if (list == "/likes") flags.likes else flags.watchlist
            assertEquals(emptySet(), kept.value, list)
            // The next one asks for the second.
            flags.warm()
            assertEquals(setOf("film-of-second"), kept.value, list)
        }
    }

    @Test
    fun theFirstsListsAreNotKeptForTheSecond() = runTest(dispatcher) {
        val lists = WatchlistsRepository(server.api, this, accountNow = { account }, bearerOf = { "token-of-$it" })
        held = CompletableDeferred()
        val asked = async { lists.warmLists() }
        val members = launch { lists.warmMemberships(listOf("film")) }
        runCurrent()
        switchThenAnswer()

        assertIs<NotSignedInNow>(asked.await())
        members.join()
        assertTrue(lists.lists.value.isEmpty(), "${lists.lists.value}")
        assertTrue(lists.memberships.value.isEmpty(), "${lists.memberships.value}")
        assertNull(lists.warmLists())
        assertEquals(listOf("list-of-second"), lists.lists.value.map { it.id })
    }

    @Test
    fun aNoticeReadAndAnEventGoAsTheAccountTheyWereMadeFor() = runTest(dispatcher) {
        val notices = NoticesRepository(server.api, this, account = { account })
        val telemetry = Telemetry(server.api, emptyMap(), this).apply { setActiveAccount("first") }
        notices.refresh()
        server.requests.clear()

        notices.readAll()
        telemetry.event("play")
        // Not begun before the second is signed in.
        account = "second"
        advanceUntilIdle()
        assertEquals(listOf<String?>("first", "first"), bearers())

    }

    @Test
    fun aReportGoesAsTheAccountItWasMadeFor() = runTest(dispatcher) {
        // Made for the first, whom the report alone knows: the one signed in
        // is another by the time it goes, on its own threads.
        account = "second"
        val server = serverOnItsOwnThreads()
        val reporter = BugReporter(server.api, emptyMap(), account = { "first" })
        reporter.report(kind = "error", description = "x")
        reporter.reportsEnded()
        assertEquals(listOf<String?>("first"), bearers(server))
    }

    @Test
    fun aDownloadIsWorkedOutAsTheAccountThatAskedForIt() = runTest(dispatcher) {
        val server = serverOnItsOwnThreads()
        val planner = DownloadPlanner(
            api = server.api, streamToken = { "T" }, apiBase = { "https://media.example.com/api" }, caps = { "" }, account = { account },
        )
        val signedIn = MutableStateFlow(account)
        val starts = DownloadStarts(this, signedIn) { id ->
            planner.offer(id, 720, null)
            DownloadFailure.StreamOnly
        }
        starts.start("film")
        account = "second"
        signedIn.value = "second"
        // The planner reads in a scope of its own.
        coroutineContext.job.children.toList().joinAll()

        assertEquals(listOf<String?>("first"), bearers(server))
        // Why it could not start is said to the one that asked alone.
        assertEquals(emptySet(), starts.workingFor("first"))
        assertTrue(starts.failed.value.isEmpty(), "${starts.failed.value}")
        // What was read for the first answers nothing the second asks.
        assertEquals(DownloadOffer.StreamOnly, planner.offer("film", 720, null))
        assertEquals(listOf<String?>("first", "second"), bearers(server))
    }

    @Test
    fun aCountThatWaitedItsTurnIsAskedAndKeptAsTheAccountItWasMadeFor() = runTest(dispatcher) {
        val planner = DownloadPlanner(
            api = server.api, streamToken = { "T" }, apiBase = { "https://media.example.com/api" }, caps = { "" }, account = { account },
        )
        held = CompletableDeferred()
        // Two at a time: the third waits for its turn.
        val counts = listOf("e1", "e2", "e3").map { async { planner.canCome(it) } }
        runCurrent()
        assertEquals(2, server.requests.size)
        switchThenAnswer()
        counts.awaitAll()
        assertEquals(listOf<String?>("first", "first", "first"), bearers())
        // The second's own count of it is asked for.
        planner.canCome("e3")
        assertEquals("second", bearers().last())
        assertEquals(4, server.requests.size)
    }
}
