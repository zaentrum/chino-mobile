package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.api.respondText
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The likes, the watchlist marks, the lists and what is in them are shown to
 * the account they are of alone: from the moment another one is signed in,
 * or nobody, none of them is there, before anything new is loaded.
 */
class MarksOfAnEarlierAccountTest {
    private val dispatcher = StandardTestDispatcher()
    private val signedIn = MutableStateFlow<String?>("anna")

    /** Whether the server takes writes. */
    private var takesWrites = true

    /** Anna has the film everywhere, Ben nothing but lists of his own. */
    private val server = FakeServer(dispatcher = dispatcher, signedIn = { signedIn.value }) { request ->
        val path = request.url.encodedPath
        val anna = request.headers[HttpHeaders.Authorization] == "Bearer token-of-anna"
        when {
            request.method != HttpMethod.Get && !path.endsWith("/memberships") ->
                if (takesWrites) respond("", HttpStatusCode.NoContent) else respondText("busy", HttpStatusCode.ServiceUnavailable)
            path.endsWith("/v1/me/watchlist") || path.endsWith("/v1/me/likes") -> respondJson(if (anna) """{"items":["film"]}""" else """{"items":[]}""")
            path.endsWith("/memberships") -> respondJson(if (anna) """{"memberships":{"film":["hers"]}}""" else """{"memberships":{}}""")
            else -> respondJson(
                """{"lists":[{"id":"${if (anna) "hers" else "his"}","name":"Later","itemCount":1,"createdAt":"2026-11-18T10:00:00Z"}]}""",
            )
        }
    }

    private val bearerOf: suspend (String) -> String? = { id -> "token-of-$id".takeIf { signedIn.value == id } }

    /** What a screen is given of [state] while it stays open. */
    private fun <T> kotlinx.coroutines.test.TestScope.drawn(state: StateFlow<T>): List<T> =
        mutableListOf<T>().also { shown -> backgroundScope.launch { state.collect { shown += it } } }

    @Test
    fun aSwitchAndASignOutHideThemAtOnce() = runTest(dispatcher) {
        for (next in listOf("ben", null)) {
            signedIn.value = "anna"
            val flags = UserFlagsRepository(server.api, this, signedIn, bearerOf)
            val lists = WatchlistsRepository(server.api, this, signedIn, bearerOf)
            flags.warm()
            assertNull(lists.warmLists())
            lists.warmMemberships(listOf("film"))
            assertEquals(setOf("film"), flags.watchlist.value)
            assertEquals(setOf("film"), flags.likes.value)
            assertEquals(listOf("hers"), lists.lists.value.map { it.id })
            assertEquals(setOf("hers"), lists.membershipsFor("film"))
            val openPage = drawn(flags.watchlist)
            runCurrent()

            signedIn.value = next
            // Read in the same moment: nothing ran in between.
            assertTrue(flags.watchlist.value.isEmpty(), "for $next")
            assertTrue(flags.likes.value.isEmpty(), "for $next")
            assertTrue(lists.lists.value.isEmpty(), "for $next")
            assertTrue(lists.memberships.value.isEmpty(), "for $next")
            assertFalse(lists.isMembershipKnown("film"), "for $next")
            runCurrent()
            assertEquals(listOf(setOf("film"), emptySet()), openPage, "for $next")
        }
    }

    @Test
    fun theNextAccountsPressAddsAndNeverTakesOutWhatIsNotItsOwn() = runTest(dispatcher) {
        val flags = UserFlagsRepository(server.api, this, signedIn, bearerOf)
        flags.warm()
        signedIn.value = "ben"
        server.requests.clear()
        // The watchlist button, as the page presses it.
        flags.setWatchlist("film", "film" !in flags.watchlist.value)
        advanceUntilIdle()
        val sent = server.requests.single()
        assertEquals(HttpMethod.Put, sent.method)
        assertEquals("Bearer token-of-ben", sent.headers[HttpHeaders.Authorization])
    }

    @Test
    fun eachAccountIsAskedForItsOwn() = runTest(dispatcher) {
        val flags = UserFlagsRepository(server.api, this, signedIn, bearerOf)
        val lists = WatchlistsRepository(server.api, this, signedIn, bearerOf)
        flags.warm()
        lists.warmLists()
        lists.warmMemberships(listOf("film"))
        signedIn.value = "ben"
        flags.warm()
        lists.warmLists()
        lists.warmMemberships(listOf("film"))
        assertTrue(flags.watchlist.value.isEmpty())
        assertEquals(listOf("his"), lists.lists.value.map { it.id })
        assertEquals(emptySet(), lists.membershipsFor("film"))
        // Back to her: asked for again, not his.
        signedIn.value = "anna"
        assertTrue(lists.lists.value.isEmpty())
        flags.warm()
        lists.warmLists()
        assertEquals(setOf("film"), flags.likes.value)
        assertEquals(listOf("hers"), lists.lists.value.map { it.id })
    }

    @Test
    fun aPressThatFailedAfterASwitchIsUndoneForItsOwnAccountAlone() = runTest(dispatcher) {
        val flags = UserFlagsRepository(server.api, this, signedIn, bearerOf)
        val lists = WatchlistsRepository(server.api, this, signedIn, bearerOf)
        flags.warm()
        lists.warmLists()
        flags.setLike("show", true)
        lists.setMembership("show", "hers", true)
        // Ben is signed in before they go: not sent, and nothing of his.
        signedIn.value = "ben"
        advanceUntilIdle()
        assertTrue(flags.likes.value.isEmpty())
        assertTrue(lists.memberships.value.isEmpty())
        signedIn.value = "anna"
        assertEquals(setOf("film"), flags.likes.value)
        // Hers were never read: not known, and not "in no list" (issue 112).
        assertNull(lists.membershipsFor("show"))

        // Refused by the server for the one signed in: undone as before.
        takesWrites = false
        flags.setLike("show", true)
        assertEquals(setOf("film", "show"), flags.likes.value)
        advanceUntilIdle()
        assertEquals(setOf("film"), flags.likes.value)
    }
}
