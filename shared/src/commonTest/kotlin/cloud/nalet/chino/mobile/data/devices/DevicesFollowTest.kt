@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import cloud.nalet.chino.mobile.ui.auth.AwayClock
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DevicesFollowTest {
    private class App(test: TestScope) {
        val front = MutableStateFlow(true)
        val casting = MutableStateFlow(false)
        val signedIn = MutableStateFlow<String?>("anna")
        val offered = MutableStateFlow(true)
        val shown = MutableStateFlow(true)
        var playing = false
        var replaced = false
        var wanted: DevicesWanted? = null

        init {
            test.backgroundScope.launch {
                followDevices(DevicesWhen(front, casting, signedIn, offered, shown), { playing }, { replaced }) { wanted = it }
            }
            test.runCurrent()
        }
    }

    private fun app(block: suspend TestScope.(App) -> Unit) = runTest { block(App(this)) }

    private val anna = DevicesWanted("anna", true)

    @Test
    fun wantedInFrontAndNotPutAway() = app { app ->
        assertEquals(anna, app.wanted)
        app.front.value = false
        runCurrent()
        assertNull(app.wanted)
        app.front.value = true
        runCurrent()
        assertEquals(anna, app.wanted)
    }

    @Test
    fun notWithoutAnAccountPastTheSignIn() = app { app ->
        app.signedIn.value = null
        runCurrent()
        assertNull(app.wanted)
    }

    @Test
    fun notOnAServerThatHasNoDevices() = app { app ->
        app.offered.value = false
        app.casting.value = true
        runCurrent()
        assertNull(app.wanted)
    }

    @Test
    fun anotherAccountAndTheSwitchAreSaid() = app { app ->
        app.signedIn.value = "ben"
        app.shown.value = false
        runCurrent()
        assertEquals(DevicesWanted("ben", false), app.wanted)
    }

    @Test
    fun aPhoneThatCastsKeepsItWhilePutAway() = app { app ->
        app.casting.value = true
        app.front.value = false
        runCurrent()
        assertEquals(anna, app.wanted)
        advanceTimeBy(3_600_000)
        assertEquals(anna, app.wanted)
        app.casting.value = false
        runCurrent()
        assertNull(app.wanted)
    }

    @Test
    fun aTitleThatPlaysOnKeepsItUntilItStopsAndAgainWhenItIsResumed() = app { app ->
        app.playing = true
        app.front.value = false
        runCurrent()
        advanceTimeBy(60_000)
        assertEquals(anna, app.wanted)
        app.playing = false
        advanceTimeBy(5_001)
        assertNull(app.wanted)
        advanceTimeBy(60_000)
        assertNull(app.wanted)
        app.playing = true
        advanceTimeBy(5_001)
        assertEquals(anna, app.wanted)
    }

    @Test
    fun replacedItIsNotOpenedAgainBeforeTheAppIsInFront() = app { app ->
        app.playing = true
        app.front.value = false
        app.replaced = true
        runCurrent()
        advanceTimeBy(60_000)
        assertNull(app.wanted)
        app.front.value = true
        runCurrent()
        assertEquals(anna, app.wanted)
    }

    /** The app with what its player says, and the system's task. */
    private class Playing(test: TestScope, pausedKeptMs: Long = PAUSED_KEPT_MS) {
        val front = MutableStateFlow(true)
        val player = MutableStateFlow<Boolean?>(null)
        val held = MutableStateFlow(false)
        var playing = false
        var fronts = 0
        var wanted: DevicesWanted? = null

        init {
            test.backgroundScope.launch {
                followDevices(
                    DevicesWhen(front, flowOf(false), flowOf("anna"), flowOf(true), flowOf(true), player, held),
                    playing = { playing },
                    want = { wanted = it },
                    front = { fronts++ },
                    pausedKeptMs = pausedKeptMs,
                )
            }
            test.runCurrent()
        }

        fun plays(yes: Boolean, test: TestScope) {
            playing = yes
            player.value = yes
            test.runCurrent()
        }
    }

    @Test
    fun pausedWhilePutAwayItIsKeptOneMinuteMore() = runTest {
        val app = Playing(this)
        app.plays(true, this)
        app.front.value = false
        runCurrent()
        app.plays(false, this)
        advanceTimeBy(59_999)
        assertEquals(anna, app.wanted)
        advanceTimeBy(1)
        runCurrent()
        assertNull(app.wanted)
    }

    @Test
    fun playedAgainWithinTheMinuteItIsAMinuteAgainAtTheNextPause() = runTest {
        val app = Playing(this)
        app.plays(true, this)
        app.front.value = false
        app.plays(false, this)
        advanceTimeBy(40_000)
        app.plays(true, this)
        advanceTimeBy(600_000)
        assertEquals(anna, app.wanted)
        app.plays(false, this)
        advanceTimeBy(59_999)
        assertEquals(anna, app.wanted)
        advanceTimeBy(1)
        runCurrent()
        assertNull(app.wanted)
    }

    @Test
    fun pausedAsItIsPutAwayNothingIsKept() = runTest {
        val app = Playing(this)
        app.plays(true, this)
        app.plays(false, this)
        app.front.value = false
        advanceTimeBy(5_001)
        assertNull(app.wanted)
    }

    @Test
    fun aPlayerThatClosesWhilePutAwayKeepsNothing() = runTest {
        val app = Playing(this)
        app.plays(true, this)
        app.front.value = false
        runCurrent()
        app.playing = false
        app.player.value = null
        advanceTimeBy(5_001)
        assertNull(app.wanted)
    }

    @Test
    fun whereTheSystemGivesNoMinuteTheTaskAloneKeepsIt() = runTest {
        val app = Playing(this, pausedKeptMs = 0)
        app.plays(true, this)
        app.front.value = false
        app.held.value = true
        app.plays(false, this)
        advanceTimeBy(20_000)
        assertEquals(anna, app.wanted)
        app.held.value = false
        runCurrent()
        assertNull(app.wanted)
    }

    @Test
    fun whatWasSeenPlayingAMomentAgoKeepsNothingForAPlayerThatIsPaused() = runTest {
        val app = Playing(this, pausedKeptMs = 0)
        app.plays(true, this)
        app.front.value = false
        app.held.value = true
        app.player.value = false
        runCurrent()
        // The task is taken back early: the title played seconds ago.
        app.held.value = false
        runCurrent()
        assertNull(app.wanted)
        advanceTimeBy(5_001)
        assertNull(app.wanted)
    }

    @Test
    fun playedAgainFromElsewhereTheConnectionStaysUp() = runTest {
        val front = MutableStateFlow(true)
        val player = MutableStateFlow<Boolean?>(null)
        // What the app has seen playing: a title within the last 10 seconds,
        // noted a moment after the player says it plays.
        var seenAt = -100_000L
        val wants = mutableListOf<DevicesWanted?>()
        backgroundScope.launch {
            followDevices(
                DevicesWhen(front, flowOf(false), flowOf("anna"), flowOf(true), flowOf(true), player),
                playing = { testScheduler.currentTime - seenAt <= PLAYED_LATELY_MS },
                pausedKeptMs = PAUSED_KEPT_MS,
                want = { wants += it },
            )
        }
        runCurrent()
        player.value = true
        seenAt = testScheduler.currentTime
        runCurrent()
        front.value = false
        runCurrent()
        player.value = false
        advanceTimeBy(30_000)
        wants.clear()

        player.value = true
        runCurrent()
        advanceTimeBy(1_000)
        seenAt = testScheduler.currentTime
        advanceTimeBy(10_000)
        runCurrent()

        assertTrue(wants.isNotEmpty())
        assertTrue(wants.none { it == null }, "$wants")
    }

    @Test
    fun comingToTheFrontIsTold() = runTest {
        val app = Playing(this)
        assertEquals(1, app.fronts)
        app.front.value = false
        runCurrent()
        app.front.value = true
        runCurrent()
        assertEquals(2, app.fronts)
    }

    @Test
    fun aPlayersLastWordCountsForAWhile() {
        var now = 1_000L
        val clock = AwayClock { now }
        assertFalse(clock.playedWithin(PLAYED_LATELY_MS))
        clock.playing()
        now += PLAYED_LATELY_MS
        assertTrue(clock.playedWithin(PLAYED_LATELY_MS))
        now += 1
        assertFalse(clock.playedWithin(PLAYED_LATELY_MS))
    }
}
