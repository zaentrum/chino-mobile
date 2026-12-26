package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.api.respondText
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Issue 113: the default list, written by the watchlist route and by list
 * membership, ends as the last press says, whichever control made it.
 */
class DefaultListOrderTest {
    private val dispatcher = StandardTestDispatcher()
    private val signedIn = MutableStateFlow<String?>("viewer")
    private val bearerOf: suspend (String) -> String? = { id -> "token-of-$id".takeIf { signedIn.value == id } }

    /** Whether the server takes each write, in the order they reach it; a
     *  write does what it asks when the test answers it. */
    private val verdicts = List(2) { CompletableDeferred<Boolean>() }
    private var writes = 0

    /** Whether the server has the title "film" in the default list. */
    private var inDefault = false

    private val server = FakeServer(signedIn = { signedIn.value }, dispatcher = dispatcher) { request ->
        if (request.method == HttpMethod.Get) {
            if (request.url.encodedPath.endsWith("/memberships")) respondJson("""{"memberships":{}}""")
            else respondJson("""{"lists":[{"id":"main","name":"Watchlist","isDefault":true},{"id":"later","name":"Later"}]}""")
        } else if (verdicts[writes++].await()) {
            inDefault = request.method == HttpMethod.Put
            respond("", HttpStatusCode.NoContent)
        } else {
            respondText("refused", HttpStatusCode.InternalServerError)
        }
    }

    /** The two controls, on the title "film". */
    private class Controls(val row: (Boolean) -> Unit, val picker: (Boolean) -> Unit, val shown: () -> List<Boolean>)

    private suspend fun TestScope.controls(): Controls {
        val flags = UserFlagsRepository(server.api, this, signedIn, bearerOf)
        val lists = WatchlistsRepository(server.api, this, signedIn, bearerOf, flags)
        lists.warmLists()
        lists.warmMemberships(listOf("film"))
        return Controls(
            row = { flags.setWatchlist("film", it) },
            picker = { lists.setMembership("film", "main", it) },
            shown = { listOf("film" in flags.watchlist.value, "main" in lists.membershipsFor("film").orEmpty()) },
        )
    }

    /** Answers the writes, the later one first where both are out. */
    private fun TestScope.answer(first: Boolean = true, second: Boolean = true) {
        verdicts[1].complete(second)
        advanceUntilIdle()
        verdicts[0].complete(first)
        advanceUntilIdle()
    }

    @Test
    fun issue113APickerPressAfterARowPressIsTheOneThatStays() = runTest(dispatcher) {
        val controls = controls()
        controls.row(true)
        advanceUntilIdle()
        controls.picker(false)
        advanceUntilIdle()
        answer()

        assertEquals(false, inDefault)
    }

    @Test
    fun issue113ARowPressAfterAPickerPressIsTheOneThatStays() = runTest(dispatcher) {
        val controls = controls()
        controls.picker(true)
        advanceUntilIdle()
        controls.row(false)
        advanceUntilIdle()
        answer()

        assertEquals(false, inDefault)
    }

    @Test
    fun issue113APressAfterARefusedOneFromTheOtherControlStillGoes() = runTest(dispatcher) {
        val controls = controls()
        controls.row(true)
        advanceUntilIdle()
        controls.picker(true)
        advanceUntilIdle()
        answer(first = false)

        assertEquals(true, inDefault)
        assertEquals(true, controls.shown()[1])
    }

    @Test
    fun issue113ARefusedPressAfterATakenOneFromTheOtherControlLeavesTheTakenOne() = runTest(dispatcher) {
        val controls = controls()
        controls.picker(true)
        advanceUntilIdle()
        controls.row(false)
        advanceUntilIdle()
        answer(second = false)

        assertEquals(true, inDefault)
    }

    @Test
    fun issue113APressWaitingForTheOtherControlGoesForItsAccountAfterASwitch() = runTest(dispatcher) {
        val controls = controls()
        controls.row(true)
        advanceUntilIdle()
        controls.picker(false)
        advanceUntilIdle()
        signedIn.value = "other"
        answer()

        assertEquals(false, inDefault)
        assertEquals(
            listOf("PUT Bearer token-of-viewer", "DELETE Bearer token-of-viewer"),
            server.requests.filter { it.method != HttpMethod.Get }.map { "${it.method.value} ${it.headers[HttpHeaders.Authorization]}" },
        )
        assertEquals(listOf(false, false), controls.shown())
    }

    @Test
    fun issue113APressOnAnotherListDoesNotWaitForTheDefaultOne() = runTest(dispatcher) {
        val flags = UserFlagsRepository(server.api, this, signedIn, bearerOf)
        val lists = WatchlistsRepository(server.api, this, signedIn, bearerOf, flags)
        lists.warmLists()
        flags.setWatchlist("film", true)
        advanceUntilIdle()
        lists.setMembership("film", "later", true)
        advanceUntilIdle()

        assertEquals(2, writes)
        answer()
    }
}
