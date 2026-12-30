@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.api.respondText
import cloud.nalet.chino.mobile.ui.devices.AudioRow
import cloud.nalet.chino.mobile.ui.devices.ControlsView
import cloud.nalet.chino.mobile.ui.devices.RemoteTitle
import cloud.nalet.chino.mobile.ui.devices.audioAsk
import cloud.nalet.chino.mobile.ui.devices.back
import cloud.nalet.chino.mobile.ui.devices.controlsView
import cloud.nalet.chino.mobile.ui.devices.forward
import cloud.nalet.chino.mobile.ui.devices.mute
import cloud.nalet.chino.mobile.ui.devices.nextEpisode
import cloud.nalet.chino.mobile.ui.devices.seek
import cloud.nalet.chino.mobile.ui.devices.stopAsk
import cloud.nalet.chino.mobile.ui.devices.toggle
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ALL =
    """["play","pause","seek","back","forward","skip","next","previous","audio","subtitles","volume","stop"]"""

private const val DONE = """{ "state": "playing", "positionSec": 1200 }"""

/**
 * The full controls of another device (change 14.C21) over a stand-in server:
 * what shows while the device begins, goes on, stops, leaves and comes back,
 * and what is asked of it.
 */
class DeviceControlsTest {
    private class App(val phone: Phone, val server: StandInServer, val bar: DeviceBar, private val test: TestScope) {
        fun view(title: RemoteTitle = RemoteTitle(hasPrevious = true, hasNext = true)): ControlsView =
            checkNotNull(bar.controls.value) { "the controls are closed" }
                .let { controlsView(it, title, BOOT + test.testScheduler.currentTime) }

        val closed: Boolean get() = bar.controls.value == null
        val notice: DeviceNotice? get() = bar.controls.value?.notice

        /** What was asked so far: each ask's `do`. */
        val asked: List<String>
            get() = server.asks.map { Regex("\"do\":\"([a-z]+)\"").find(it.body)!!.groupValues[1] }

        fun ask(ask: Ask?) {
            bar.ask(checkNotNull(ask) { "nothing to ask" })
            test.runCurrent()
        }

        fun pass(ms: Long) = phone.pass(ms)
    }

    private fun tv(
        playing: String = playingData(),
        can: String = ALL,
        connected: Boolean = true,
    ) = deviceData(TV, can = can, connected = connected, playing = playing)

    private fun controls(vararg devices: String = arrayOf(tv()), block: suspend TestScope.(App) -> Unit) = runTest {
        val server = StandInServer(this)
        val phone = Phone(this, server)
        val bar = DeviceBar(
            phone.devices,
            MutableStateFlow<CastHere?>(null),
            MutableStateFlow<CastPlays?>(null),
            { AskReply(Outcome.NoAnswer) },
            backgroundScope,
            now = { BOOT + testScheduler.currentTime },
        )
        val app = App(phone, server, bar, this)
        phone.open()
        phone.last.hello(*devices)
        runCurrent()
        bar.openControls(TV)
        runCurrent()
        block(app)
    }

    private suspend fun TestScope.says(app: App, data: String) {
        app.phone.last.device(data)
        runCurrent()
    }

    // ---- what they are about ---------------------------------------------

    @Test
    fun theyOpenForADeviceThatPlaysAndForNoOther() = controls(tv(), deviceData(LAPTOP, "Laptop", "computer")) { app ->
        assertEquals("Pioneer One", app.view().heading)
        assertEquals("playing on Living Room TV", app.view().where)
        app.bar.closeControls()
        app.bar.openControls(LAPTOP)
        app.bar.openControls("d_nobody")
        runCurrent()
        assertTrue(app.closed)
    }

    @Test
    fun theyFollowTheirDeviceToTheNextEpisodeAndCloseWhenItPlaysNothing() = controls { app ->
        says(app, tv(playingData(itemId = "item-2", title = "Pioneer One", code = "S01E04", positionSec = 0)))
        assertEquals("item-2", app.view().titleKey)
        assertEquals("S01E04", app.view().episode)

        says(app, tv(playing = "null"))
        assertTrue(app.closed)
        // And stay closed when it plays again.
        says(app, tv())
        assertTrue(app.closed)
    }

    @Test
    fun theyCloseWhenTheirDeviceLeaves() = controls { app ->
        app.phone.last.event("gone", """{"ref":"$TV"}""")
        runCurrent()
        assertTrue(app.closed)
        says(app, tv())
        assertTrue(app.closed)
    }

    @Test
    fun theyTurnToAnotherDeviceOnlyWhenItIsChosenInTheList() = controls { app ->
        val tablet = deviceData(
            TABLET, "Tablet", "tablet", can = ALL,
            playing = playingData(session = "s-2", itemId = "item-9", title = "Sintel", code = null, startedAt = "2026-11-15T20:00:00Z"),
        )
        says(app, tablet)
        assertEquals(TV, app.view().key)
        app.bar.openList()
        runCurrent()
        assertEquals(TV, app.bar.state.value.marked)
        app.bar.choose(TABLET)
        runCurrent()
        assertEquals("Sintel", app.view().heading)
        assertFalse(app.bar.state.value.listOpen)
        assertEquals(TABLET, app.bar.state.value.bar?.key)
    }

    @Test
    fun anotherAccountClosesThem() = controls { app ->
        app.server.signedIn = "ben"
        app.phone.devices.want(DevicesWanted("ben", true))
        runCurrent()
        assertTrue(app.closed)
    }

    /** One TV in the list of both accounts: what the first asked of it is
     *  neither shown nor waited for under the second. */
    @Test
    fun anAskOfTheAccountBeforeHoldsNothingBackForTheNext() = controls { app ->
        app.server.silentAsk()
        app.bar.press(app.bar.state.value.bar!!)
        runCurrent()
        app.phone.open("ben")
        app.phone.last.hello(tv())
        runCurrent()
        assertFalse(app.bar.state.value.pressing)
        app.server.asked = { respondJson(DONE) }
        app.bar.press(app.bar.state.value.bar!!)
        runCurrent()
        assertEquals(listOf("pause", "pause"), app.asked)
    }

    // ---- one queue, over the bar and the controls ------------------------

    @Test
    fun theBarAndTheControlsHaveOneAskOutBetweenThem() = controls { app ->
        app.server.silentAsk()
        app.bar.press(app.bar.state.value.bar!!)
        runCurrent()
        app.ask(app.view().back())
        assertEquals(listOf("pause"), app.asked)
        assertTrue(Control.Toggle in app.view().busy)

        // Closed and opened again meanwhile: still the one.
        app.bar.closeControls()
        app.bar.openControls(TV)
        runCurrent()
        app.ask(app.view().forward())
        assertEquals(listOf("pause"), app.asked)
        assertTrue(app.bar.state.value.pressing)
    }

    @Test
    fun aPressOnTheBarAndOneOnTheControlsAtOnceGoOneAfterTheOther() = controls { app ->
        app.server.asked = {
            delay(1_000)
            respondJson(DONE)
        }
        app.bar.press(app.bar.state.value.bar!!)
        app.ask(app.view().forward())
        assertEquals(listOf("pause"), app.asked)
        app.pass(1_000)
        assertEquals(listOf("pause", "forward"), app.asked)
        app.pass(1_000)
        assertEquals(emptySet(), app.view().busy)
    }

    @Test
    fun aPressOfOneDeviceWaitsForNoneOfAnother() = controls(
        tv(),
        deviceData(TABLET, "Tablet", "tablet", can = ALL, playing = playingData(session = "s-2", itemId = "item-9")),
    ) { app ->
        app.server.silentAsk()
        app.ask(app.view().forward())
        app.bar.choose(TABLET)
        runCurrent()
        app.ask(app.view().forward())
        assertEquals(2, app.server.asks.size)
        assertTrue(app.server.asks[0].path.endsWith("/$TV/ask"))
        assertTrue(app.server.asks[1].path.endsWith("/$TABLET/ask"))
    }

    // ---- answers ---------------------------------------------------------

    @Test
    fun anAnswerIsTakenAfterFiftyMillisecondsAndJustBeforeThreeSeconds() {
        for (after in listOf(50L, 2_900L)) {
            controls { app ->
                app.server.asked = {
                    delay(after)
                    respondJson("""{ "state": "paused", "positionSec": 1300 }""")
                }
                app.ask(app.view().toggle())
                app.pass(after - 1)
                assertTrue(Control.Toggle in app.view().busy, "$after")
                app.pass(1)
                assertEquals(emptySet(), app.view().busy, "$after")
                assertTrue(app.view().paused)
                assertEquals("paused on Living Room TV", app.view().where)
                assertEquals(1300.0, app.view().positionSec)
                assertNull(app.notice)
            }
        }
    }

    @Test
    fun noAnswerIsSaidUntilTheDeviceIsHeardOfAgain() = controls { app ->
        app.server.silentAsk()
        app.ask(app.view().toggle())
        app.pass(DEVICE_ASK_MS - 1)
        assertNull(app.notice)
        app.pass(1)
        assertEquals(AskOutcome.NoAnswer, app.notice?.outcome)
        assertEquals("Living Room TV", app.notice?.name)
        assertEquals(emptySet(), app.view().busy)
        says(app, tv(playingData(state = "paused")))
        assertNull(app.notice)
    }

    @Test
    fun eachRefusalSaysWhatItIs() {
        val cases = listOf(
            "cannot_play" to AskOutcome.CannotPlay,
            "needs_click" to AskOutcome.NeedsClick,
            "not_now" to null,
        )
        for ((reason, said) in cases) {
            controls { app ->
                app.server.asked = { respondText("""{"error":"device_refused","reason":"$reason"}""", HttpStatusCode.Conflict) }
                app.ask(app.view().toggle())
                assertEquals(said, app.notice?.outcome, reason)
                assertEquals(emptySet(), app.view().busy, reason)
            }
        }
    }

    @Test
    fun tooManyAsksSayNothing() = controls { app ->
        app.server.asked = { respondText("""{"error":"too_many"}""", HttpStatusCode.TooManyRequests) }
        app.ask(app.view().toggle())
        assertNull(app.notice)
    }

    @Test
    fun aDeviceThatIsGoneByTheTimeItIsAskedDoesNotAnswer() = controls { app ->
        app.server.asked = { respondText("""{"error":"device_gone"}""", HttpStatusCode.NotFound) }
        app.ask(app.view().stopAsk())
        assertEquals(AskOutcome.NoAnswer, app.notice?.outcome)
    }

    @Test
    fun aRefusedTrackSaysNothingAndASurroundOneIsAskedOnceAsItsStereoForm() = controls { app ->
        app.server.asked = { respondText("""{"error":"device_refused","reason":"cannot_play"}""", HttpStatusCode.Conflict) }
        app.ask(app.view().audioAsk(AudioRow("a1", "Deutsch", "5.1", twin = "a2")))
        runCurrent()
        assertEquals(2, app.server.asks.size)
        assertTrue("\"track\":\"a1\"" in app.server.asks[0].body)
        assertTrue("\"track\":\"a2\"" in app.server.asks[1].body)
        assertNull(app.notice)
        // The mark stays with what plays.
        assertEquals("a0", app.view().audio)
    }

    @Test
    fun anAnswerWithoutAPlaceKeepsTheOneAnEarlierAnswerGave() = controls { app ->
        app.ask(app.view().seek(1500, 1043))
        app.server.asked = { respondJson("""{ "state": "playing", "positionSec": 1500 }""") }
        app.pass(1)
        app.server.asked = { respondJson("""{ "state": "playing", "positionSec": 1500 }""") }
        app.ask(app.view().seek(1600, 1500))
        app.server.asked = { respondJson("""{ "state": "playing" }""") }
        app.pass(5_000)
        app.ask(app.view().mute())
        assertTrue(app.view().muted)
        val at = app.view().positionSec!!
        // Counted on from the last answer's place, not from the device's word.
        assertTrue(at > 1_204.0, "$at")
    }

    @Test
    fun theAnswerToAStopSaysNoPlace() = controls { app ->
        app.server.asked = { respondJson("""{ "state": "stopped", "positionSec": 0 }""") }
        app.ask(app.view().stopAsk())
        assertTrue(app.view().positionSec!! > 1_000.0)
    }

    @Test
    fun aDragIsSentOnceAndTheHandleStaysThereUntilTheAnswer() = controls { app ->
        app.server.silentAsk()
        app.ask(app.view().seek(2000, 1043))
        assertEquals(listOf("seek"), app.asked)
        assertTrue("\"positionSec\":2000" in app.server.asks.single().body)
        app.pass(DEVICE_ASK_MS - 1)
        assertEquals(2000.0, app.view().positionSec)
        app.pass(1)
        // Given up: back to where the device is.
        assertTrue(app.view().positionSec!! < 1_100.0)
    }

    @Test
    fun theStepsCountUpWhileOneIsOut() = controls { app ->
        app.server.silentAsk()
        repeat(3) { app.ask(app.view().back()) }
        assertEquals(3, app.view().backCount)
        assertEquals(0, app.view().forwardCount)
        assertEquals(listOf("back"), app.asked)
        app.pass(DEVICE_ASK_MS)
        assertEquals(0, app.view().backCount)
        assertEquals(listOf("back"), app.asked)
    }

    @Test
    fun closingThemLeavesWhatWaitsUnasked() = controls { app ->
        app.server.asked = {
            delay(1_000)
            respondJson(DONE)
        }
        app.ask(app.view().forward())
        app.ask(app.view().nextEpisode())
        app.bar.closeControls()
        app.pass(5_000)
        assertEquals(listOf("forward"), app.asked)
    }

    @Test
    fun anotherTitleLeavesWhatWasTiedToTheOneBefore() = controls { app ->
        app.server.asked = {
            delay(1_000)
            respondJson(DONE)
        }
        app.ask(app.view().forward())
        app.ask(app.view().forward())
        says(app, tv(playingData(itemId = "item-2", positionSec = 0)))
        app.pass(5_000)
        assertEquals(listOf("forward"), app.asked)
        // The answer to the ask about the title before says nothing of this one.
        assertTrue(app.view().positionSec!! < 100.0)
    }

    // ---- without a connection --------------------------------------------

    @Test
    fun withoutItsConnectionTheDeviceTakesNothing() = controls { app ->
        says(app, tv(connected = false))
        val view = app.view()
        assertEquals("no connection to Living Room TV", view.where)
        assertTrue(view.off)
        assertFalse(view.devicesOff)
        app.ask(view.toggle())
        assertEquals(emptyList(), app.asked)
    }

    @Test
    fun whatWaitedIsNotAskedOnceTheDeviceIsConnectedAgain() = controls { app ->
        app.server.asked = {
            delay(1_000)
            respondJson(DONE)
        }
        app.ask(app.view().forward())
        app.ask(app.view().forward())
        says(app, tv(connected = false))
        app.pass(1_000)
        says(app, tv())
        app.pass(5_000)
        assertEquals(listOf("forward"), app.asked)
    }

    @Test
    fun withoutTheServerForTenSecondsTheyStayOffAndComeBackByThemselves() = controls { app ->
        app.server.unanswered(times = 4)
        app.phone.last.cut()
        app.pass(DEVICES_LOST_MS - 1)
        assertNull(app.bar.controls.value!!.unreachableAtMs)
        app.pass(1)
        val gone = app.view()
        assertNotNull(app.bar.controls.value!!.unreachableAtMs)
        assertEquals("Pioneer One", gone.heading)
        assertTrue(gone.off)
        assertTrue(gone.devicesOff)
        app.ask(gone.toggle())
        assertEquals(emptyList(), app.asked)
        // Back in reach.
        app.pass(120_000)
        app.phone.last.hello(tv(playingData(state = "paused")))
        runCurrent()
        assertFalse(app.view().off)
        assertTrue(app.view().paused)
        assertNull(app.bar.controls.value!!.unreachableAtMs)
    }

    @Test
    fun putAwayAndBackTheyShowWhatTheServerThenSays() = controls { app ->
        app.phone.put(away = true)
        // No old title is drawn meanwhile.
        assertTrue(app.view().blank)
        assertNull(app.view().heading)
        app.phone.put(away = false)
        assertTrue(app.view().blank)
        app.phone.last.hello(tv(playingData(itemId = "item-2", title = "Sintel", code = null)))
        runCurrent()
        assertEquals("Sintel", app.view().heading)
    }

    @Test
    fun putAwayAndBackTheyCloseWhereTheDevicePlaysNoMore() = controls { app ->
        app.phone.put(away = true)
        app.phone.put(away = false)
        app.phone.last.hello(tv(playing = "null"))
        runCurrent()
        assertTrue(app.closed)
    }

    // ---- what a device can -----------------------------------------------

    @Test
    fun whatItCanDecidesWhatIsThere() = controls(tv(can = """["play","pause","seek"]""")) { app ->
        val view = app.view()
        assertTrue(view.canToggle)
        assertTrue(view.seeks)
        assertFalse(view.back)
        assertFalse(view.forward)
        assertFalse(view.previous)
        assertFalse(view.next)
        assertFalse(view.stop)
        assertFalse(view.volume)
        assertNull(view.skip)
    }

    @Test
    fun aTitleTheServerDoesNotNameIsShownWithoutOneAndAnExtraHasItsOwnKey() = controls { app ->
        says(app, tv(playingData(itemId = null, title = null, code = null, positionSec = null, durationSec = null)))
        val unnamed = app.view()
        assertNull(unnamed.heading)
        assertNull(unnamed.episode)
        assertNull(unnamed.durationSec)
        assertFalse(unnamed.seeks)
        assertTrue(unnamed.canToggle)

        says(app, tv(playingData(title = "Trailer", code = null).replace("\"extraId\":null", "\"extraId\":\"extra-1\"")))
        assertEquals("extra-1", app.view().titleKey)
        assertEquals("Trailer", app.view().heading)
    }
}
