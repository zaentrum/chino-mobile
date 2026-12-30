package cloud.nalet.chino.mobile.data.play

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One play session: opened, beaten, ended and refused as the
 *  specification's "A play session" says (portal/people.md). */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaySessionTest {
    private class Port : PlaySessionPort {
        val opened = mutableListOf<OpenPlaySession>()
        val beats = mutableListOf<Pair<String, PlayBeat>>()
        val ended = mutableListOf<String>()
        var onOpen: suspend () -> OpenedPlaySession = { OpenedPlaySession("s${opened.size}", "pass-${opened.size}") }
        var onBeat: suspend () -> Unit = {}
        var onEnd: suspend () -> Unit = {}

        override suspend fun open(body: OpenPlaySession): OpenedPlaySession {
            opened += body
            return onOpen()
        }

        override suspend fun beat(id: String, body: PlayBeat) {
            beats += id to body
            onBeat()
        }

        override suspend fun end(id: String) {
            ended += id
            onEnd()
        }
    }

    private val port = Port()
    private val openings = PlayOpenings()
    private val phone = PlayDevice("0123456789abcdef0123456789abcdef", "Pocket", "phone")

    private val server = SessionsKeptInMemory()

    /** The server has devices. */
    private var devices = false

    /** How far the phone's clock was set since the test began. */
    private var clockSetByMs = 0L

    private fun TestScope.session(): PlaySession = PlaySession(
        port = port,
        kind = "play",
        device = { phone },
        client = "chino-mobile-android",
        scope = backgroundScope,
        openings = openings,
        now = { testScheduler.currentTime + clockSetByMs },
        itemId = "film",
        server = server,
        tellsMore = { devices },
        elapsed = { testScheduler.currentTime },
    ).also { runCurrent() }

    /** What a player shows the other devices, playing [positionSec] in. */
    private fun shows(
        positionSec: Int = 10,
        paused: Boolean = false,
        loading: Boolean = false,
        volume: Int = 100,
        audio: String? = "a0",
        subtitle: Shown? = Shown(null),
        part: Shown? = Shown(null),
    ) = PlayReport(
        paused = paused,
        positionSec = positionSec,
        height = 1080,
        shows = PlayerShows(loading, 2483, 1.0, audio, subtitle, volume, false, part),
    )

    private fun TestScope.said(s: PlaySession, report: PlayReport, then: Long = 0) {
        s.report(report)
        runCurrent()
        if (then > 0) after(then)
    }

    private val none = JsonNull

    @Test
    fun withDevicesTheFirstBeatGoesAtOnceAndSaysWhatTheOthersAreShown() = runTest {
        devices = true
        val s = session()
        said(s, shows(subtitle = Shown("emb:4"), part = Shown("intro")))

        assertEquals(
            listOf(
                "s1" to PlayBeat(
                    "playing", "film", null, 10, 1080, 2483, 1.0, "a0", JsonPrimitive("emb:4"), 100, false, JsonPrimitive("intro"),
                ),
            ),
            port.beats,
        )
    }

    @Test
    fun aServerWithoutDevicesIsToldNoMoreAndNoSooner() = runTest {
        val s = session()
        said(s, shows(volume = 20))
        said(s, shows(volume = 40, paused = true))
        assertEquals(0, port.beats.size)
        after(30_000)
        assertEquals(listOf("s1" to PlayBeat("paused", "film", null, 10, 1080)), port.beats)
    }

    @Test
    fun aPositionThatPlaysOnIsNoChange() = runTest {
        devices = true
        val s = session()
        for (tick in 0..100) said(s, shows(positionSec = 10 + tick / 5), then = 200)

        assertEquals(1, port.beats.size)
    }

    @Test
    fun aMoveIsSaidAtOnce() = runTest {
        devices = true
        val s = session()
        said(s, shows(positionSec = 10), then = 1_000)
        said(s, shows(positionSec = 600))

        assertEquals(listOf(10, 600), port.beats.map { it.second.positionSec })
    }

    @Test
    fun changesGoTwoASecondAtMostAndTheLastOfThemAlways() = runTest {
        devices = true
        val s = session()
        // A level dragged for two seconds.
        for (level in 1..20) said(s, shows(volume = level), then = 100)
        after(1_000)

        assertEquals(listOf(1, 5, 10, 15, 20), port.beats.map { it.second.volume })
    }

    @Test
    fun loadingIsSaidOnceItHasLasted() = runTest {
        devices = true
        val s = session()
        said(s, shows(), then = 1_000)
        said(s, shows(loading = true), then = 300)
        said(s, shows(), then = 1_000)
        assertEquals(listOf("playing"), port.beats.map { it.second.state })

        said(s, shows(loading = true), then = 499)
        assertEquals(listOf("playing"), port.beats.map { it.second.state })
        said(s, shows(loading = true), then = 1)
        assertEquals(listOf("playing", "loading"), port.beats.map { it.second.state })
        said(s, shows(loading = true))
        assertEquals(listOf("playing", "loading"), port.beats.map { it.second.state })
    }

    @Test
    fun aCastThatStaysLoadingIsSaidLoading() = runTest {
        devices = true
        val s = session()
        said(s, shows(), then = 1_000)
        // A TV says once that it buffers, and ticks no more.
        said(s, shows(loading = true), then = 499)
        assertEquals(listOf("playing"), port.beats.map { it.second.state })
        after(10_000)
        assertEquals(listOf("playing", "loading"), port.beats.map { it.second.state })
    }

    @Test
    fun oneLoadingIsOneBeatAlsoWhereThePlayerStutters() = runTest {
        devices = true
        val s = session()
        said(s, shows(), then = 1_000)
        repeat(5) {
            said(s, shows(loading = true), then = 300)
            said(s, shows(), then = 100)
        }
        assertEquals(listOf("playing"), port.beats.map { it.second.state })
        // The last one stays, with reports all along.
        repeat(20) { said(s, shows(loading = true), then = 250) }
        assertEquals(listOf("playing", "loading"), port.beats.map { it.second.state })
    }

    @Test
    fun aClockSetBackHoldsNoChangeBack() = runTest {
        devices = true
        val s = session()
        said(s, shows(), then = 1_000)
        clockSetByMs = -3_600_000
        said(s, shows(volume = 50), then = 1_000)
        said(s, shows(volume = 50, paused = true), then = 1_000)

        assertEquals(listOf("playing" to 100, "playing" to 50, "paused" to 50), port.beats.map { it.second.state to it.second.volume })
    }

    @Test
    fun aClockSetAheadSaysNoMoveAndSendsNoMoreThanTwoASecond() = runTest {
        devices = true
        val s = session()
        said(s, shows(positionSec = 10), then = 1_000)
        clockSetByMs = 3_600_000
        said(s, shows(positionSec = 11), then = 1_000)
        assertEquals(1, port.beats.size)

        said(s, shows(positionSec = 11, volume = 40))
        clockSetByMs = 7_200_000
        said(s, shows(positionSec = 11, volume = 60), then = 100)
        assertEquals(2, port.beats.size)
        after(400)
        runCurrent()
        assertEquals(listOf(100, 40, 60), port.beats.map { it.second.volume })
    }

    @Test
    fun aPauseAndATrackAreEachAChange() = runTest {
        devices = true
        val s = session()
        said(s, shows(), then = 1_000)
        said(s, shows(paused = true), then = 1_000)
        said(s, shows(paused = true, audio = "a1"), then = 1_000)

        assertEquals(listOf("playing" to "a0", "paused" to "a0", "paused" to "a1"), port.beats.map { it.second.state to it.second.audio })
    }

    @Test
    fun whatIsNotKnownIsLeftOutAndNoneIsSaid() = runTest {
        devices = true
        val s = session()
        said(s, shows(audio = null, subtitle = null), then = 1_000)
        said(s, shows(audio = "two words", subtitle = Shown("Deutsch (CC)")), then = 1_000)
        said(s, shows(audio = "audio/1", subtitle = Shown(null)))

        val beats = port.beats.map { it.second }
        assertEquals(listOf(null, "audio/1"), beats.map { it.audio })
        assertEquals(listOf(null, none), beats.map { it.subtitle })
        assertEquals(listOf(none, none), beats.map { it.part })
    }

    @Test
    fun aPlayerThatShowsNothingBeatsAsItDid() = runTest {
        devices = true
        val s = session()
        said(s, PlayReport(positionSec = 10))
        said(s, PlayReport(paused = true, positionSec = 900))
        assertEquals(0, port.beats.size)
    }

    @Test
    fun aChangeThatGotNoAnswerIsSentAgainAlsoPausedInTheBackground() = runTest {
        devices = true
        val s = session()
        said(s, shows(), then = 1_000)
        s.away(true)
        port.onBeat = { throw RuntimeException("no answer") }
        said(s, shows(paused = true))
        assertEquals(2, port.beats.size)
        port.onBeat = {}
        after(5_000)
        assertEquals("paused", port.beats.last().second.state)
        assertEquals(3, port.beats.size)
        after(60_000)
        assertEquals(3, port.beats.size)
    }

    private fun TestScope.after(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun refused(status: Int, code: String? = null, body: String = "", retryAfter: String? = null) =
        ApiStatusException(status, "/api/v1/play/sessions", code, body = body, retryAfter = retryAfter)

    private fun sessionEnded(by: String, name: String? = null) = refused(
        410,
        "session_ended",
        """{"error":"session_ended","by":"$by"${name?.let { ",\"name\":\"$it\"" }.orEmpty()},"detail":"ended"}""",
    )

    @Test
    fun itOpensForTheTitleOnThisDeviceAndSignsLinksWithItsPass() = runTest {
        val s = session()

        assertEquals(listOf(OpenPlaySession("play", "film", null, phone, "chino-mobile-android")), port.opened)
        assertEquals(SessionState.Open("s1", "pass-1", 0), s.state.value)
        assertEquals("pass-1", s.pass())
        assertEquals("https://m.example.com/x.m3u8?q=auto&stream=pass-1", s.link("https://m.example.com/x.m3u8?q=auto&stream=old", "account"))
    }

    @Test
    fun itBeatsEvery30SecondsPlayingOrPausedWithWhatThePlayerSays() = runTest {
        val s = session()
        s.report(PlayReport(paused = false, positionSec = 12, height = 1080))

        after(29_999)
        assertEquals(0, port.beats.size)
        after(1)
        assertEquals(listOf("s1" to PlayBeat("playing", "film", null, 12, 1080)), port.beats)

        s.report(PlayReport(paused = true, positionSec = 40))
        after(30_000)
        assertEquals("s1" to PlayBeat("paused", "film", null, 40, null), port.beats.last())
        assertEquals(2, port.beats.size)
    }

    @Test
    fun anotherTitleIsNamedAtOnceInTheSameSession() = runTest {
        val s = session()
        s.report(PlayReport(positionSec = 1400))

        s.show("next")
        runCurrent()

        // The next title's position is not the last one's.
        assertEquals(listOf("s1" to PlayBeat("playing", "next", null, null, null)), port.beats)
        assertEquals(1, port.opened.size)
    }

    @Test
    fun leavingEndsTheSessionAndBeatsNoMore() = runTest {
        val s = session()

        s.close()
        runCurrent()
        after(120_000)

        assertEquals(listOf("s1"), port.ended)
        assertEquals(0, port.beats.size)
        assertEquals(SessionState.Closed, s.state.value)
        assertNull(s.pass())
    }

    @Test
    fun leavingWhileItOpensEndsItOnceItIsOpen() = runTest {
        val answer = CompletableDeferred<OpenedPlaySession>()
        port.onOpen = { answer.await() }
        val s = session()

        s.close()
        runCurrent()
        answer.complete(OpenedPlaySession("late", "pass"))
        runCurrent()

        assertEquals(listOf("late"), port.ended)
        assertEquals(SessionState.Closed, s.state.value)
    }

    @Test
    fun aBeatAnsweredAfterThePlayerWasLeftOpensNothing() = runTest {
        val answer = CompletableDeferred<Unit>()
        val s = session()
        after(20_000)
        port.onBeat = {
            answer.await()
            throw sessionEnded("timeout")
        }
        after(10_000)

        // The viewer leaves while that beat is on its way.
        s.close()
        runCurrent()
        answer.complete(Unit)
        after(1_000)

        assertEquals(1, port.opened.size)
        assertEquals(listOf("s1"), port.ended)
        assertEquals(SessionState.Closed, s.state.value)
    }

    @Test
    fun anOpeningSlowerThan5SecondsIsNotWaitedForAndEndedWhenItComes() = runTest {
        val answer = CompletableDeferred<OpenedPlaySession>()
        port.onOpen = { answer.await() }
        val s = session()

        after(5_000)
        assertEquals(SessionState.None, s.state.value)
        answer.complete(OpenedPlaySession("late", "pass"))
        runCurrent()

        assertEquals(listOf("late"), port.ended)
        assertNull(s.pass())
    }

    @Test
    fun aServerWithoutSessionsChangesNothing() = runTest {
        port.onOpen = { throw refused(404, "404 page not found") }
        val s = session()

        after(120_000)

        assertEquals(SessionState.None, s.state.value)
        assertNull(s.pass())
        // Signed with the account's token, as the links were.
        assertEquals("https://m.example.com/x.m3u8?stream=old", s.link("https://m.example.com/x.m3u8?stream=old", "old"))
        assertEquals(0, port.beats.size)
        s.close()
        runCurrent()
        assertEquals(emptyList(), port.ended)
    }

    @Test
    fun aTitleTheAccountMayNotSeeIsMissing() = runTest {
        port.onOpen = { throw refused(404, "title_not_found") }

        assertEquals(SessionState.Missing, session().state.value)
    }

    @Test
    fun aRetryAnsweredTitleNotFoundDoesNotEndATitleThatPlays() = runTest {
        val s = session()
        port.onBeat = { throw refused(404) }
        after(30_000)
        port.onOpen = { throw refused(404, "title_not_found") }

        after(5_000)

        assertEquals(SessionState.None, s.state.value)
        assertTrue(s.seeking)
    }

    @Test
    fun neitherDoesTheReopeningAfterATimeout() = runTest {
        val s = session()
        after(20_000)
        port.onBeat = { throw sessionEnded("timeout") }
        port.onOpen = { throw refused(404, "title_not_found") }

        after(10_000)

        assertEquals(SessionState.None, s.state.value)
        assertTrue(s.seeking)
    }

    @Test
    fun aLostSessionsPassIsNotLeftInTheLinks() = runTest {
        val s = session()
        // A segment line of a playlist the player read under that pass.
        val line = "https://m.example.com/v1/items/film/play/v0/seg-1.m4s?stream=pass-1"
        port.onBeat = { throw refused(404) }

        after(30_000)

        assertEquals(line.replace("pass-1", "account"), s.link(line, "account"))
        assertEquals("https://m.example.com/a.jpg", s.link("https://m.example.com/a.jpg", "account"))
    }

    private val twoStreams = """{"error":"too_many_streams","maxStreams":2,"sessions":[
        {"id":"a","device":{"name":"Living Room","kind":"tv"},"title":"One","state":"playing","startedAt":"2026-12-22T17:42:00Z"},
        {"id":"b","device":{"name":"Desk","kind":"computer"},"title":"Two","state":"paused","startedAt":"2026-12-22T17:50:00Z"}
    ],"detail":"too many"}"""

    @Test
    fun atTheLimitItSaysWhereTheAccountPlaysAndWaits() = runTest {
        port.onOpen = { throw refused(409, "too_many_streams", twoStreams) }
        val s = session()
        val settled = async { s.settled() }
        after(120_000)

        val busy = s.state.value as SessionState.Busy
        assertEquals(2, busy.maxStreams)
        assertEquals(listOf("a", "b"), busy.sessions.map { it.id })
        assertEquals("Living Room", busy.sessions[0].device.name)
        assertEquals("paused", busy.sessions[1].state)
        assertEquals(1, port.opened.size)
        assertTrue(settled.isActive)
        settled.cancel()
    }

    @Test
    fun stopEndsThatStreamAndTheTitleStarts() = runTest {
        port.onOpen = { if (port.ended.isEmpty()) throw refused(409, "too_many_streams", twoStreams) else OpenedPlaySession("mine", "pass") }
        val s = session()
        val settled = async { s.settled() }

        s.stopOther("a")
        runCurrent()

        assertEquals(listOf("a"), port.ended)
        assertEquals("pass", s.pass())
        assertEquals("pass", (settled.await() as SessionState.Open).pass)
    }

    @Test
    fun aStreamThatCouldNotBeStoppedIsSaidAndTheListStays() = runTest {
        port.onOpen = { throw refused(409, "too_many_streams", twoStreams) }
        port.onEnd = { throw refused(503, "unavailable") }
        val s = session()

        assertFailsWith<ApiStatusException> { s.stopOther("a") }

        assertTrue(s.state.value is SessionState.Busy)
        assertEquals(1, port.opened.size)
    }

    @Test
    fun aStreamAlreadyGoneCountsAsStopped() = runTest {
        port.onOpen = { if (port.ended.isEmpty()) throw refused(409, "too_many_streams", twoStreams) else OpenedPlaySession("mine", "pass") }
        port.onEnd = { throw refused(404, "not found") }
        val s = session()

        s.stopOther("a")
        runCurrent()

        assertEquals("pass", s.pass())
    }

    @Test
    fun stoppedByAnAdminItStaysStoppedAndSaysWho() = runTest {
        val s = session()
        port.onBeat = { throw sessionEnded("admin", "Alex Urban") }

        after(30_000)
        after(120_000)

        assertEquals(SessionState.Stopped("admin", "Alex Urban"), s.state.value)
        assertEquals(1, port.opened.size)
        assertEquals(1, port.beats.size)
        assertNull(s.pass())
    }

    @Test
    fun stoppedFromAnotherDeviceItStaysStopped() = runTest {
        val s = session()
        port.onBeat = { throw sessionEnded("self") }

        after(30_000)
        after(120_000)

        assertEquals(SessionState.Stopped("self", null), s.state.value)
        assertEquals(1, port.opened.size)
    }

    @Test
    fun replacedByThisAppsOwnNextSessionItSaysNothing() = runTest {
        val old = session()
        port.onBeat = { if (port.beats.last().first == "s1") throw sessionEnded("self") }
        session()

        assertEquals(SessionState.Closed, old.check())
    }

    @Test
    fun timedOutItOpensAgainWithoutAWordForTheSameTitle() = runTest {
        val s = session()
        s.report(PlayReport(paused = true, positionSec = 300))
        after(90_000)
        port.onBeat = { if (port.beats.last().first == "s1") throw sessionEnded("timeout") }

        assertEquals("pass-2", (s.check() as SessionState.Open).pass)
        assertEquals(2, port.opened.size)
        assertEquals("film", port.opened.last().itemId)

        after(30_000)
        assertEquals("s2" to PlayBeat("paused", "film", null, 300, null), port.beats.last())
    }

    @Test
    fun aSessionThatKeepsEndingAtOnceIsPlayedWithoutAndAskedForAfterLonger() = runTest {
        val s = session()
        port.onBeat = { throw sessionEnded("timeout") }

        after(1_000)
        s.check()
        after(1_000)
        s.check()

        assertEquals(SessionState.None, s.state.value)
        assertTrue(s.seeking)
        assertEquals(2, port.opened.size)
        after(5_000)
        assertEquals("pass-3", s.pass())
        // The third ends at once as well: longer before the fourth.
        s.check()
        assertNull(s.pass())
        after(9_999)
        assertEquals(3, port.opened.size)
        after(1)
        assertEquals("pass-4", s.pass())
    }

    @Test
    fun sessionsThatLastedAWhileAreOpenedAgainEveryTime() = runTest {
        val s = session()
        port.onBeat = { throw sessionEnded("timeout") }

        after(30_000)
        after(30_000)
        after(30_000)

        assertEquals("pass-4", s.pass())
    }

    @Test
    fun aPausedPlayerThatTimedOutTakesItsPlaceBackOnlyOnceItPlays() = runTest {
        val s = session()
        s.report(PlayReport(paused = true, positionSec = 300))
        port.onBeat = { if (port.beats.last().first == "s1") throw sessionEnded("timeout") }

        after(30_000)
        after(300_000)
        assertEquals(1, port.opened.size)
        assertEquals(1, port.beats.size)

        s.report(PlayReport(paused = false, positionSec = 300))
        runCurrent()
        assertEquals(2, port.opened.size)
        assertEquals("pass-2", s.pass())

        after(30_000)
        assertEquals("s2" to PlayBeat("playing", "film", null, 300, null), port.beats.last())
    }

    @Test
    fun aCheckAskedOfAParkedSessionIsMadeOnceItsPlaceIsBack() = runTest {
        val s = session()
        s.report(PlayReport(paused = true, positionSec = 300))
        port.onBeat = { if (port.beats.last().first == "s1") throw sessionEnded("timeout") }
        after(30_000)

        // The app is back in front, or a link was refused: it rests.
        s.checkSoon()
        runCurrent()
        assertEquals(1, port.beats.size)

        s.report(PlayReport(paused = false, positionSec = 300))
        runCurrent()
        assertEquals("s2" to PlayBeat("playing", "film", null, 300, null), port.beats.last())
        assertEquals(2, port.beats.size)

        // Asked once.
        s.report(PlayReport(paused = false, positionSec = 301))
        runCurrent()
        assertEquals(2, port.beats.size)
    }

    @Test
    fun aRefusedPassIsRenewedOnce() = runTest {
        val s = session()

        s.renewPass()
        runCurrent()
        assertEquals(2, port.opened.size)
        assertEquals("pass-2", s.pass())

        // Turned down again: said by the player, and nothing more is opened.
        s.renewPass()
        runCurrent()
        assertEquals(2, port.opened.size)
    }

    @Test
    fun aPausedPlayerThatCannotGoOnWithoutItsPlaceTakesItBack() = runTest {
        val s = session()
        s.report(PlayReport(paused = true))
        port.onBeat = { if (port.beats.last().first == "s1") throw sessionEnded("timeout") }
        after(30_000)

        assertEquals("pass-2", (s.check() as SessionState.Open).pass)
        assertEquals(2, port.opened.size)
    }

    @Test
    fun anOpeningTheServerCouldNotCheckIsAskedOnceMoreAfterItsRetryAfter() = runTest {
        port.onOpen = { if (port.opened.size == 1) throw refused(503, "session_unchecked", retryAfter = "1") else OpenedPlaySession("s2", "pass-2") }
        val s = session()

        after(1_000)

        assertEquals("pass-2", s.pass())
    }

    @Test
    fun aStopTheServerCouldNotCheckIsAskedOnceMore() = runTest {
        port.onOpen = { if (port.ended.isEmpty()) throw refused(409, "too_many_streams", twoStreams) else OpenedPlaySession("mine", "pass") }
        port.onEnd = { if (port.ended.size == 1) throw refused(503, "session_unchecked", retryAfter = "1") }
        val s = session()

        s.stopOther("a")
        runCurrent()

        assertEquals(listOf("a", "a"), port.ended)
        assertEquals("pass", s.pass())
    }

    @Test
    fun theLimitIsNotAskedAboutWhileItPlays() = runTest {
        val s = session()
        port.onBeat = { throw refused(404) }
        after(30_000)
        port.onOpen = { throw refused(409, "too_many_streams", twoStreams) }

        after(5_000)
        assertEquals(SessionState.None, s.state.value)
        assertTrue(s.seeking)

        port.onOpen = { OpenedPlaySession("back", "pass-back") }
        after(10_000)
        assertEquals("pass-back", s.pass())
        assertEquals(3, port.opened.size)
    }

    @Test
    fun aPausedPlayerThatPlaysAgainAtTheLimitPlaysOn() = runTest {
        val s = session()
        s.report(PlayReport(paused = true))
        port.onBeat = { throw sessionEnded("timeout") }
        after(30_000)
        port.onOpen = { throw refused(409, "too_many_streams", twoStreams) }

        s.report(PlayReport(paused = false))
        runCurrent()

        assertEquals(SessionState.None, s.state.value)
        assertTrue(s.seeking)
    }

    @Test
    fun aServerKnownToKeepSessionsIsAskedAgainWhereTheFirstOpeningGetsNoAnswer() = runTest {
        server.learn(true)
        port.onOpen = { throw refused(502) }
        val s = session()
        assertEquals(SessionState.None, s.state.value)
        assertTrue(s.seeking)

        port.onOpen = { OpenedPlaySession("late", "pass-late") }
        after(5_000)

        assertEquals("pass-late", s.pass())
    }

    @Test
    fun aServerIsKnownByWhatItAnswers() = runTest {
        session()
        assertTrue(server.isKnown())

        port.onOpen = { throw refused(404) }
        session()
        assertFalse(server.isKnown())
    }

    @Test
    fun aBeatWithoutAnAnswerIsSentAgain5SecondsLater() = runTest {
        val s = session()
        port.onBeat = { if (port.beats.size == 1) throw RuntimeException("no answer") }

        after(30_000)
        assertEquals(1, port.beats.size)
        after(5_000)
        assertEquals(2, port.beats.size)
        assertEquals("pass-1", s.pass())
    }

    @Test
    fun aBusyServersRetryAfterIsHonoured() = runTest {
        session()
        port.onBeat = { if (port.beats.size == 1) throw refused(503, "session_unchecked", retryAfter = "1") }

        after(30_000)
        after(1_000)

        assertEquals(2, port.beats.size)
    }

    @Test
    fun aReopeningWithoutAnAnswerPlaysWithoutAndIsTriedAgainAfterLongerAndLonger() = runTest {
        val s = session()
        after(90_000)
        port.onBeat = { if (port.beats.last().first == "s1") throw sessionEnded("timeout") }
        port.onOpen = { if (port.opened.size in 2..7) throw RuntimeException("no answer") else OpenedPlaySession("s${port.opened.size}", "pass-${port.opened.size}") }

        s.check()
        // The dead pass is let go: the account's stream token plays on.
        assertNull(s.pass())
        assertTrue(s.seeking)
        for ((pause, asked) in listOf(5_000L to 3, 10_000L to 4, 20_000L to 5, 40_000L to 6, 60_000L to 7, 60_000L to 8)) {
            after(pause - 1)
            assertEquals(asked - 1, port.opened.size)
            after(1)
            assertEquals(asked, port.opened.size)
        }

        assertEquals("pass-8", s.pass())
        assertTrue(!s.seeking)
    }

    @Test
    fun aSessionTheServerNoLongerKnowsIsAskedForAgain() = runTest {
        val s = session()
        port.onBeat = { if (port.beats.size == 1) throw refused(404, "not found") }

        after(30_000)
        assertNull(s.pass())
        after(5_000)

        assertEquals("pass-2", s.pass())
    }

    @Test
    fun aBeatThatNeverAnswersIsGivenUpAndSentAgain() = runTest {
        session()
        port.onBeat = { if (port.beats.size == 1) awaitCancellation() }

        after(30_000)
        assertEquals(1, port.beats.size)
        after(5_000)
        after(5_000)

        assertEquals(2, port.beats.size)
    }

    @Test
    fun whoAsksWhetherItStandsWaitsAFewSecondsAtMost() = runTest {
        val s = session()
        port.onBeat = { awaitCancellation() }

        val asked = async { s.check() }
        after(5_000)

        assertTrue(asked.isCompleted)
        asked.cancel()
    }

    @Test
    fun aClosingWithoutAnAnswerIsGivenUp() = runTest {
        val s = session()
        port.onEnd = { awaitCancellation() }

        val closing = s.close()
        after(5_000)

        assertTrue(closing.isCompleted)
    }

    @Test
    fun aBeatThatKeepsFailingGoesBackToItsIntervalAfterAFewTries() = runTest {
        for (status in listOf(401, 500)) {
            port.beats.clear()
            val s = session()
            port.onBeat = { throw refused(status, "no") }

            after(30_000)
            after(5_000)
            after(5_000)
            after(5_000)
            assertEquals(4, port.beats.size)
            after(29_999)
            assertEquals(4, port.beats.size)
            after(1)
            assertEquals(5, port.beats.size)
            s.close()
            runCurrent()
        }
    }

    @Test
    fun inTheBackgroundItIsHeardFromOnlyWhileItPlaysAndAtOnceOnReturn() = runTest {
        val s = session()
        s.report(PlayReport(paused = false))

        s.away(true)
        after(30_000)
        assertEquals(1, port.beats.size)

        s.report(PlayReport(paused = true))
        after(120_000)
        assertEquals(1, port.beats.size)

        s.away(false)
        runCurrent()
        assertEquals(2, port.beats.size)
    }

    @Test
    fun playingAgainInTheBackgroundIsSaidAtOnce() = runTest {
        val s = session()
        s.report(PlayReport(paused = true))
        s.away(true)
        after(60_000)

        s.report(PlayReport(paused = false, positionSec = 9))
        runCurrent()

        assertEquals(listOf("s1" to PlayBeat("playing", "film", null, 9, null)), port.beats)
    }

    @Test
    fun aStreamStoppedFromTheDialogWhileHiddenIsFollowedByAnOpeningOnlyOnceBack() = runTest {
        port.onOpen = { if (port.ended.isEmpty()) throw refused(409, "too_many_streams", twoStreams) else OpenedPlaySession("mine", "pass") }
        val s = session()

        s.away(true)
        s.stopOther("a")
        after(120_000)

        assertEquals(1, port.opened.size)
        assertEquals(SessionState.Opening, s.state.value)

        s.away(false)
        runCurrent()
        assertEquals("pass", s.pass())
    }

    @Test
    fun soundInTheBackgroundCountsAsPlayingAndTakesALostSessionBack() = runTest {
        val s = session()
        s.report(PlayReport(paused = false))
        s.away(true)
        after(20_000)
        port.onBeat = { if (port.beats.last().first == "s1") throw sessionEnded("timeout") }

        after(10_000)
        after(600_000)

        assertEquals("pass-2", s.pass())
        assertEquals(2, port.opened.size)
    }

    @Test
    fun aPlayerThatNeverSaidItPlaysSaysNothingOnceHidden() = runTest {
        // Put away while the title or Zap's first card is still on its way.
        val s = session()
        s.away(true)

        after(300_000)

        assertEquals(0, port.beats.size)
    }

    @Test
    fun aPlayerThatNeverSaidItPlaysOpensNothingNewOnceHidden() = runTest {
        val s = session()
        after(20_000)
        s.away(true)
        port.onBeat = { throw sessionEnded("timeout") }

        after(10_000)
        // Nor where a link of its was refused and it asks.
        s.check()

        assertEquals(1, port.opened.size)
    }

    @Test
    fun aPlayerThatStartsPlayingWhileHiddenIsHeardFromAtOnce() = runTest {
        val s = session()
        s.away(true)

        s.report(PlayReport(paused = false))
        runCurrent()

        assertEquals(1, port.beats.size)
    }

    @Test
    fun anOvertakenOpeningIsNotAskedAgainBeforeThePlayerSaidItPlays() = runTest {
        port.onOpen = { if (port.opened.size == 1) throw sessionEnded("self") else OpenedPlaySession("s2", "pass-2") }
        val s = session()

        after(300_000)
        assertEquals(1, port.opened.size)

        s.report(PlayReport(paused = false))
        after(60_000)
        assertEquals("pass-2", s.pass())
    }

    @Test
    fun aPausedPlayerThatLostItsSessionOpensAnotherOnlyOnceBack() = runTest {
        val s = session()
        port.onBeat = { throw refused(404) }
        after(30_000)
        s.report(PlayReport(paused = true))
        s.away(true)

        after(300_000)

        assertEquals(1, port.opened.size)
        port.onBeat = {}
        s.away(false)
        runCurrent()
        assertEquals("pass-2", s.pass())
    }

    @Test
    fun aPausedPlayerInTheBackgroundOpensNothingEvenWhereALinkOfItsWasRefused() = runTest {
        val s = session()
        s.report(PlayReport(paused = true))
        s.away(true)
        port.onBeat = { throw sessionEnded("timeout") }

        s.check()

        assertEquals(1, port.opened.size)
        port.onBeat = {}
        s.away(false)
        runCurrent()
        assertEquals("pass-2", s.pass())
    }

    @Test
    fun aRefusedPassIsRenewedAlsoWhereATitlePlaysInTheBackground() = runTest {
        val s = session()
        s.report(PlayReport(paused = false))
        s.away(true)

        s.renewPass()

        assertEquals("pass-2", s.pass())
    }

    @Test
    fun aPassRenewalCancelledOnItsWayStillTakesTheNewSession() = runTest {
        val s = session()
        val answer = CompletableDeferred<Unit>()
        port.onOpen = {
            answer.await()
            OpenedPlaySession("s2", "pass-2")
        }
        val renewing = backgroundScope.launch { s.renewPass() }
        runCurrent()
        // The player that asked for it goes on to something else.
        renewing.cancel()
        answer.complete(Unit)
        runCurrent()
        // The server ended the first one "self", in favour of the second.
        port.onBeat = { if (port.beats.last().first == "s1") throw sessionEnded("self") }
        after(30_000)

        assertEquals("pass-2", s.pass())
    }

    @Test
    fun anOpeningOvertakenByANewerOneShowsNothingAndIsAskedAgainOnlyWhilePlayingInFront() = runTest {
        port.onOpen = { if (port.opened.size == 1) throw sessionEnded("self") else OpenedPlaySession("s2", "pass-2") }
        val s = session()
        assertEquals(SessionState.None, s.state.value)

        s.report(PlayReport(paused = true))
        after(300_000)
        assertEquals(1, port.opened.size)

        s.away(true)
        s.report(PlayReport(paused = false))
        after(300_000)
        assertEquals(1, port.opened.size)

        s.away(false)
        runCurrent()
        assertEquals("pass-2", s.pass())
    }

    @Test
    fun anOvertakenOpeningIsAskedAgainAfterAGrowingPause() = runTest {
        port.onOpen = { throw sessionEnded("self") }
        session().report(PlayReport(paused = false))

        after(4_999)
        assertEquals(1, port.opened.size)
        after(1)
        assertEquals(2, port.opened.size)
        after(10_000)
        assertEquals(3, port.opened.size)
    }

    @Test
    fun aPlayerThatStandsOnAnErrorSaysPausedAndSaysNothingInTheBackground() = runTest {
        val s = session()
        s.report(PlayReport(paused = false, positionSec = 75, height = 720))

        s.rest()
        after(30_000)
        assertEquals("s1" to PlayBeat("paused", "film", null, 75, 720), port.beats.last())

        s.away(true)
        after(120_000)
        assertEquals(1, port.beats.size)
    }

    @Test
    fun aPlayerThatLeftWhileItOpenedAsksAgainOnReturn() = runTest {
        val answer = CompletableDeferred<OpenedPlaySession>()
        port.onOpen = { if (port.opened.size == 1) answer.await() else OpenedPlaySession("s2", "pass-2") }
        val s = session()
        s.report(PlayReport(paused = true))

        s.away(true)
        after(120_000)
        assertEquals(1, port.opened.size)
        s.away(false)
        runCurrent()

        assertEquals("pass-2", s.pass())
    }
}
