package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.ChinoJson
import cloud.nalet.chino.mobile.data.api.Episode
import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.requestLog
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.api.respondText
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.WrongState
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An account's word that a title is the wrong one (change 6.C31), against a
 *  server and a clock of the test's own. */
@OptIn(ExperimentalCoroutinesApi::class)
class WrongTitlesTest {
    private val dispatcher = StandardTestDispatcher()

    private val signedIn = MutableStateFlow<String?>("first")
    private var account by signedIn::value

    private var answer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { says("reported") }

    private val server = FakeServer(dispatcher = dispatcher, signedIn = { signedIn.value }) { request -> answer(request) }

    private fun MockRequestHandleScope.says(state: String?) =
        respondJson(if (state == null) """{"state":null}""" else """{"state":"$state"}""")

    /** Every request from now on waits for the gate, and is answered [then]. */
    private fun held(then: MockRequestHandleScope.() -> HttpResponseData): CompletableDeferred<Unit> {
        val gate = CompletableDeferred<Unit>()
        answer = {
            gate.await()
            then()
        }
        return gate
    }

    /** How often the store asked whether the server is there. */
    private var looked = 0

    private fun TestScope.store() = WrongTitles(server.api, this, signedIn) { looked++ }

    private fun WrongTitles.of(id: String = "film") = shown.value[id] ?: WrongShown()

    /** The page's read of a title saying [wrong]: a JSON member, or none. */
    private suspend fun WrongTitles.read(wrong: String?, id: String = "film") {
        val member = wrong?.let { ""","wrong":$it""" } ?: ""
        reading({ item: Item -> listOf(item.id to item.wrong) }) {
            ChinoJson.decodeFromString(Item.serializer(), """{"id":"$id","title":"Demo Film"$member}""")
        }
    }

    private fun sent() = server.requests.map {
        "${it.method.value} ${it.url.encodedPath} ${it.headers[HttpHeaders.Authorization]}"
    }

    private val reported = WrongShown(WrongState.Reported)
    private val corrected = WrongShown(WrongState.Corrected)
    private val checked = WrongShown(WrongState.Checked)
    private val none = WrongShown(WrongState.None)

    @Test
    fun aPressShowsReportedAtOnceAndSendsAPutWithNoBody() = runTest(dispatcher) {
        val gate = held { says("reported") }
        val store = store()

        store.press("film")
        assertEquals(reported, store.of())
        runCurrent()
        assertEquals(listOf("PUT /api/v1/items/film/wrong Bearer token-of-first"), sent())
        val body = server.requests.single().body
        assertTrue(body is OutgoingContent.NoContent, "a body: $body")

        gate.complete(Unit)
        runCurrent()
        assertEquals(reported, store.of())
    }

    @Test
    fun aPressOnAReportedTitleTakesTheWordBack() = runTest(dispatcher) {
        val gate = held { says(null) }
        val store = store()
        store.read("\"reported\"")

        store.press("film")
        assertEquals(none, store.of())
        runCurrent()
        assertEquals(listOf("DELETE /api/v1/items/film/wrong Bearer token-of-first"), sent())
        assertTrue(server.requests.single().body is OutgoingContent.NoContent)
        gate.complete(Unit)
        runCurrent()
        assertEquals(none, store.of())
    }

    @Test
    fun aCorrectedOrACheckedTitleIsReportedAgain() = runTest(dispatcher) {
        val store = store()
        store.read("\"corrected\"")
        store.read("\"checked\"", id = "show")
        assertEquals(corrected, store.of())
        assertEquals(checked, store.of("show"))

        store.press("film")
        store.press("show")
        advanceUntilIdle()

        assertEquals(listOf("PUT", "PUT"), server.requests.map { it.method.value })
        assertEquals(reported, store.of())
    }

    @Test
    fun theStateTheServerAnswersIsTheOneShown() = runTest(dispatcher) {
        val store = store()
        answer = { says(null) }
        store.press("film")
        advanceUntilIdle()
        assertEquals(none, store.of())

        store.read("\"reported\"", id = "show")
        answer = { says("reported") }
        store.press("show")
        advanceUntilIdle()
        assertEquals("DELETE", server.requests.last().method.value)
        assertEquals(reported, store.of("show"))
    }

    @Test
    fun anythingButA200SayingAStateIsNotSentAndTheNextPressAsksTheSame() = runTest(dispatcher) {
        val failures: List<Pair<String, suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData>> = listOf(
            "401" to { _ -> respondText("unauthorized", HttpStatusCode.Unauthorized) },
            "403" to { _ -> respondText("forbidden", HttpStatusCode.Forbidden) },
            "404" to { _ -> respondText("404 page not found", HttpStatusCode.NotFound) },
            "429" to { _ -> respondText("slow down", HttpStatusCode.TooManyRequests) },
            "503" to { _ -> respondText("not now", HttpStatusCode.ServiceUnavailable) },
            "500" to { _ -> respondText("broken", HttpStatusCode.InternalServerError) },
            "204" to { _ -> respond("", HttpStatusCode.NoContent) },
            "201" to { _ -> respondJson("""{"state":"reported"}""", HttpStatusCode.Created) },
            "no network" to { _ -> throw kotlinx.io.IOException("no network") },
            "a page" to { _ -> respond("<html>sign in</html>") },
            "nothing" to { _ -> respondJson("") },
            "no state" to { _ -> respondJson("{}") },
            "another state" to { _ -> respondJson("""{"state":"corrected"}""") },
            "a number" to { _ -> respondJson("""{"state":1}""") },
            "a list" to { _ -> respondJson("[]") },
        )
        val store = store()
        failures.forEach { (name, failure) ->
            answer = failure
            val id = name.replace(' ', '-')
            store.press(id)
            advanceUntilIdle()
            assertEquals(WrongShown(WrongState.None, notSent = true), store.of(id), name)
            server.requests.clear()
            store.press(id)
            assertEquals(reported, store.of(id), "$name: not sent goes at the next press")
            advanceUntilIdle()
            assertEquals(listOf("PUT"), server.requests.map { it.method.value }, name)
            server.requests.clear()
        }
    }

    @Test
    fun aPressThatDoesNotArriveAsksWhetherTheServerIsThere() = runTest(dispatcher) {
        val store = store()
        store.press("film")
        advanceUntilIdle()
        assertEquals(0, looked)

        answer = { throw kotlinx.io.IOException("no network") }
        store.press("show")
        advanceUntilIdle()
        assertEquals(1, looked)
    }

    @Test
    fun aDeleteThatDoesNotArriveStaysReportedAndTheNextPressDeletesAgain() = runTest(dispatcher) {
        val store = store()
        store.read("\"reported\"")
        answer = { respondText("not now", HttpStatusCode.ServiceUnavailable) }

        store.press("film")
        advanceUntilIdle()
        assertEquals(WrongShown(WrongState.Reported, notSent = true), store.of())
        store.press("film")
        advanceUntilIdle()

        assertEquals(listOf("DELETE", "DELETE"), server.requests.map { it.method.value })
    }

    @Test
    fun noAnswerInFifteenSecondsIsNotSent() = runTest(dispatcher) {
        held { says("reported") }
        val store = store()

        store.press("film")
        advanceTimeBy(14_999)
        runCurrent()
        assertEquals(reported, store.of())
        advanceTimeBy(2)
        runCurrent()
        assertEquals(WrongShown(WrongState.None, notSent = true), store.of())
    }

    @Test
    fun anAnswerAfterFourteenSecondsCounts() = runTest(dispatcher) {
        answer = {
            delay(14_000)
            says(null)
        }
        val store = store()

        store.press("film")
        advanceUntilIdle()

        assertEquals(none, store.of())
    }

    /** The app's client gives a call 8 s without a byte of its answer: a
     *  press gets the 15 s it waits. */
    @Test
    fun thePressesRequestMayWaitFifteenSecondsForItsAnswer() = runTest(dispatcher) {
        val store = store()
        store.press("film")
        advanceUntilIdle()
        store.press("film")
        advanceUntilIdle()

        assertEquals(listOf("PUT", "DELETE"), server.requests.map { it.method.value })
        server.requests.forEach {
            assertEquals(15_000L, it.getCapabilityOrNull(HttpTimeoutCapability)?.socketTimeoutMillis, it.method.value)
        }
    }

    @Test
    fun oneRequestAtATimeForATitle() = runTest(dispatcher) {
        val gate = held { says("reported") }
        val store = store()

        store.press("film")
        store.press("film")
        runCurrent()
        store.press("film")
        // another title's press is its own
        store.press("show")
        runCurrent()

        assertEquals(listOf("/api/v1/items/film/wrong", "/api/v1/items/show/wrong"), server.requests.map { it.url.encodedPath })
        assertEquals(reported, store.of())
        gate.complete(Unit)
        runCurrent()
        store.press("film")
        runCurrent()
        assertEquals("DELETE", server.requests.last().method.value)
    }

    @Test
    fun aReadSaysNoneReportedCorrectedOrChecked() {
        fun item(wrong: String) = ChinoJson.decodeFromString(Item.serializer(), """{"id":"film","title":"Demo Film"$wrong}""").wrong
        fun episode(wrong: String) = ChinoJson.decodeFromString(Episode.serializer(), """{"id":"ep","title":"Demo"$wrong}""").wrong
        listOf(
            "" to WrongState.Unsaid,
            ""","wrong":null""" to WrongState.None,
            ""","wrong":"reported"""" to WrongState.Reported,
            ""","wrong":"corrected"""" to WrongState.Corrected,
            ""","wrong":"checked"""" to WrongState.Checked,
            ""","wrong":"looked at"""" to WrongState.Unsaid,
            ""","wrong":true""" to WrongState.Unsaid,
            ""","wrong":{"state":"reported"}""" to WrongState.Unsaid,
        ).forEach { (json, state) ->
            assertEquals(state, item(json), "item $json")
            assertEquals(state, episode(json), "episode $json")
        }
    }

    /** A kept copy of a title says what it said. */
    @Test
    fun theStateSurvivesBeingWrittenAndRead() {
        WrongState.entries.forEach { state ->
            val written = ChinoJson.encodeToString(Item.serializer(), Item(id = "film", title = "Demo Film", wrong = state))
            assertEquals(state, ChinoJson.decodeFromString(Item.serializer(), written).wrong, written)
        }
    }

    @Test
    fun aReadThatSaysNothingKeepsWhatIsKnown() = runTest(dispatcher) {
        val store = store()
        store.read("\"checked\"")
        store.read(null)
        store.read("\"looked at\"")
        assertEquals(checked, store.of())
        store.read("null")
        assertEquals(none, store.of())
    }

    @Test
    fun theReadsOfTheServerAreTheReadersOwn() = runTest(dispatcher) {
        answer = { respondJson("""{"id":"film","title":"Demo Film","wrong":"reported"}""") }
        val store = store()

        store.reading({ item: Item -> listOf(item.id to item.wrong) }) { server.api.getItem("film") }

        assertEquals(reported, store.of())
        assertEquals(listOf("GET /api/v1/items/film Bearer token-of-first"), sent())
    }

    @Test
    fun aReadAskedBeforeThePressWasAnsweredDoesNotUndoIt() = runTest(dispatcher) {
        val store = store()
        val read = CompletableDeferred<Unit>()
        launch {
            store.reading({ said: WrongState -> listOf("film" to said) }) {
                read.await()
                WrongState.None
            }
        }
        runCurrent()

        store.press("film")
        runCurrent()
        assertEquals(reported, store.of())
        read.complete(Unit)
        runCurrent()
        assertEquals(reported, store.of())

        // Asked after the answer, a read is the server's word again.
        store.read("\"corrected\"")
        assertEquals(corrected, store.of())
    }

    @Test
    fun aReadWhileAPressIsOnItsWayIsNotShown() = runTest(dispatcher) {
        val gate = held { says("reported") }
        val store = store()
        store.press("film")

        store.read("\"checked\"")
        assertEquals(reported, store.of())
        gate.complete(Unit)
        runCurrent()
        assertEquals(reported, store.of())
    }

    @Test
    fun aPressThatFailsShowsWhatAReadSaidMeanwhile() = runTest(dispatcher) {
        val gate = held { respondText("not now", HttpStatusCode.ServiceUnavailable) }
        val store = store()
        store.press("film")
        store.press("show")

        store.read("\"corrected\"")
        store.read("null", id = "show")
        gate.complete(Unit)
        runCurrent()

        // another state than before the press: the read's, and no failure
        assertEquals(corrected, store.of())
        // the same one: the press did not arrive
        assertEquals(WrongShown(WrongState.None, notSent = true), store.of("show"))
    }

    @Test
    fun aLaterReadOfTheSameStateKeepsNotSentAndAnotherDropsIt() = runTest(dispatcher) {
        answer = { respondText("not now", HttpStatusCode.ServiceUnavailable) }
        val store = store()
        store.press("film")
        advanceUntilIdle()

        store.read("null")
        store.read(null)
        assertEquals(WrongShown(WrongState.None, notSent = true), store.of())
        store.read("\"checked\"")
        assertEquals(checked, store.of())
    }

    @Test
    fun anotherAccountStartsEmptyAndALateAnswerGoesToTheOneThatPressed() = runTest(dispatcher) {
        val store = store()
        store.read("\"checked\"", id = "show")
        val gate = held { respondText("not now", HttpStatusCode.ServiceUnavailable) }
        store.press("film")

        // Another account before the request has gone.
        account = "second"
        assertEquals(emptyMap(), store.shown.value)
        runCurrent()
        assertEquals(listOf("PUT /api/v1/items/film/wrong Bearer token-of-first"), sent())

        // Its own press of the same title goes, with its own token.
        val own = held { says("reported") }
        server.requests.clear()
        store.press("film")
        runCurrent()
        assertEquals(listOf("PUT /api/v1/items/film/wrong Bearer token-of-second"), sent())
        own.complete(Unit)
        gate.complete(Unit)
        runCurrent()

        assertEquals(mapOf("film" to reported), store.shown.value)
        account = "first"
        assertEquals(mapOf("show" to checked, "film" to WrongShown(WrongState.None, notSent = true)), store.shown.value)
    }

    @Test
    fun anAnswerThatArrivesAfterAnotherAccountSignedInIsThePressersOnly() = runTest(dispatcher) {
        val gate = held { says("reported") }
        val store = store()
        store.press("film")
        runCurrent()

        account = "second"
        gate.complete(Unit)
        runCurrent()

        assertEquals(emptyMap(), store.shown.value)
        account = "first"
        assertEquals(mapOf("film" to reported), store.shown.value)
    }

    @Test
    fun aReadAnsweredAfterAnotherAccountSignedInStaysTheAskers() = runTest(dispatcher) {
        val gate = held { respondJson("""{"id":"film","title":"Demo Film","wrong":"reported"}""") }
        val store = store()
        launch { store.reading({ item: Item -> listOf(item.id to item.wrong) }) { server.api.getItem("film") } }
        runCurrent()

        account = "second"
        gate.complete(Unit)
        runCurrent()

        assertNull(store.shown.value["film"])
        account = "first"
        assertEquals(reported, store.of())
    }

    @Test
    fun withNobodySignedInAPressSendsNothing() = runTest(dispatcher) {
        val store = store()
        account = null

        store.press("film")
        advanceUntilIdle()

        assertTrue(server.requests.isEmpty())
        assertTrue(store.shown.value.isEmpty())
    }

    @Test
    fun aPressIsInNoLog() = runTest(dispatcher) {
        val lines = mutableListOf<String>()
        val http = HttpClient(MockEngine { respond("") }) {
            requestLog(
                beta = true,
                sink = object : Logger {
                    override fun log(message: String) {
                        lines += message
                    }
                },
            )
        }

        http.put("https://media.example.com/api/v1/items/film/wrong")
        assertEquals(emptyList(), lines)
        http.get("https://media.example.com/api/v1/items/film")
        assertTrue(lines.any { "v1/items/film" in it }, "this log hears the other calls: $lines")
    }
}
