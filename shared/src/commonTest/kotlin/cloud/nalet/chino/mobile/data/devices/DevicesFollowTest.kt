@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.flow.MutableStateFlow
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
