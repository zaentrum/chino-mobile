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

/**
 * Issue 118: the title page's button and the list picker show the default
 * list as the server has it, whichever of them was pressed.
 */
class DefaultListShownTest {
    private val dispatcher = StandardTestDispatcher()
    private val signedIn = MutableStateFlow<String?>("viewer")
    private val bearerOf: suspend (String) -> String? = { id -> "token-of-$id".takeIf { signedIn.value == id } }

    /** Whether the server takes each write, in the order they reach it. */
    private val verdicts = List(2) { CompletableDeferred<Boolean>() }
    private var writes = 0

    /** Whether the server has the title "film" in the default list: as the
     *  watchlist is read, and as its lists are. */
    private var inWatchlist = false
    private var inMain = false

    /** Holds the answer to a read of the title's lists, or of the lists. */
    private var heldMemberships = CompletableDeferred(Unit)
    private var heldLists = CompletableDeferred(Unit)
    private var heldWatchlist = CompletableDeferred(Unit)
    private var listsDown = false

    private fun has(there: Boolean, id: String) = if (there) "[\"$id\"]" else "[]"

    private val server = FakeServer(signedIn = { signedIn.value }, dispatcher = dispatcher) { request ->
        val path = request.url.encodedPath
        when {
            request.method != HttpMethod.Get ->
                if (verdicts[writes++].await()) {
                    inMain = request.method == HttpMethod.Put
                    inWatchlist = inMain
                    respond("", HttpStatusCode.NoContent)
                } else {
                    respondText("refused", HttpStatusCode.InternalServerError)
                }
            path.endsWith("/memberships") -> {
                val answer = has(inMain, "main")
                heldMemberships.await()
                respondJson("""{"memberships":{"film":$answer}}""")
            }
            path.endsWith("/watchlists") && listsDown -> respondText("down", HttpStatusCode.InternalServerError)
            path.endsWith("/watchlists") -> {
                val count = if (inMain) 1 else 0
                heldLists.await()
                respondJson("""{"lists":[{"id":"main","name":"Watchlist","isDefault":true,"itemCount":$count}]}""")
            }
            path.endsWith("/watchlist") -> {
                val answer = has(inWatchlist, "film")
                heldWatchlist.await()
                respondJson("""{"items":$answer}""")
            }
            else -> respondJson("""{"items":[]}""")
        }
    }

    private inner class Page(scope: TestScope) {
        val flags = UserFlagsRepository(server.api, scope, signedIn, bearerOf)
        val lists = WatchlistsRepository(server.api, scope, signedIn, bearerOf, flags)

        fun row(on: Boolean) = flags.setWatchlist("film", on)

        /** What the picker's toggle of the default list calls. */
        fun picker(on: Boolean) {
            lists.setMembership("film", "main", on)
        }

        /** The button, and the picker's tick as the sheet works it out. */
        fun shown() = listOf(
            "film" in flags.watchlist.value,
            "main" in lists.membershipsFor("film").orEmpty() || "film" in flags.watchlist.value,
        )

        fun count() = lists.lists.value.single().itemCount
    }

    private suspend fun TestScope.page(has: Boolean): Page {
        inWatchlist = has
        inMain = has
        val page = Page(this)
        page.flags.warm()
        page.lists.warmLists()
        page.lists.warmMemberships(listOf("film"))
        return page
    }

    private fun TestScope.answer(vararg takes: Boolean) {
        takes.forEachIndexed { i, took ->
            verdicts[i].complete(took)
            advanceUntilIdle()
        }
    }

    @Test
    fun issue118ATitleTheButtonTookOutIsNotTickedInThePicker() = runTest(dispatcher) {
        val page = page(has = true)
        page.row(false)
        advanceUntilIdle()
        assertEquals(listOf(false, false), page.shown())
        answer(true)

        assertEquals(listOf(false, false), page.shown())
    }

    @Test
    fun issue118ARefusedPressOfTheButtonLeavesBothAsTheyWere() = runTest(dispatcher) {
        val page = page(has = true)
        page.row(false)
        advanceUntilIdle()
        answer(false)

        assertEquals(listOf(true, true), page.shown())
    }

    @Test
    fun issue118APickerPressShowsInBothAsTheServerHasIt() {
        val wrong = mutableListOf<String>()
        for (had in listOf(false, true)) {
            for (takes in listOf(listOf(true, true), listOf(true, false), listOf(false, true), listOf(false, false))) {
                val test = DefaultListShownTest()
                runTest(test.dispatcher) {
                    test.run {
                        val page = page(has = had)
                        page.picker(!had)
                        advanceUntilIdle()
                        answer(*takes.toBooleanArray())
                        if (page.shown() != listOf(inMain, inMain)) {
                            wrong += "had=$had takes=$takes server=$inMain shows=${page.shown()}"
                        }
                    }
                }
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun issue118ATitlePutInTheListElsewhereShowsInBoth() = runTest(dispatcher) {
        val page = Page(this)
        page.flags.warm()
        inWatchlist = true
        inMain = true
        page.lists.warmLists()
        page.lists.warmMemberships(listOf("film"))

        assertEquals(listOf(true, true), page.shown())
    }

    @Test
    fun issue118ATitleTakenOutElsewhereShowsInNeither() = runTest(dispatcher) {
        inWatchlist = true
        val page = Page(this)
        page.flags.warm()
        page.lists.warmLists()
        page.lists.warmMemberships(listOf("film"))

        assertEquals(listOf(false, false), page.shown())
    }

    @Test
    fun issue118TheTitlesListsReadBeforeTheListsAreInShowInBoth() = runTest(dispatcher) {
        val page = Page(this)
        page.flags.warm()
        inMain = true
        heldLists = CompletableDeferred()
        launch { page.lists.warmLists() }
        launch { page.lists.warmMemberships(listOf("film")) }
        advanceUntilIdle()
        heldLists.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(true, true), page.shown())
    }

    @Test
    fun issue118AReadFromBeforeATakenPressDoesNotUndoIt() = runTest(dispatcher) {
        val page = Page(this)
        page.flags.warm()
        page.lists.warmLists()
        heldMemberships = CompletableDeferred()
        launch { page.lists.warmMemberships(listOf("film")) }
        advanceUntilIdle()
        page.row(true)
        advanceUntilIdle()
        answer(true)
        heldMemberships.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(true, true), page.shown())
    }

    @Test
    fun issue118TheDefaultListsCountFollowsThePickerAfterAPressOfTheButton() = runTest(dispatcher) {
        val page = page(has = true)
        page.row(false)
        advanceUntilIdle()
        answer(true)
        page.lists.warmLists(force = true)
        page.picker(true)
        advanceUntilIdle()

        assertEquals(1, page.count())
        verdicts[1].complete(false)
        advanceUntilIdle()
        assertEquals(0, page.count())
    }

    @Test
    fun issue118ASlowWatchlistReadDoesNotUndoATakenPickerPress() = runTest(dispatcher) {
        val page = Page(this)
        page.lists.warmLists()
        page.lists.warmMemberships(listOf("film"))
        heldWatchlist = CompletableDeferred()
        launch { page.flags.warm() }
        advanceUntilIdle()
        page.picker(true)
        advanceUntilIdle()
        answer(true)
        heldWatchlist.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(true, true), page.shown())
    }

    @Test
    fun issue118ASlowWatchlistReadIsNotWhatARefusedLaterPressGoesBackTo() = runTest(dispatcher) {
        val page = Page(this)
        page.lists.warmLists()
        heldWatchlist = CompletableDeferred()
        launch { page.flags.warm() }
        advanceUntilIdle()
        page.row(true)
        advanceUntilIdle()
        answer(true)
        page.row(false)
        advanceUntilIdle()
        heldWatchlist.complete(Unit)
        advanceUntilIdle()
        verdicts[1].complete(false)
        advanceUntilIdle()

        assertEquals(true, "film" in page.flags.watchlist.value)
    }

    @Test
    fun issue118TheCountFollowsTheButtonAndThePicker() = runTest(dispatcher) {
        val page = page(has = true)
        page.row(false)
        advanceUntilIdle()
        assertEquals(0, page.count())
        answer(true)
        page.picker(true)
        advanceUntilIdle()

        assertEquals(1, page.count())
        verdicts[1].complete(true)
        advanceUntilIdle()
        assertEquals(1, page.count())
    }

    @Test
    fun issue118TheCountFollowsTheButtonOnATitleWhoseListsWereNotRead() = runTest(dispatcher) {
        inWatchlist = true
        inMain = true
        val page = Page(this)
        page.flags.warm()
        page.lists.warmLists()
        page.row(false)
        advanceUntilIdle()
        answer(true)
        page.picker(true)
        advanceUntilIdle()

        assertEquals(1, page.count())
        verdicts[1].complete(true)
        advanceUntilIdle()
    }

    @Test
    fun issue118ARefusedPressOfTheButtonLeavesTheCount() = runTest(dispatcher) {
        val page = page(has = true)
        page.row(false)
        advanceUntilIdle()
        answer(false)

        assertEquals(1, page.count())
    }

    @Test
    fun issue118TheTitlesListsReadWhileTheListsFailedShowInBoth() = runTest(dispatcher) {
        val page = Page(this)
        page.flags.warm()
        // Put in the list elsewhere since.
        inWatchlist = true
        inMain = true
        listsDown = true
        page.lists.warmLists()
        page.lists.warmMemberships(listOf("film"))
        listsDown = false
        page.lists.warmLists()

        assertEquals(listOf(true, true), page.shown())
    }

    @Test
    fun issue118AWatchlistReadSinceStandsOverTheListsReadBefore() = runTest(dispatcher) {
        val page = Page(this)
        inWatchlist = true
        inMain = true
        listsDown = true
        page.lists.warmLists()
        page.lists.warmMemberships(listOf("film"))
        // Taken out elsewhere, then the watchlist is read.
        inWatchlist = false
        inMain = false
        page.flags.warm()
        listsDown = false
        page.lists.warmLists()

        assertEquals(listOf(false, false), page.shown())
    }
}
