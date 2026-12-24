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
 * Issue 110: after writes the server refused, the watchlist, the likes and
 * the lists show what the server last had - also where a title was pressed
 * again before the answer to the first press, and where the server's state
 * was read in between.
 */
class RefusedPressTest {
    private val dispatcher = StandardTestDispatcher()
    private val signedIn = MutableStateFlow<String?>("viewer")
    private val bearerOf: suspend (String) -> String? = { "token-of-$it" }

    /** Whether the server takes the first and the second write, in the order
     *  they reach it; each is answered when the test says so. */
    private val verdicts = List(2) { CompletableDeferred<Boolean>() }
    private var writes = 0

    /** What the server has when it is read, and when it answers that. */
    private var flagged = emptyList<String>()
    private var memberOf = emptyList<String>()
    private val count = 3
    private var listsDown = false

    /** Holds a read's answer back where a test puts an open one here. */
    private var held = CompletableDeferred(Unit)

    private fun json(ids: List<String>) = ids.joinToString(",", "[", "]") { "\"$it\"" }

    private val server = FakeServer(signedIn = { signedIn.value }, dispatcher = dispatcher) { request ->
        val path = request.url.encodedPath
        when {
            request.method != HttpMethod.Get ->
                if (verdicts[writes++].await()) respond("", HttpStatusCode.NoContent)
                else respondText("refused", HttpStatusCode.InternalServerError)
            path.endsWith("/memberships") -> {
                val answer = json(memberOf)
                held.await()
                respondJson("""{"memberships":{"film":$answer}}""")
            }
            path.endsWith("/watchlists") && listsDown -> respondText("down", HttpStatusCode.InternalServerError)
            path.endsWith("/watchlists") ->
                respondJson("""{"lists":[{"id":"later","name":"Later","itemCount":$count,"createdAt":"2026-11-18T10:00:00Z"}]}""")
            else -> {
                val answer = json(flagged)
                held.await()
                respondJson("""{"items":$answer}""")
            }
        }
    }

    /** One of the three flags a press writes, on the title "film". */
    private class Flag(
        val name: String,
        val shown: () -> Boolean,
        val reload: suspend () -> Unit,
        val press: (Boolean) -> Unit,
    )

    private suspend fun TestScope.flags(had: Boolean): List<() -> Flag> {
        flagged = if (had) listOf("film") else emptyList()
        memberOf = if (had) listOf("later") else emptyList()
        val flags = UserFlagsRepository(server.api, this, signedIn, bearerOf)
        val lists = WatchlistsRepository(server.api, this, signedIn, bearerOf)
        val reload: suspend () -> Unit = {
            flags.warm()
            lists.warmLists()
            lists.warmMemberships(listOf("film"))
        }
        reload()
        return listOf(
            { Flag("watchlist", { "film" in flags.watchlist.value }, reload) { flags.setWatchlist("film", it) } },
            { Flag("like", { "film" in flags.likes.value }, reload) { flags.setLike("film", it) } },
            { Flag("list", { "later" in lists.membershipsFor("film").orEmpty() }, reload) { lists.setMembership("film", "later", it) } },
        )
    }

    /** Presses a flag the server has as [had] twice, answers as [takes] says,
     *  the answers coming back in the order [answered], and gives what shows
     *  once both are in. */
    private fun pressTwice(which: Int, had: Boolean, takes: List<Boolean>, answered: List<Int>): Boolean {
        var shows = false
        val press = RefusedPressTest()
        runTest(press.dispatcher) {
            val flag = press.run { flags(had) }[which]()
            flag.press(!had)
            flag.press(had)
            advanceUntilIdle()
            answered.forEach {
                press.verdicts[it].complete(takes[it])
                advanceUntilIdle()
            }
            shows = flag.shown()
        }
        return shows
    }

    /** Every flag, from on and from off, in both orders of the answers: what
     *  shows is what the server has, [server]. */
    private fun checkAll(takes: List<Boolean>, server: (had: Boolean) -> Boolean) {
        val wrong = mutableListOf<String>()
        listOf("watchlist", "like", "list").forEachIndexed { which, name ->
            for (had in listOf(false, true)) {
                for (answered in listOf(listOf(0, 1), listOf(1, 0))) {
                    val shows = pressTwice(which, had, takes, answered)
                    if (shows != server(had)) wrong += "$name had=$had answered=$answered shows=$shows"
                }
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun issue110TwoRefusedPressesLeaveWhatTheServerHad() = checkAll(takes = listOf(false, false)) { had -> had }

    @Test
    fun issue110ARefusedPressBeforeATakenOneLeavesTheTakenOne() = checkAll(takes = listOf(false, true)) { had -> had }

    @Test
    fun issue110ARefusedPressAfterATakenOneLeavesTheTakenOne() = checkAll(takes = listOf(true, false)) { had -> !had }

    @Test
    fun issue110AReadBeforeTheRefusalsIsWhatShows() = runTest(dispatcher) {
        flagged = listOf("film")
        memberOf = listOf("later")
        val flags = UserFlagsRepository(server.api, this, signedIn, bearerOf)
        val lists = WatchlistsRepository(server.api, this, signedIn, bearerOf)
        held = CompletableDeferred()
        // Asked before the presses, answered before the server refuses them.
        launch { flags.warm() }
        launch { lists.warmMemberships(listOf("film")) }
        advanceUntilIdle()
        flags.setWatchlist("film", true)
        lists.setMembership("film", "later", true)
        advanceUntilIdle()
        held.complete(Unit)
        advanceUntilIdle()
        verdicts.forEach { it.complete(false) }
        advanceUntilIdle()

        assertEquals(setOf("film"), flags.watchlist.value)
        assertEquals(setOf("later"), lists.membershipsFor("film"))
    }

    @Test
    fun issue110AReadFromBeforeATakenPressDoesNotUndoIt() = runTest(dispatcher) {
        val flags = UserFlagsRepository(server.api, this, signedIn, bearerOf)
        held = CompletableDeferred()
        // Read while the server has no like, answered after the press.
        launch { flags.warm() }
        flags.setLike("film", true)
        advanceUntilIdle()
        held.complete(Unit)
        advanceUntilIdle()
        verdicts[0].complete(true)
        advanceUntilIdle()

        assertEquals(setOf("film"), flags.likes.value)
    }

    @Test
    fun issue110AListsCountReadBeforeTheRefusalIsWhatShows() = runTest(dispatcher) {
        val lists = WatchlistsRepository(server.api, this, signedIn, bearerOf)
        lists.warmLists()
        lists.warmMemberships(listOf("film"))
        lists.setMembership("film", "later", true)
        advanceUntilIdle()
        lists.warmLists(force = true)
        verdicts[0].complete(false)
        advanceUntilIdle()

        assertEquals(listOf(3), lists.lists.value.map { it.itemCount })
    }

    @Test
    fun issue110TwoRefusedPressesLeaveAListsCount() = runTest(dispatcher) {
        val lists = WatchlistsRepository(server.api, this, signedIn, bearerOf)
        lists.warmLists()
        lists.warmMemberships(listOf("film"))
        lists.setMembership("film", "later", true)
        lists.setMembership("film", "later", false)
        advanceUntilIdle()
        verdicts.forEach { it.complete(false) }
        advanceUntilIdle()

        assertEquals(listOf(3), lists.lists.value.map { it.itemCount })
    }

    @Test
    fun issue110AListsCountReadSinceIsNotTakenBackAgain() = runTest(dispatcher) {
        val lists = WatchlistsRepository(server.api, this, signedIn, bearerOf)
        lists.warmLists()
        lists.warmMemberships(listOf("film"))
        lists.setMembership("film", "later", true)
        advanceUntilIdle()
        lists.warmLists(force = true)
        // Asked again once refused, and not answered.
        listsDown = true
        verdicts[0].complete(false)
        advanceUntilIdle()

        assertEquals(listOf(3), lists.lists.value.map { it.itemCount })
    }

    @Test
    fun issue110AReadDoesNotHideAPressStillOut() = runTest(dispatcher) {
        val flags = UserFlagsRepository(server.api, this, signedIn, bearerOf)
        held = CompletableDeferred()
        launch { flags.warm() }
        advanceUntilIdle()
        flags.setWatchlist("film", true)
        flags.setLike("film", true)
        advanceUntilIdle()
        held.complete(Unit)
        advanceUntilIdle()

        assertEquals(setOf("film"), flags.watchlist.value)
        assertEquals(setOf("film"), flags.likes.value)
        verdicts.forEach { it.complete(false) }
    }

    /** A press whose write is still out, another account and back, and a
     *  second press: the answers, as [takes] says, are each for their own. */
    private fun pressAgainAfterComingBack(takes: List<Boolean>) {
        val seen = (0..2).map { which ->
            var result = ""
            val test = RefusedPressTest()
            runTest(test.dispatcher) {
                val flag = test.run { flags(had = false) }[which]()
                flag.press(true)
                advanceUntilIdle()
                test.signedIn.value = "other"
                flag.reload()
                test.signedIn.value = "viewer"
                flag.reload()
                flag.press(true)
                advanceUntilIdle()
                val sent = test.writes
                takes.forEachIndexed { i, took ->
                    test.verdicts[i].complete(took)
                    advanceUntilIdle()
                }
                result = "${flag.name} sent=$sent shows=${flag.shown()}"
            }
            result
        }
        assertEquals(listOf("watchlist sent=1 shows=true", "like sent=1 shows=true", "list sent=1 shows=true"), seen)
    }

    @Test
    fun issue110AnEarlierPressRefusedDoesNotAnswerForTheOneAfterComingBack() =
        pressAgainAfterComingBack(takes = listOf(false, true))

    @Test
    fun issue110AnEarlierPressTakenIsWhatARefusedOneAfterComingBackLeaves() =
        pressAgainAfterComingBack(takes = listOf(true, false))
}
