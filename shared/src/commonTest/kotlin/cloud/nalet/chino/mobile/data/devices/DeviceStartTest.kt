@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.play.OpenedPlaySession
import cloud.nalet.chino.mobile.data.play.TookPlaySession
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A title another device starts here, and the stream it moves here or takes
 *  from here: whose player plays, whose place is saved, and what the screen
 *  shows, at each step that can go wrong. The stage fails where two play. */
class DeviceStartTest {
    private fun stage(block: suspend TestScope.(Stage) -> Unit) = runTest { block(Stage(this)) }

    private val notNow = DeviceAnswer.notNow

    /** Nothing came of it: the other device plays on, nothing was saved for
     *  it from here, and nothing of the start is on the screen. */
    private fun Stage.stayedThere() {
        assertTrue(server.other.plays, "the other device plays on")
        assertEquals(emptyList(), server.saves.filter { it.startsWith("phone item-1 ") })
        assertEquals(emptyList(), screens.filter { it.order != null })
        assertEquals(emptyList(), held)
    }

    @Test
    fun aTitleIsMovedHereAndGoesOnWhereTheOtherDeviceStood() = stage { stage ->
        val start = stage.start()
        stage.pass(900)
        assertTrue(stage.server.other.plays)
        assertEquals(false, stage.top.plays)
        val answer = stage.outcome(start)

        assertEquals(DeviceAnswer.done("playing", 601), answer)
        assertEquals("item-1", stage.top.itemId)
        assertTrue(stage.top.plays)
        assertEquals(false, stage.server.other.plays)
        // Its own place first, then this phone's, and none before the take.
        assertEquals(listOf("other item-1 601", "phone item-1 601"), stage.server.saves)
        assertEquals(listOf("open item-1 from old", "take old s1"), stage.server.calls.take(2))
        assertEquals("from Alex's phone", stage.top.did.last())
    }

    @Test
    fun whateverTheTimeItLoadsTheOtherDevicePlaysOnUntilTheTake() = stage { stage ->
        // Fifteen seconds and a little leave time for a take, nineteen none.
        for ((loadsInMs, moves) in listOf(1_000L to true, 15_500L to true, 19_000L to false, null to false)) {
            val one = Stage(this)
            one.loadsInMs = loadsInMs
            val answer = one.outcome(one.start())
            if (moves) {
                assertEquals(true, answer?.done, "$loadsInMs")
                assertTrue(one.top.plays)
            } else {
                assertEquals(notNow, answer, "$loadsInMs")
                one.stayedThere()
                assertEquals(0, one.server.calls.count { it.startsWith("take") })
            }
        }
        assertEquals(0, stage.screens.size)
    }

    @Test
    fun givenUpFourSecondsBeforeTheEnd() = stage { stage ->
        stage.loadsInMs = null
        val start = stage.start()
        stage.pass(15_900)
        assertTrue(start.isActive)
        stage.pass(200)
        assertEquals(notNow, start.await())
    }

    @Test
    fun aTitleThatBeganIsNotClosedWhileItsPlaceIsSaved() = stage { stage ->
        // Ready just before the sixteenth second, its place saved just after.
        stage.loadsInMs = 15_800
        stage.saveMs = 500
        val answer = stage.outcome(stage.start(itemId = "item-2", session = null))
        assertEquals(DeviceAnswer.done("playing", 300), answer)
        assertEquals("item-2", stage.top.itemId)
        assertTrue(stage.top.plays)
    }

    @Test
    fun aTakeThatIsOutIsFinishedPastThatPoint() = stage { stage ->
        stage.loadsInMs = 15_500
        stage.server.takes += { stage.server.handOver(tookMs = 3_000) }
        val answer = stage.outcome(stage.start())
        assertEquals(true, answer?.done)
        assertTrue(stage.top.plays)
    }

    @Test
    fun anAskReadLateIsNeitherDoneNorAnswered() = stage { stage ->
        assertNull(stage.start(lateMs = 20_001).await())
        assertEquals(emptyList(), stage.server.calls)
    }

    @Test
    fun aTakeWithoutAnAnswerIsSentOnceMoreAsItWas() = stage { stage ->
        stage.server.takes += {
            stage.server.handOver()
            throw IOException("lost")
        }
        stage.server.takes += { TookPlaySession(600, "playing") }
        assertEquals(DeviceAnswer.done("playing", 600), stage.outcome(stage.start()))
        assertEquals(listOf("take old s1", "take old s1"), stage.server.calls.filter { it.startsWith("take") })
        assertEquals(1, stage.server.opened.size)
    }

    @Test
    fun afterAServerErrorOrATimeoutItIsOpenedAndTakenOnceMore() = stage { _ ->
        val again = listOf<suspend () -> TookPlaySession>(
            { throw refusal(500) },
            { throw refusal(502) },
            { throw refusal(410, "session_ended", ""","by":"timeout"""") },
        )
        for ((i, first) in again.withIndex()) {
            val stage = Stage(this)
            stage.server.takes += first
            assertEquals(true, stage.outcome(stage.start())?.done, "case $i")
            assertEquals(
                listOf("open item-1 from old", "take old s1", "open item-1 from old", "take old s2"),
                stage.server.calls.take(4),
            )
        }
        // Twice, and the title stays where it is.
        for (i in again.indices) {
            val stage = Stage(this)
            stage.server.takes += again[i]
            stage.server.takes += again[i]
            assertEquals(notNow, stage.outcome(stage.start()), "case $i")
            assertEquals(2, stage.server.calls.count { it.startsWith("take") })
            stage.stayedThere()
        }
    }

    @Test
    fun theSecondSessionsTakeIsAlsoSentOnceMore() = stage { stage ->
        repeat(3) { stage.server.takes += { throw IOException("lost") } }
        assertEquals(true, stage.outcome(stage.start())?.done)
        assertEquals(
            listOf("take old s1", "take old s1", "take old s2", "take old s2"),
            stage.server.calls.filter { it.startsWith("take") },
        )
    }

    @Test
    fun aRefusedTakeIsNotSentAgain() = stage { _ ->
        for ((status, code) in listOf(409 to "other_title", 409 to "not_waiting", 404 to null, 503 to "devices_unavailable", 410 to "session_ended")) {
            val stage = Stage(this)
            stage.server.takes += { throw refusal(status, code, ""","by":"admin"""") }
            assertEquals(notNow, stage.outcome(stage.start()), "$status $code")
            assertEquals(1, stage.server.calls.count { it.startsWith("take") })
            stage.stayedThere()
        }
    }

    @Test
    fun aRefusedOpeningSaysWhyAndLeavesTheOtherDeviceAlone() = stage { _ ->
        // To take over: neither the limit nor a missing session is the title's.
        for ((status, code, why) in listOf(
            Triple(409, "too_many_streams", "not_now"),
            Triple(404, "title_not_found", "title_not_found"),
            Triple(503, "session_unchecked", "not_now"),
            Triple(500, null, "not_now"),
        )) {
            val stage = Stage(this)
            stage.server.openings += { throw refusal(status, code) }
            assertEquals(DeviceAnswer.refused(why), stage.outcome(stage.start()), "$status $code")
            stage.stayedThere()
        }
        // An ordinary one: its own code.
        for (code in listOf("too_many_streams" to 409, "title_not_found" to 404)) {
            val stage = Stage(this)
            stage.server.openings += { throw refusal(code.second, code.first) }
            assertEquals(DeviceAnswer.refused(code.first), stage.outcome(stage.start(session = null)))
            assertEquals(0, stage.screens.size)
        }
    }

    @Test
    fun whereTheServerKnowsNothingToTakeItIsAnOrdinaryStart() = stage { stage ->
        stage.server.fromKept = false
        stage.server.other.pause()
        val answer = stage.outcome(stage.start(paused = false))
        assertEquals(DeviceAnswer.done("playing", 300), answer)
        assertEquals(0, stage.server.calls.count { it.startsWith("take") })
        assertEquals(listOf("phone item-1 300"), stage.server.saves)
    }

    @Test
    fun aStartWithoutASessionBeginsWhereItIsToldPausedOrNot() = stage { _ ->
        for (paused in listOf(true, false)) {
            val stage = Stage(this)
            stage.server.other.pause()
            val answer = stage.outcome(stage.start(session = null, positionSec = 77.0, paused = paused))
            assertEquals(DeviceAnswer.done(if (paused) "paused" else "playing", 77), answer)
            assertEquals(!paused, stage.top.plays)
        }
    }

    @Test
    fun theOtherDevicesPauseIsTakenOver() = stage { stage ->
        stage.server.takes += { stage.server.handOver(paused = true) }
        assertEquals("paused", stage.outcome(stage.start())?.state)
        assertEquals(false, stage.top.plays)
        assertEquals("phone item-1 601", stage.server.saves.last())
    }

    @Test
    fun theTakesPlaceNeverLiesPastTheEndAndNoPlaceIsThePlayersOwn() = stage { _ ->
        val past = Stage(this)
        past.server.takes += { past.server.handOver().copy(positionSec = 9_999) }
        assertEquals(3_599, past.outcome(past.start())?.positionSec)
        val none = Stage(this)
        none.server.takes += { none.server.handOver().copy(positionSec = null) }
        assertEquals(300, none.outcome(none.start())?.positionSec)
    }

    @Test
    fun whatPlaysHereIsLeftWithItsPlaceAndIsBackWhereNothingComesOfIt() = stage { _ ->
        for (moves in listOf(true, false)) {
            val stage = Stage(this)
            stage.show(PhonePlayer(stage, "item-9", atMs = 50_000, plays = true))
            if (!moves) stage.server.takes += { throw refusal(503) }
            val answer = stage.outcome(stage.start())
            assertEquals(moves, answer?.done)
            assertEquals(1, stage.screens.size)
            assertEquals("phone item-9 50", stage.server.saves.first())
            assertEquals(if (moves) "item-1" else "item-9", stage.top.itemId)
            assertTrue(stage.top.plays)
            if (!moves) {
                assertEquals(50, stage.top.positionMs() / 1000)
                stage.stayedThere()
            }
        }
    }

    /** Still loading it says no place, and saves none. */
    @Test
    fun aTitleThatWasStillLoadingIsBackUnlessItWasStopped() = stage { _ ->
        for ((why, stops) in listOf(null to false, null to true, "session_ended" to false)) {
            val stage = Stage(this)
            val here = PhonePlayer(stage, "item-9")
            here.knowsPlace = false
            here.why = why
            stage.show(here)
            stage.loadsInMs = null
            val start = stage.start()
            stage.pass(500)
            assertEquals("item-1", stage.top.itemId)
            if (stops) stage.ask("stop")
            assertEquals(notNow, stage.outcome(start))
            val back = if (why == null && !stops) listOf("item-9") else emptyList()
            assertEquals(back, stage.screens.map { it.itemId }, "$why $stops")
            assertEquals(emptyList(), stage.server.saves)
        }
    }

    @Test
    fun aPausedTitleHereIsBackPaused() = stage { stage ->
        stage.show(PhonePlayer(stage, "item-9", atMs = 50_000, plays = false))
        stage.loadsInMs = null
        assertEquals(notNow, stage.outcome(stage.start()))
        assertEquals("item-9", stage.top.itemId)
        assertEquals(false, stage.top.plays)
    }

    @Test
    fun aTitleTheAccountCantHaveTakesNothingAway() = stage { stage ->
        val here = PhonePlayer(stage, "item-9", atMs = 50_000, plays = true)
        stage.show(here)
        stage.why = "title_not_found"
        assertEquals(DeviceAnswer.refused("title_not_found"), stage.outcome(stage.start()))
        assertEquals(here, stage.top)
        assertTrue(here.plays)
        assertEquals(emptyList(), stage.server.calls)
    }

    /** What ends a start before its take is sent, at each step. */
    @Test
    fun anythingThePersonDoesBeforeTheTakeEndsIt() = stage { _ ->
        val ends = mapOf<String, Stage.() -> Unit>(
            "a press" to { screens.lastOrNull()?.order?.press() },
            "the app put away" to {
                inFront = false
                players.putAway()
            },
            "the player left" to { screens.lastOrNull()?.let(::close) },
        )
        for ((what, end) in ends) {
            for (atMs in listOf(20L, 500L, 1_000L)) {
                val stage = Stage(this)
                val start = stage.start()
                stage.pass(atMs)
                stage.end()
                if (stage.screens.isEmpty() && what != "the app put away" && atMs == 20L) {
                    // Nothing is on the screen to be pressed or left yet.
                    assertEquals(true, stage.outcome(start)?.done)
                    continue
                }
                assertEquals(notNow, stage.outcome(start), "$what at $atMs")
                assertEquals(0, stage.server.calls.count { it.startsWith("take") }, "$what at $atMs")
                stage.stayedThere()
            }
        }
    }

    @Test
    fun anotherAccountEndsIt() = stage { stage ->
        val start = stage.start()
        stage.account = "ben"
        assertEquals(notNow, stage.outcome(start))
        stage.stayedThere()
        assertEquals(notNow, stage.players.take(asked("start").copy(itemId = "item-1", endsAtMs = 20_000), "anna") { true })
    }

    @Test
    fun onceTheTakeIsSentAPressDoesNothingAndAStopEndsIt() = stage { _ ->
        val pressed = Stage(this)
        val start = pressed.start()
        pressed.pass(1_250)
        assertEquals(1, pressed.server.calls.count { it.startsWith("take") })
        pressed.top.order?.press()
        assertEquals(true, pressed.outcome(start)?.done)

        val stopped = Stage(this)
        val other = stopped.start()
        stopped.pass(1_250)
        val stop = async { stopped.ask("stop") }
        assertEquals(notNow, stopped.outcome(other))
        assertEquals(DeviceAnswer.done(), stop.await())
        stopped.pass(5_000)
        assertEquals(0, stopped.screens.size)
        assertEquals(listOf("other"), stopped.server.saves.map { it.substringBefore(' ') })
    }

    @Test
    fun aStopEndsAStartAtEveryStepAndWhatPlayedStaysClosed() = stage { _ ->
        for (atMs in listOf(200L, 900L, 1_250L)) {
            val stage = Stage(this)
            stage.show(PhonePlayer(stage, "item-9", atMs = 50_000, plays = true))
            val start = stage.start()
            stage.pass(atMs)
            assertEquals(DeviceAnswer.done(), stage.ask("stop"), "$atMs")
            assertEquals(notNow, stage.outcome(start), "$atMs")
            assertEquals(0, stage.screens.size, "$atMs")
        }
    }

    @Test
    fun afterTheTakeAStopIsAnOrdinaryOne() = stage { stage ->
        stage.saveMs = 800
        val start = stage.start()
        stage.pass(1_700)
        assertTrue(stage.top.plays)
        val stop = async { stage.ask("stop") }
        assertEquals(true, stage.outcome(start)?.done)
        assertEquals(true, stop.await()?.done)
        assertEquals(0, stage.screens.size)
    }

    @Test
    fun putAwayAfterTheTakeWasSentTheTitleStandsAtItsPlace() = stage { stage ->
        val start = stage.start()
        stage.pass(1_250)
        stage.inFront = false
        stage.players.putAway()
        assertEquals(DeviceAnswer.done("paused", 601), stage.outcome(start))
        assertEquals(false, stage.top.plays)
        assertEquals("phone item-1 601", stage.server.saves.last())
    }

    @Test
    fun putAwayTheAppStartsNothing() = stage { stage ->
        stage.inFront = false
        assertEquals(notNow, stage.outcome(stage.start()))
        assertEquals(emptyList(), stage.server.calls)
    }

    @Test
    fun aSecondStartAndEveryOtherAskButStopWait() = stage { stage ->
        val first = stage.start()
        stage.pass(500)
        assertEquals(notNow, stage.outcome(stage.start(itemId = "item-2")))
        for (what in listOf("play", "pause", "handover", "next")) assertEquals(notNow, stage.ask(what), what)
        assertEquals(true, stage.outcome(first)?.done)
        assertEquals("item-1", stage.top.itemId)
        assertEquals(1, stage.server.opened.size)
    }

    @Test
    fun aScreenThatIsNotTheStartedPlayerIsNeverTakenAway() = stage { stage ->
        stage.loadsInMs = null
        val start = stage.start()
        stage.pass(500)
        val above = PhonePlayer(stage, "item-7")
        stage.show(above)
        assertEquals(notNow, stage.outcome(start))
        assertEquals(above, stage.top)
    }

    @Test
    fun whatIsKeptOfThePlaceIsHeldBackUntilTheEnd() = stage { stage ->
        val start = stage.start()
        stage.pass(200)
        assertEquals(listOf("item-1"), stage.held)
        stage.outcome(start)
        assertEquals(emptyList(), stage.held)
    }

    @Test
    fun anExtraStartsAtItsHeadAndSavesNothing() = stage { stage ->
        stage.server.other.pause()
        val answer = stage.outcome(stage.start(session = null, extraId = "x1", positionSec = 0.0))
        assertEquals(DeviceAnswer.done("playing", 0), answer)
        assertEquals("x1", stage.top.extraId)
        assertEquals(emptyList(), stage.server.saves)
    }

    @Test
    fun theTracksAreTheOnesNamedOrTheNearestToThem() = stage { _ ->
        val surround = TrackInfo(index = 1, language = "en", channels = 6, rendition = "a5", group = "g1")
        val stereo = TrackInfo(index = 0, language = "en", channels = 2, rendition = "a0", group = "g1")
        val comment = TrackInfo(index = 2, language = "en", channels = 2, rendition = "a3", group = "g2")

        suspend fun did(audio: String?, known: List<TrackInfo>, more: List<TrackInfo> = known, plays: Set<String>, subtitle: String? = null, said: Boolean = false): List<String> {
            val stage = Stage(this)
            stage.setUp = {
                tracks = known
                moreTracks = more
                playable = plays
            }
            stage.outcome(stage.start(audio = audio, subtitle = subtitle, subtitleSaid = said))
            return stage.top.did.filter { it.startsWith("audio") || it.startsWith("subtitles") }
        }
        assertEquals(listOf("audio a5"), did("a5", listOf(stereo, surround), plays = setOf("a0", "a5")))
        // Its stereo twin, found only where 5.1 is asked for.
        assertEquals(listOf("audio a0"), did("a5", listOf(comment, stereo), listOf(comment, stereo, surround), setOf("a0", "a3")))
        // No twin: one of its language. None at all: the player's own.
        assertEquals(listOf("audio a3"), did("a5", listOf(comment), listOf(comment, surround), setOf("a3")))
        assertEquals(emptyList(), did("a9", listOf(stereo), plays = setOf("a0")))
        // Left out is the player's own choice, null is none.
        assertEquals(emptyList(), did(null, listOf(stereo), plays = setOf("a0")))
        assertEquals(listOf("subtitles null"), did(null, listOf(stereo), plays = setOf("a0"), said = true))
        assertEquals(listOf("subtitles sub-1"), did(null, listOf(stereo), plays = setOf("a0"), subtitle = "sub-1", said = true))
    }

    @Test
    fun aTitleIsHandedOverWithTheStateFromBeforeThePause() = stage { stage ->
        stage.server.other.pause()
        val here = PhonePlayer(stage, "item-1", atMs = 125_400, plays = true)
        stage.show(here)
        assertEquals(DeviceAnswer.done("playing", 125), stage.ask("handover", "item-1"))
        assertEquals(listOf("pause", "leave"), here.did)
        assertEquals(listOf("phone item-1 125"), stage.server.saves)
        assertEquals(0, stage.screens.size)
        // Nothing is left to hand over.
        assertEquals(notNow, stage.ask("handover", "item-1"))
        assertEquals(1, stage.server.saves.size)
    }

    @Test
    fun aHandoverIsRefusedForAnotherTitleAndBeforeThePlaceIsKnown() = stage { stage ->
        stage.server.other.pause()
        val here = PhonePlayer(stage, "item-1", atMs = 125_000, plays = true)
        stage.show(here)
        assertEquals(notNow, stage.ask("handover", "item-2"))
        here.knowsPlace = false
        assertEquals(notNow, stage.ask("handover", "item-1"))
        assertTrue(here.plays)
        here.knowsPlace = true
        // A dialog over it is no reason.
        here.covered = true
        assertEquals(true, stage.ask("handover", "item-1")?.done)
    }

    @Test
    fun thisPhonesCastMayBeTakenFromAsATitleStartsOnThePhone() = stage { stage ->
        val asks = mutableListOf<String>()
        stage.players.cast = AskedCast { ask, _, _ ->
            asks += ask.what
            DeviceAnswer.done("playing", 700)
        }
        stage.server.takes += {
            val answer = stage.ask("handover", "item-1", cast = true)
            stage.server.other.pause()
            TookPlaySession(answer?.positionSec, answer?.state)
        }
        assertEquals(DeviceAnswer.done("playing", 700), stage.outcome(stage.start()))
        assertEquals(listOf("handover"), asks)
    }

    /** The phone and what it casts are two devices: a stop of the one leaves
     *  what starts on the other alone. */
    @Test
    fun aStopOfTheCastDoesntEndWhatStartsOnThePhone() = stage { stage ->
        val asks = mutableListOf<String>()
        stage.players.cast = AskedCast { ask, _, _ ->
            asks += ask.what
            DeviceAnswer.done(positionSec = 700)
        }
        val start = stage.start()
        stage.pass(500)
        assertEquals(DeviceAnswer.done(positionSec = 700), stage.ask("stop", cast = true))
        assertEquals(listOf("stop"), asks)
        assertEquals(true, stage.outcome(start)?.done)
        assertTrue(stage.top.plays)
    }

    @Test
    fun theOrderEndsOnce() = runTest {
        val order = StartOrder(StartWish("item-1"), null, 20_000, { testScheduler.currentTime }, this)
        order.fail("cannot_play")
        order.finish(DeviceAnswer.done())
        order.press()
        assertEquals(DeviceAnswer.cannotPlay, order.result())
    }

    @Test
    fun noTakeAfterASleepPastTheEnd() = runTest {
        var sleptMs = 0L
        val order = StartOrder(StartWish("item-1"), null, 20_000, { testScheduler.currentTime + sleptMs }, this)
        assertTrue(order.inTime())
        sleptMs = 16_000
        assertEquals(false, order.inTime())
        order.stop()
    }

    @Test
    fun nothingPlaysAfterASleepPastTheEnd() = stage { stage ->
        // The phone slept while the title loaded: the order's own timer is
        // behind, and nobody waits for the title any more.
        var sleptMs = 0L
        val order = StartOrder(StartWish("item-1"), null, 20_000, { stage.server.now() + sleptMs }, backgroundScope)
        val player = PhonePlayer(stage, "item-1", order = order)
        backgroundScope.launch { carryOut(order, player) { null } }
        stage.pass(500)
        sleptMs = 16_000
        stage.pass(1_000)
        assertEquals(notNow, order.over)
        assertEquals(false, player.plays)
        assertEquals(emptyList(), stage.server.saves)
    }

    @Test
    fun whereATitleGoesOn() {
        assertEquals(90_000, goOnAtMs(90, 5_000, 100_000))
        assertEquals(5_000, goOnAtMs(null, 5_000, 100_000))
        assertEquals(99_000, goOnAtMs(500, 0, 100_000))
        assertEquals(500_000, goOnAtMs(500, 0, null))
        assertEquals(0, goOnAtMs(-4, 0, 100_000))
    }

    @Test
    fun aSessionThatRunsOutWhileItWaitsIsOpenedOnce() = stage { stage ->
        stage.server.openings += { OpenedPlaySession("s1", "pass-s1", from = "old") }
        stage.server.openings += {
            delay(200)
            OpenedPlaySession("s2", "pass-s2", from = null)
        }
        stage.server.takes += { throw refusal(410, "session_ended", ""","by":"timeout"""") }
        stage.server.other.pause()
        // Gone meanwhile, there is nothing to take: it goes on as asked.
        assertEquals(DeviceAnswer.done("playing", 300), stage.outcome(stage.start()))
        runCurrent()
        assertEquals(1, stage.server.calls.count { it.startsWith("take") })
    }
}
