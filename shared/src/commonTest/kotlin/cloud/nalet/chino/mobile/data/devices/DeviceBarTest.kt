@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.data.api.respondText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val EARLIER = "2026-11-15T18:00:00Z"
private const val LATER = "2026-11-15T19:00:00Z"

class DeviceBarTest {
    private class App(
        val phone: Phone,
        val server: StandInServer,
        val bar: DeviceBar,
        val cast: MutableStateFlow<CastHere?>,
        val plays: MutableStateFlow<CastPlays?>,
        val tv: StandInTv,
    ) {
        val shown: DeviceBarState get() = bar.state.value

        /** The platform says what it casts, to the bar and to its controls. */
        fun casts(here: CastHere) {
            plays.value = shownBy(here)
            cast.value = here
        }
    }

    private fun app(block: suspend TestScope.(App) -> Unit) = runTest {
        val server = StandInServer(this)
        val phone = Phone(this, server)
        val cast = MutableStateFlow<CastHere?>(null)
        val plays = MutableStateFlow<CastPlays?>(null)
        val tv = StandInTv()
        val bar = DeviceBar(
            phone.devices,
            cast,
            plays,
            { askOwnCast(tv, it, BOOT + testScheduler.currentTime) },
            backgroundScope,
            now = { BOOT + testScheduler.currentTime },
        )
        val app = App(phone, server, bar, cast, plays, tv)
        phone.open()
        block(app)
    }

    private suspend fun TestScope.hello(app: App, vararg devices: String, arrived: Long? = null) {
        app.phone.last.hello(*devices, arrived = arrived)
        runCurrent()
    }

    private fun casting(session: String? = "s-cast", startedAtMs: Long = BOOT, state: PlayState = PlayState.Playing) =
        CastHere("Bedroom", session, "item-cast", "Big Buck Bunny", state, 60_000, 600_000, BOOT, startedAtMs)

    @Test
    fun noDeviceThatPlaysIsNoBar() = app { app ->
        hello(app, deviceData())
        assertEquals(listOf("Living Room TV"), app.shown.rows.map { it.name })
        assertNull(app.shown.bar)
    }

    @Test
    fun theBarShowsTheDeviceThatBeganLast() = app { app ->
        hello(
            app,
            deviceData(ref = TABLET, name = "Kitchen tablet", kind = "tablet", playing = playingData(session = "a", startedAt = LATER)),
            deviceData(playing = playingData(session = "b", startedAt = EARLIER)),
        )
        assertEquals(TABLET, app.shown.bar?.key)
        assertEquals(listOf("Kitchen tablet", "Living Room TV"), app.shown.rows.map { it.name })

        app.bar.choose(TV)
        runCurrent()
        assertEquals(TV, app.shown.bar?.key)

        // It stops: back to what plays.
        app.phone.last.device(deviceData())
        runCurrent()
        assertEquals(TABLET, app.shown.bar?.key)
    }

    @Test
    fun rowsGoByNameWhateverTheCase() = app { app ->
        hello(app, deviceData(ref = TABLET, name = "beamer"), deviceData(name = "Amp"), deviceData(ref = LAPTOP, name = "Cellar"))
        assertEquals(listOf("Amp", "beamer", "Cellar"), app.shown.rows.map { it.name })
    }

    @Test
    fun theTitleIsSaidWithItsCodeAndNotAtAllWhereTheServerNamesNone() = app { app ->
        hello(app, deviceData(playing = playingData()))
        assertEquals("Pioneer One — S01E03", app.shown.bar?.playing?.title)

        app.phone.last.device(deviceData(playing = playingData(itemId = null, title = null, code = null, positionSec = null, durationSec = null)))
        runCurrent()
        val playing = app.shown.bar!!.playing!!
        assertNull(playing.title)
        assertNull(playing.itemId)
        assertNull(playing.progress(BOOT))
        assertTrue(app.shown.bar!!.pressable)
    }

    @Test
    fun theLineMovesWithWhatPlaysAndStandsWithWhatIsPaused() = app { app ->
        hello(app, deviceData(playing = playingData(positionSec = 100, ageMs = 2_000, durationSec = 1_000)))
        val playing = app.shown.bar!!.playing!!
        assertEquals(0.102f, playing.progress(BOOT)!!, 0.0001f)
        assertEquals(0.112f, playing.progress(BOOT + 10_000)!!, 0.0001f)

        app.phone.last.device(deviceData(playing = playingData(state = "paused", positionSec = 100, ageMs = 2_000, durationSec = 1_000)))
        runCurrent()
        assertEquals(0.1f, app.shown.bar!!.playing!!.progress(BOOT + 10_000)!!, 0.0001f)
    }

    @Test
    fun whatADeviceCannotBeAskedIsNotPressed() = app { app ->
        hello(app, deviceData(can = "[]", playing = playingData()))
        assertFalse(app.shown.bar!!.pressable)
        app.bar.press(app.shown.bar!!)
        runCurrent()
        assertTrue(app.server.asks.isEmpty())

        // Paused, it takes a play: the pause it can't do is not the question.
        app.phone.last.device(deviceData(can = """["play"]""", playing = playingData(state = "paused")))
        runCurrent()
        assertEquals("play", app.shown.bar!!.press)
        assertTrue(app.shown.bar!!.pressable)

        app.phone.last.device(deviceData(connected = false, playing = playingData()))
        runCurrent()
        assertFalse(app.shown.bar!!.pressable)
    }

    @Test
    fun aPressWaitsForTheDeviceAndSaysNothingWhereItIsDone() = app { app ->
        hello(app, deviceData(playing = playingData()))
        app.server.silentAsk()
        app.bar.press(app.shown.bar!!)
        app.bar.press(app.shown.bar!!)
        runCurrent()
        assertTrue(app.shown.pressing)
        assertEquals(1, app.server.asks.size)
        assertTrue("\"do\":\"pause\"" in app.server.asks.single().body)
        // What the bar says stays what the device last reported.
        assertEquals(PlayState.Playing, app.shown.bar?.playing?.state)

        app.phone.pass(3_000)
        assertFalse(app.shown.pressing)
        assertEquals(DeviceNotice(TV, "Living Room TV", AskOutcome.NoAnswer), app.shown.notice)
        assertEquals(PlayState.Playing, app.shown.bar?.playing?.state)
        app.phone.pass(30_000)
        assertEquals(1, app.server.asks.size)
    }

    @Test
    fun aNoticeGoesWithItsCrossNewerWordOrANextPress() = app { app ->
        hello(app, deviceData(playing = playingData()))
        app.server.asked = { respondText("""{"error":"device_no_answer"}""", HttpStatusCode.GatewayTimeout) }
        suspend fun pressed() {
            app.bar.press(app.shown.bar!!)
            runCurrent()
            assertEquals(AskOutcome.NoAnswer, app.shown.notice?.outcome)
        }
        pressed()
        app.bar.dismissNotice()
        runCurrent()
        assertNull(app.shown.notice)

        pressed()
        app.phone.pass(10)
        app.phone.last.device(deviceData(playing = playingData(state = "paused")))
        runCurrent()
        assertNull(app.shown.notice)

        pressed()
        app.server.silentAsk()
        app.bar.press(app.shown.bar!!)
        runCurrent()
        assertNull(app.shown.notice)
    }

    /** The server's word of the TV pausing comes before the ask's answer. */
    @Test
    fun whatIsSaidSinceThePressAnswersItThoughTheAnswerIsLost() = app { app ->
        hello(app, deviceData(playing = playingData()))
        app.server.silentAsk()
        app.bar.press(app.shown.bar!!)
        app.phone.pass(1_000)
        app.phone.last.device(deviceData(playing = playingData(state = "paused")))
        runCurrent()
        app.phone.pass(2_000)
        assertFalse(app.shown.pressing)
        assertNull(app.shown.notice)
    }

    @Test
    fun aDeviceThatLeavesTakesItsNoticeWithIt() = app { app ->
        val tablet = deviceData(ref = TABLET, name = "Kitchen tablet", kind = "tablet", playing = playingData(session = "b", startedAt = EARLIER))
        hello(app, deviceData(playing = playingData(session = "a", startedAt = LATER)), tablet)
        // It leaves before the answer says it is gone, and once it has.
        app.server.asked = {
            delay(2_000)
            respondText("""{"error":"device_gone"}""", HttpStatusCode.NotFound)
        }
        app.bar.press(app.shown.bar!!)
        app.phone.pass(1_000)
        app.phone.last.event("gone", """{"ref":"$TV"}""")
        app.phone.pass(1_000)
        assertEquals(TABLET, app.shown.bar?.key)
        assertNull(app.shown.notice)

        app.server.asked = { respondText("", HttpStatusCode.GatewayTimeout) }
        app.bar.press(app.shown.bar!!)
        runCurrent()
        assertEquals("Kitchen tablet", app.shown.notice?.name)
        app.phone.last.event("gone", """{"ref":"$TABLET"}""")
        runCurrent()
        assertNull(app.shown.notice)
    }

    @Test
    fun aChoiceEndsWhenItsDeviceLeavesAndDoesNotComeBackWithIt() = app { app ->
        val tv = deviceData(playing = playingData(session = "a", startedAt = LATER))
        val tablet = deviceData(ref = TABLET, name = "Kitchen tablet", kind = "tablet", playing = playingData(session = "b", startedAt = EARLIER))
        hello(app, tv, tablet)
        app.bar.choose(TABLET)
        runCurrent()
        // The app's own connection gone and back: the tablet hasn't left.
        app.phone.put(away = true)
        app.phone.put(away = false)
        hello(app, tv, tablet)
        assertEquals(TABLET, app.shown.bar?.key)

        app.phone.last.event("gone", """{"ref":"$TABLET"}""")
        runCurrent()
        app.phone.last.device(tablet)
        runCurrent()
        assertEquals(TV, app.shown.bar?.key)

        // Left while the app wasn't connected: the next hello says so.
        app.bar.choose(TABLET)
        runCurrent()
        app.phone.put(away = true)
        app.phone.put(away = false)
        hello(app, tv)
        app.phone.last.device(tablet)
        runCurrent()
        assertEquals(TV, app.shown.bar?.key)

        // And this phone's cast: a choice of it ends with it.
        app.cast.value = casting(startedAtMs = 0)
        runCurrent()
        app.bar.choose(CAST_ROW)
        runCurrent()
        assertEquals(CAST_ROW, app.shown.bar?.key)
        app.cast.value = null
        runCurrent()
        app.cast.value = casting(startedAtMs = 0)
        runCurrent()
        assertEquals(TV, app.shown.bar?.key)
    }

    @Test
    fun withNoConnectionToTheDeviceItsLineStands() = app { app ->
        val playing = playingData(positionSec = 100, ageMs = 2_000, durationSec = 1_000)
        hello(app, deviceData(connected = false, playing = playing))
        val line = app.shown.bar!!.playing!!
        assertEquals(0.102f, line.progress(BOOT)!!, 0.0001f)
        assertEquals(0.102f, line.progress(BOOT + 80_000)!!, 0.0001f)
    }

    @Test
    fun aCastThatIsCutOffStandsAndIsNotPressed() = app { app ->
        val here = casting().copy(positionMs = 60_000, durationMs = 600_000)
        app.cast.value = here.cutOff(BOOT + 30_000)
        runCurrent()
        val row = app.shown.bar!!
        assertFalse(row.connected)
        assertFalse(row.pressable)
        // Where it stood as the TV stopped answering, and there it stays.
        assertEquals(0.15f, row.playing!!.progress(BOOT + 30_000)!!, 0.0001f)
        assertEquals(0.15f, row.playing!!.progress(BOOT + 90_000)!!, 0.0001f)
        assertEquals(here.cutOff(BOOT + 30_000), here.cutOff(BOOT + 30_000).cutOff(BOOT + 90_000))
    }

    @Test
    fun theLineGoesAsFastAsTheDevicePlays() = app { app ->
        val twice = playingData(positionSec = 100, ageMs = 0, durationSec = 1_000).replace("\"rate\":1,", "\"rate\":2,")
        hello(app, deviceData(playing = twice))
        assertEquals(0.12f, app.shown.bar!!.playing!!.progress(BOOT + 10_000)!!, 0.0001f)
    }

    @Test
    fun aPressSpinsTheButtonOfItsDeviceAlone() = app { app ->
        hello(
            app,
            deviceData(playing = playingData(session = "a", startedAt = LATER)),
            deviceData(ref = TABLET, name = "Kitchen tablet", kind = "tablet", playing = playingData(session = "b", startedAt = EARLIER)),
        )
        app.server.silentAsk()
        app.bar.press(app.shown.bar!!)
        runCurrent()
        assertTrue(app.shown.pressing)
        app.bar.choose(TABLET)
        runCurrent()
        assertFalse(app.shown.pressing)
        app.bar.choose(TV)
        runCurrent()
        assertTrue(app.shown.pressing)
    }

    @Test
    fun theBarsDeviceStandsFirstThenTheOthersByName() = app { app ->
        hello(
            app,
            deviceData(ref = LAPTOP, name = "Cellar", playing = playingData(session = "c", startedAt = LATER)),
            deviceData(ref = TABLET, name = "Beamer", playing = playingData(session = "b", startedAt = EARLIER)),
            deviceData(name = "Amp"),
        )
        assertEquals(listOf("Cellar", "Amp", "Beamer"), app.shown.rows.map { it.name })
        app.bar.choose(TABLET)
        runCurrent()
        assertEquals(listOf("Beamer", "Amp", "Cellar"), app.shown.rows.map { it.name })
    }

    @Test
    fun anEpisodesShowIsItsTitleWithoutTheCode() = app { app ->
        hello(app, deviceData(playing = playingData()))
        assertEquals("Pioneer One", app.shown.bar?.playing?.show)

        app.cast.value = casting(session = null, startedAtMs = BOOT + 1_000_000_000).copy(title = "Sintel — S01E01", show = "Sintel")
        runCurrent()
        assertEquals("Sintel", app.shown.rows.first { it.key == CAST_ROW }.playing?.show)
    }

    @Test
    fun thisPhonesCastIsARowInPlaceOfTheServersWordOfIt() = app { app ->
        hello(
            app,
            deviceData(playing = playingData(session = "s-tv", startedAt = EARLIER)),
            deviceData(ref = LAPTOP, name = "Alex's phone", playing = playingData(session = "s-cast", startedAt = LATER)),
        )
        app.cast.value = casting()
        runCurrent()
        assertEquals(listOf("Bedroom", "Living Room TV"), app.shown.rows.map { it.name })
        assertEquals(CAST_ROW, app.shown.bar?.key)
        // The server's word of the cast says its title, the phone's own cast
        // which title it is.
        assertEquals("Pioneer One — S01E03", app.shown.bar?.playing?.title)
        assertEquals("item-cast", app.shown.bar?.playing?.itemId)

        app.cast.value = casting(session = "another")
        runCurrent()
        assertEquals("Big Buck Bunny", app.shown.rows.first { it.key == CAST_ROW }.playing?.title)
        app.casts(casting())
        runCurrent()

        app.bar.press(app.shown.bar!!)
        runCurrent()
        assertEquals(listOf("pause"), app.tv.does)
        assertTrue(app.server.asks.isEmpty())
    }

    @Test
    fun aCastThatBeginsWhileATvPlaysTakesTheBar() = app { app ->
        // The server's clock is at 2026-11-15T19:00:00Z as the connection opens.
        hello(app, deviceData(playing = playingData(startedAt = LATER)), arrived = 1_794_769_200_000L)
        app.cast.value = casting(session = null, startedAtMs = BOOT + 1_000)
        runCurrent()
        assertEquals(CAST_ROW, app.shown.bar?.key)

        // One that began before the TV did leaves the TV in the bar.
        app.cast.value = casting(session = null, startedAtMs = BOOT - 1_000)
        runCurrent()
        assertEquals(TV, app.shown.bar?.key)
    }

    @Test
    fun theCastShowsWithNoConnectionToTheServer() = app { app ->
        app.casts(casting(state = PlayState.Paused))
        app.phone.put(away = true)
        runCurrent()
        assertEquals(CAST_ROW, app.shown.bar?.key)
        app.bar.press(app.shown.bar!!)
        runCurrent()
        assertEquals(listOf("play"), app.tv.does)
    }

    @Test
    fun anotherAccountTakesTheChoiceAndTheNoticeWithIt() = app { app ->
        val two = arrayOf(
            deviceData(playing = playingData(session = "a", startedAt = EARLIER)),
            deviceData(ref = TABLET, name = "Kitchen tablet", playing = playingData(session = "b", startedAt = LATER)),
        )
        hello(app, *two)
        app.bar.choose(TV)
        app.server.asked = { respondText("", HttpStatusCode.GatewayTimeout) }
        runCurrent()
        app.bar.press(app.shown.bar!!)
        runCurrent()
        assertEquals(AskOutcome.NoAnswer, app.shown.notice?.outcome)

        app.server.signedIn = "ben"
        app.phone.devices.want(DevicesWanted("ben", true))
        runCurrent()
        assertNull(app.shown.bar)
        assertNull(app.shown.notice)
        // The same refs, told to the other account: its own newest.
        hello(app, *two)
        assertEquals(TABLET, app.shown.bar?.key)
    }

    @Test
    fun theListIsTheAccountsThatOpenedItAndAChoiceClosesIt() = app { app ->
        hello(app, deviceData(playing = playingData()))
        app.bar.openList()
        runCurrent()
        assertTrue(app.shown.listOpen)
        app.bar.choose(TV)
        runCurrent()
        assertFalse(app.shown.listOpen)

        app.bar.openList()
        app.server.signedIn = "ben"
        app.phone.devices.want(DevicesWanted("ben", true))
        runCurrent()
        assertFalse(app.shown.listOpen)
    }

    @Test
    fun aCastsTitleIsSaidAsTheServersAre() {
        assertEquals("Pioneer One — S01E03", castTitle("Pioneer One · S01E03", "Pioneer One"))
        assertEquals("Pioneer One — S03E18–21", castTitle("Pioneer One · S03E18–21", "Pioneer One"))
        assertEquals("Pioneer One · Earthfall", castTitle("Pioneer One · Earthfall", "Pioneer One"))
        assertEquals("Sintel · Trailer", castTitle("Sintel · Trailer", null))
        assertNull(castTitle(null, "Pioneer One"))
    }

    @Test
    fun timesAreReadAsTheServerWritesThem() {
        assertEquals(0L, epochMillis("1970-01-01T00:00:00Z"))
        assertEquals(1_794_769_200_000L, epochMillis("2026-11-15T19:00:00Z"))
        assertEquals(951_868_800_000L, epochMillis("2000-03-01T00:00:00Z"))
        assertEquals(951_782_400_000L, epochMillis("2000-02-29T00:00:00.250Z"))
        assertNull(epochMillis("2026-11-15T19:00:00+01:00"))
    }
}
