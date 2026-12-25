package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.api.respondText
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Issue 112: a title pressed on before its lists are read still shows every
 * list the server has it in.
 */
class UnknownListsTest {
    private val dispatcher = StandardTestDispatcher()
    private val signedIn = MutableStateFlow<String?>("viewer")
    private val bearerOf: suspend (String) -> String? = { "token-of-$it" }

    /** Whether the server takes each write, in the order they reach it; each
     *  is answered when the test says so. */
    private val verdicts = List(2) { CompletableDeferred<Boolean>() }
    private var writes = 0

    /** The lists the server has the title "film" in when it is asked. */
    private var memberOf = listOf("old")

    /** Holds a read's answer back where a test puts an open one here. */
    private var held = CompletableDeferred(Unit)

    private val server = FakeServer(signedIn = { signedIn.value }, dispatcher = dispatcher) { request ->
        when {
            request.method != HttpMethod.Get ->
                if (verdicts[writes++].await()) respond("", HttpStatusCode.NoContent)
                else respondText("refused", HttpStatusCode.InternalServerError)
            else -> {
                val answer = memberOf.joinToString(",", "[", "]") { "\"$it\"" }
                held.await()
                respondJson("""{"memberships":{"film":$answer}}""")
            }
        }
    }

    private fun TestScope.repository() = WatchlistsRepository(server.api, this, signedIn, bearerOf)

    private suspend fun WatchlistsRepository.read() = warmMemberships(listOf("film"))

    @Test
    fun issue112APressBeforeTheListsAreReadKeepsTheOthers() = runTest(dispatcher) {
        val lists = repository()
        lists.setMembership("film", "later", true)
        advanceUntilIdle()
        verdicts[0].complete(true)
        advanceUntilIdle()
        memberOf = listOf("old", "later")
        lists.read()

        assertEquals(setOf("old", "later"), lists.membershipsFor("film"))
    }

    @Test
    fun issue112APressWhileTheListsAreBeingReadKeepsTheOthers() = runTest(dispatcher) {
        val lists = repository()
        held = CompletableDeferred()
        launch { lists.read() }
        advanceUntilIdle()
        lists.setMembership("film", "later", true)
        advanceUntilIdle()
        held.complete(Unit)
        advanceUntilIdle()

        assertEquals(setOf("old", "later"), lists.membershipsFor("film"))
        verdicts[0].complete(true)
        advanceUntilIdle()
        assertEquals(setOf("old", "later"), lists.membershipsFor("film"))
    }

    @Test
    fun issue112ARefusedPressBeforeTheListsAreReadLeavesThemUnknown() = runTest(dispatcher) {
        val lists = repository()
        lists.setMembership("film", "later", true)
        advanceUntilIdle()
        verdicts[0].complete(false)
        advanceUntilIdle()

        assertNull(lists.membershipsFor("film"))
        lists.read()
        assertEquals(setOf("old"), lists.membershipsFor("film"))
    }

    @Test
    fun issue112AReadFromBeforeATakenPressDoesNotUndoIt() = runTest(dispatcher) {
        val lists = repository()
        held = CompletableDeferred()
        launch { lists.read() }
        advanceUntilIdle()
        lists.setMembership("film", "later", true)
        advanceUntilIdle()
        verdicts[0].complete(true)
        advanceUntilIdle()
        held.complete(Unit)
        advanceUntilIdle()

        assertEquals(setOf("old", "later"), lists.membershipsFor("film"))
    }

    @Test
    fun issue112AReadAskedAfterATakenPressIsTheOneThatShows() = runTest(dispatcher) {
        val lists = repository()
        lists.setMembership("film", "later", true)
        advanceUntilIdle()
        verdicts[0].complete(true)
        advanceUntilIdle()
        // Taken out of "later" elsewhere since.
        memberOf = listOf("old")
        lists.read()

        assertEquals(setOf("old"), lists.membershipsFor("film"))
    }

    @Test
    fun issue112ARefusedPressAfterATakenOneLeavesTheTakenOneThroughAStaleRead() = runTest(dispatcher) {
        val lists = repository()
        held = CompletableDeferred()
        launch { lists.read() }
        advanceUntilIdle()
        lists.setMembership("film", "later", true)
        advanceUntilIdle()
        verdicts[0].complete(true)
        advanceUntilIdle()
        lists.setMembership("film", "later", false)
        advanceUntilIdle()
        held.complete(Unit)
        advanceUntilIdle()
        verdicts[1].complete(false)
        advanceUntilIdle()

        assertEquals(setOf("old", "later"), lists.membershipsFor("film"))
    }

    @Test
    fun issue112APressBeforeTheListsAreReadStaysWithItsAccount() = runTest(dispatcher) {
        val lists = repository()
        lists.setMembership("film", "later", true)
        advanceUntilIdle()
        signedIn.value = "other"
        assertNull(lists.membershipsFor("film"))
        verdicts[0].complete(false)
        advanceUntilIdle()
        assertNull(lists.membershipsFor("film"))

        signedIn.value = "viewer"
        lists.read()
        assertEquals(setOf("old"), lists.membershipsFor("film"))
    }
}
