package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.play.SessionState
import cloud.nalet.chino.mobile.data.play.OpenPlaySession
import cloud.nalet.chino.mobile.data.play.OpenedPlaySession
import cloud.nalet.chino.mobile.data.play.PlayBeat
import cloud.nalet.chino.mobile.data.play.PlayDevice
import cloud.nalet.chino.mobile.data.play.PlayOpenings
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.PlaySessionPort
import cloud.nalet.chino.mobile.data.play.PlayerShows
import cloud.nalet.chino.mobile.data.play.SessionsKeptInMemory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The cast's play session: a screen of its own, opened by the phone, whose
 *  pass signs the TV's links. */
@OptIn(ExperimentalCoroutinesApi::class)
class CastPlayTest {
    private val calls = mutableListOf<String>()
    private var openRefused: ApiStatusException? = null
    private var beatRefused: ApiStatusException? = null

    private val port = object : PlaySessionPort {
        private var opened = 0
        override suspend fun open(body: OpenPlaySession): OpenedPlaySession {
            calls += "open ${body.itemId} on ${body.device.name}" + body.from?.let { " from $it" }.orEmpty()
            openRefused?.let { throw it }
            opened++
            return OpenedPlaySession("s$opened", "pass-$opened", from = body.from)
        }

        override suspend fun beat(id: String, body: PlayBeat) {
            beats += body
            calls += "beat $id ${body.itemId} ${body.state} ${body.positionSec}"
            beatRefused?.let { throw it }
        }

        override suspend fun end(id: String) {
            calls += "end $id"
        }
    }

    private val openings = PlayOpenings()
    private val beats = mutableListOf<PlayBeat>()

    /** Whether the server has devices. */
    private var devices = false

    private val server = SessionsKeptInMemory()

    /** What the phone keeps of the cast over a restart. */
    private val prefs = mutableMapOf<String, String>()
    private var account: String? = "a1"

    private fun TestScope.cast(): CastPlay {
        fun session(
            itemId: String,
            extraId: String?,
            screen: String,
            takesOver: Boolean,
            was: SessionState.Open? = null,
            from: String? = null,
        ) =
            PlaySession(
                port, "play", { PlayDevice("d/cast", screen, "tv") }, "c", backgroundScope, openings,
                { testScheduler.currentTime }, itemId, extraId, server, takesOver, was = was, tellsMore = { devices }, from = from,
            )
        val cast = CastPlay(
            open = { itemId, extraId, screen, takesOver, from -> session(itemId, extraId, screen, takesOver, from = from) },
            now = { testScheduler.currentTime },
            takeUp = { was, itemId, extraId, screen -> session(itemId, extraId, screen, true, was) },
            kept = CastSessionKept(
                object : CastOwnerStore {
                    override fun read(key: String): String? = prefs[key]
                    override fun write(key: String, value: String) {
                        prefs[key] = value
                    }
                },
            ),
            account = { account },
        )
        backgroundScope.launch { cast.keepIds() }
        return cast
    }

    /** The app started again while the TV plays on with [pass]. */
    private fun TestScope.restarted(pass: String = "pass-1"): CastPlay = cast().also {
        it.resume("http://tv/master.m3u8?stream=$pass", "m1", null, testScheduler.currentTime + LIFE_MS, "TV")
        runCurrent()
    }

    @Test
    fun afterARestartTheSessionKeptIsBeatenAgain() = runTest {
        cast().pass(viewer(), "TV")
        runCurrent()
        calls.clear()

        val again = restarted()

        assertEquals(listOf("beat s1 m1 playing null"), calls)
        assertEquals("pass-1", again.pass(byItself(), "TV")?.token)
    }

    @Test
    fun anAdminsStopIsHeardAfterARestartAndStays() = runTest {
        cast().pass(viewer(), "TV")
        runCurrent()
        beatRefused = stoppedByAnAdmin()
        calls.clear()

        val again = restarted()
        val stops = mutableListOf<SessionState.Stopped>()
        backgroundScope.launch { again.stops.collect { stops += it } }
        runCurrent()

        assertEquals(listOf(SessionState.Stopped("admin")), stops)
        assertTrue(again.foundStopped())
        assertFailsWith<CastGivenUp> { again.pass(byItself(fresh = true), "TV") }
        assertEquals(listOf("beat s1 m1 playing null"), calls)
    }

    @Test
    fun aStopToldByAnotherWayStopsAlsoWithNoSession() = runTest {
        val cast = cast()
        val stops = mutableListOf<SessionState.Stopped>()
        backgroundScope.launch { cast.stops.collect { stops += it } }
        runCurrent()

        cast.stoppedBy("admin", "n")
        runCurrent()

        assertEquals(listOf(SessionState.Stopped("admin", "n")), stops)
        assertEquals(SessionState.Stopped("admin", "n"), cast.stopped)
    }

    @Test
    fun whatIsKeptIsOfOneAccountAndGoesWithTheViewersEnd() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")
        runCurrent()

        account = "a2"
        calls.clear()
        restarted()
        assertEquals(emptyList(), calls)

        account = "a1"
        cast.disconnected(0)
        runCurrent()
        calls.clear()
        restarted()
        assertEquals(emptyList(), calls)
    }

    @Test
    fun aSignOutEndsAlsoTheSessionKeptOfATvThatWasLost() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")
        runCurrent()
        cast.disconnected(7)
        calls.clear()

        cast.endKept()
        runCurrent()

        assertEquals(listOf("end s1"), calls)
        calls.clear()
        restarted()
        assertEquals(emptyList(), calls)
    }

    @Test
    fun whatIsKeptStaysWhereTheTvWasLostByAnError() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")
        runCurrent()

        cast.disconnected(7)
        // Nothing held here: an end that is asked for now forgets nothing.
        cast.end()
        calls.clear()
        restarted()

        assertEquals(listOf("beat s1 m1 playing null"), calls)
    }

    private fun viewer(itemId: String = "m1", fresh: Boolean = false) = CastAsk(itemId, null, fresh, byViewer = true)
    private fun byItself(itemId: String = "m1", fresh: Boolean = false) = CastAsk(itemId, null, fresh, byViewer = false)

    private fun stoppedByAnAdmin() =
        ApiStatusException(410, "/api/v1/play/sessions", "session_ended", body = """{"error":"session_ended","by":"admin"}""")

    @Test
    fun theTvIsAScreenOfItsOwnAndItsLinksCarryThePass() = runTest {
        val token = cast().pass(viewer(), "Living Room")

        assertEquals(listOf("open m1 on Living Room"), calls)
        assertEquals(CastToken("pass-1", LIFE_MS), token)
    }

    @Test
    fun aRecentSessionGoesOnAndAnOldOneIsOpenedAnew() = runTest {
        val cast = cast()
        cast.pass(viewer("m1"), "TV")
        assertEquals("pass-1", cast.pass(viewer("m2"), "TV")?.token)
        runCurrent()
        assertEquals("beat s1 m2 playing null", calls.last())

        advanceTimeBy(CAST_RENEWAL_MIN_GAIN_MS)
        calls.clear()
        assertEquals("pass-2", cast.pass(byItself("m2"), "TV")?.token)
        assertTrue("end s1" in calls && "open m2 on TV" in calls)
    }

    @Test
    fun aStoppedStreamIsStartedAgainByTheViewerAlone() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")
        beatRefused = stoppedByAnAdmin()
        calls.clear()

        // The TV's link is refused: the session is asked, and says stopped.
        assertFailsWith<CastGivenUp> { cast.pass(byItself(fresh = true), "TV") }
        assertFailsWith<CastGivenUp> { cast.pass(byItself(), "TV") }
        assertEquals(listOf("beat s1 m1 playing null"), calls)

        beatRefused = null
        assertEquals("pass-2", cast.pass(viewer(), "TV")?.token)
    }

    @Test
    fun aStoppedStreamIsStillKnownAsStoppedOnceTheCastEnded() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")
        assertNull(cast.stopped)
        beatRefused = stoppedByAnAdmin()
        assertFailsWith<CastGivenUp> { cast.pass(byItself(fresh = true), "TV") }

        cast.end()
        runCurrent()
        assertEquals(SessionState.Stopped("admin"), cast.stopped)

        cast.forgetStopped()
        assertNull(cast.stopped)
    }

    @Test
    fun aRefusedLinkWithASessionThatStandsGetsANewPass() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")

        assertEquals("pass-2", cast.pass(byItself(fresh = true), "TV")?.token)
    }

    @Test
    fun atTheLimitTheViewerIsAskedAndThePhoneByItselfWaitsForNobody() = runTest {
        openRefused = ApiStatusException(409, "/api/v1/play/sessions", "too_many_streams", body = """{"error":"too_many_streams","maxStreams":1}""")
        val cast = cast()
        val viewers = async { cast.pass(viewer(), "TV") }
        runCurrent()
        assertFalse(viewers.isCompleted)

        openRefused = null
        cast.session.value!!.stopOther("other")
        assertEquals("pass-1", viewers.await()?.token)

        // The TV plays already: the limit changes nothing, and it is tried on.
        openRefused = ApiStatusException(409, "/api/v1/play/sessions", "too_many_streams")
        advanceTimeBy(CAST_RENEWAL_MIN_GAIN_MS)
        calls.clear()
        assertNull(cast.pass(byItself(), "TV"))
        assertTrue(cast.session.value!!.seeking)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(2, calls.count { it == "open m1 on TV" })
    }

    @Test
    fun aSessionThatOpensLateGivesTheTvItsPass() = runTest {
        server.learn(true)
        openRefused = ApiStatusException(502, "/api/v1/play/sessions")
        val cast = cast()
        val passes = mutableListOf<String>()
        backgroundScope.launch { cast.newPasses.collect { passes += it } }
        assertNull(cast.pass(viewer(), "TV"))
        runCurrent()

        openRefused = null
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(listOf("pass-1"), passes)
    }

    @Test
    fun theViewerWhoCancelsAtTheLimitCastsNothing() = runTest {
        openRefused = ApiStatusException(409, "/api/v1/play/sessions", "too_many_streams")
        val cast = cast()
        val viewers = async { runCatching { cast.pass(viewer(), "TV") } }
        runCurrent()

        cast.end()
        runCurrent()

        assertTrue(viewers.await().exceptionOrNull() is CastGivenUp)
    }

    @Test
    fun aSessionOpenedAnewByItselfGivesTheTvANewPass() = runTest {
        val cast = cast()
        val passes = mutableListOf<String>()
        backgroundScope.launch { cast.newPasses.collect { passes += it } }
        cast.pass(viewer(), "TV")
        runCurrent()
        assertEquals(emptyList(), passes)

        beatRefused = ApiStatusException(410, "/api/v1/play/sessions", "session_ended", body = """{"error":"session_ended","by":"timeout"}""")
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(listOf("pass-2"), passes)

        // Another title of the viewer's is its own load, with its own pass.
        beatRefused = null
        cast.pass(viewer("m2", fresh = true), "TV")
        runCurrent()
        assertEquals(listOf("pass-2"), passes)
    }

    @Test
    fun aSessionBeingAskedForAgainIsNotReplacedByALoad() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")
        beatRefused = ApiStatusException(404, "/api/v1/play/sessions")
        advanceTimeBy(30_000)
        runCurrent()
        calls.clear()

        assertNull(cast.pass(byItself(), "TV"))
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(listOf("open m1 on TV"), calls)
    }

    @Test
    fun aServerWithoutSessionsSignsAsBefore() = runTest {
        openRefused = ApiStatusException(404, "/api/v1/play/sessions")

        assertNull(cast().pass(viewer(), "TV"))
    }

    @Test
    fun theBeatSaysWhatTheTvPlaysAndTheEndIsTold() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")
        cast.seen("m1", null, paused = true, positionSec = 90)
        advanceTimeBy(31_000)
        assertEquals("beat s1 m1 paused 90", calls.last())

        cast.seen("m1", null, paused = false, positionSec = 100)
        cast.at(125)
        advanceTimeBy(30_000)
        assertEquals("beat s1 m1 playing 125", calls.last())

        cast.end()
        runCurrent()

        assertEquals("end s1", calls.last())
        assertNull(cast.session.value)
    }

    @Test
    fun withDevicesTheBeatSaysWhatTheTvShowsAlsoBetweenItsStatuses() = runTest {
        devices = true
        val cast = cast()
        cast.pass(viewer(), "TV")
        cast.seen("m1", null, paused = false, positionSec = 90, shows = PlayerShows(durationSec = 2483, audio = "a1", volume = 40, muted = false))
        runCurrent()
        assertEquals(listOf("a1" to 40), beats.map { it.audio to it.volume })

        // A tick says where the TV is, and the rest as before.
        cast.at(200)
        runCurrent()
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(200, beats.last().positionSec)
        assertEquals("a1" to 40, beats.last().audio to beats.last().volume)
        assertEquals(2483, beats.last().durationSec)
    }

    @Test
    fun losingTheTvByAnErrorDoesNotEndItsStreamWhichRunsOutByItself() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")
        calls.clear()

        // A network error: the framework's status 7.
        cast.disconnected(error = 7)
        advanceTimeBy(120_000)
        runCurrent()

        assertEquals(emptyList(), calls)
        assertNull(cast.session.value)
    }

    @Test
    fun theViewersEndOfTheConnectionEndsTheStream() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")
        calls.clear()

        cast.disconnected(error = 0)
        runCurrent()

        assertEquals(listOf("end s1"), calls)
    }

    private companion object {
        const val LIFE_MS = 6L * 60 * 60 * 1000 - 5L * 60 * 1000
    }

    @Test
    fun aStartOpensASessionOfItsOwnThatWaits() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")
        runCurrent()
        calls.clear()

        cast.opensNext(from = "old", takesOver = false)
        assertEquals("pass-2", cast.pass(viewer(), "TV")?.token)
        runCurrent()
        assertEquals(listOf("end s1", "open m1 on TV from old"), calls.sortedDescending().sorted())
        assertTrue(cast.linksHold())
        // Another title still plays on the TV: this session is not of it.
        cast.seen("other", null, paused = false, positionSec = 9)
        assertTrue(cast.session.value!!.isOf("m1", null))
        assertNull(cast.sessionOf("m1", null))
        // Any other load of the person's is not signed with it.
        cast.pass(viewer(), "TV")
        assertEquals(1, calls.count { it.startsWith("open") && "from" !in it })
    }

    /** The TV's first link is turned down: the session asked for in its place
     *  takes the other device's title over just the same. */
    @Test
    fun aStartWhoseLinkIsRefusedStillTakesTheOtherOver() = runTest {
        val cast = cast()
        cast.opensNext(from = "old", takesOver = false)
        cast.pass(viewer(), "TV")
        assertEquals("pass-2", cast.pass(viewer(fresh = true).copy(again = true), "TV")?.token)
        runCurrent()
        assertEquals(2, calls.count { it == "open m1 on TV from old" }, "$calls")
        assertTrue(cast.session.value!!.takes)

        // Asked for once more by the phone itself, too.
        cast.pass(byItself(fresh = true), "TV")
        assertEquals(3, calls.count { it == "open m1 on TV from old" }, "$calls")
        assertEquals(3, calls.count { it.startsWith("open") }, "$calls")
    }

    @Test
    fun aStartTheTvIsGivenOnceMoreGoesOnInItsSession() = runTest {
        val cast = cast()
        cast.opensNext(from = "old", takesOver = false)
        cast.pass(viewer(), "TV")
        assertEquals("pass-1", cast.pass(viewer().copy(again = true), "TV")?.token)
        assertEquals(1, calls.count { it.startsWith("open") }, "$calls")
    }

    /** Nothing says any more what the other device plays: the start fails, and
     *  it plays on there. */
    @Test
    fun aStartThatCantTakeOverAnyMoreLoadsNothing() = runTest {
        val cast = cast()
        cast.opensNext(from = "old", takesOver = false)
        cast.pass(viewer(), "TV")
        openRefused = ApiStatusException(410, "/api/v1/play/sessions", "session_ended", body = """{"error":"session_ended","by":"viewer"}""")
        assertFailsWith<CastGivenUp> { cast.pass(viewer(fresh = true).copy(again = true), "TV") }
        assertTrue(cast.session.value!!.cannotTake)
    }

    @Test
    fun takenOverByAnotherDeviceNothingIsOpenedAnewForTheCast() = runTest {
        val cast = cast()
        val moves = mutableListOf<SessionState>()
        backgroundScope.launch { cast.moves.collect { moves += it } }
        cast.pass(viewer(), "TV")
        runCurrent()
        beatRefused = ApiStatusException(
            410, "v1/play/sessions/s1/beat", "session_ended", body = """{"error":"session_ended","by":"self","moved":true}""",
        )
        calls.clear()
        cast.seen("m1", null, paused = false, positionSec = 9)
        advanceTimeBy(30_001)
        runCurrent()

        assertEquals(listOf<SessionState>(SessionState.Moved), moves)
        assertFailsWith<CastGivenUp> { cast.pass(byItself(fresh = true), "TV") }
        cast.end()
        runCurrent()
        assertEquals(0, calls.count { it.startsWith("open") || it.startsWith("end") })
    }

    @Test
    fun handedOverTheSessionIsLetGoOfAndNotEnded() = runTest {
        val cast = cast()
        cast.pass(viewer(), "TV")
        runCurrent()
        calls.clear()
        cast.drop()
        assertNull(cast.end())
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(emptyList(), calls)
        assertTrue(prefs.values.all { it.isEmpty() })
    }
}
