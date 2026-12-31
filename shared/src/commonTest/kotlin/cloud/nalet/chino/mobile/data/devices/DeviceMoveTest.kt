@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.api.respondText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ALL = """["play","pause","stop","start"]"""

/** A title this phone starts on another device, moves from one to another, or
 *  takes here (casting.md 14.7.3 and 14.7.7): what is asked of whom, what is
 *  said, and which device counts as chosen, over the server's real routes. */
class DeviceMoveTest {
    private class App(val phone: Phone, val server: StandInServer) {
        lateinit var bar: DeviceBar
        val cast = MutableStateFlow<CastHere?>(null)
        val plays = MutableStateFlow<CastPlays?>(null)
        val idle = MutableStateFlow<String?>(null)
        val moves = MutableStateFlow(true)

        /** What this phone was asked to start, itself or on its cast. */
        val here = mutableListOf<Pair<StartWish, Boolean>>()
        var hereAnswers: suspend () -> DeviceAnswer? = { DeviceAnswer.done("playing", 0) }

        val shown: DeviceBarState get() = bar.state.value
        val bodies: List<String> get() = server.asks.map { it.body }

        fun means(key: String?): RowMeans? =
            rowMeans(key?.let { k -> shown.rows.first { it.key == k } }, shown.list(inPlayer = false), shown.moves)
    }

    private fun app(vararg devices: String, block: suspend TestScope.(App) -> Unit) = runTest {
        val server = StandInServer(this)
        val phone = Phone(this, server)
        val app = App(phone, server)
        val tv = StandInTv()
        val now = { BOOT + testScheduler.currentTime }
        app.bar = DeviceBar(
            phone.devices, app.cast, app.plays, { askOwnCast(tv, it, now()) }, backgroundScope, now = now, idle = app.idle, moves = app.moves,
            here = { wish, onCast ->
                app.here += wish to onCast
                app.hereAnswers()
            },
        )
        phone.open()
        phone.last.hello(*devices)
        runCurrent()
        block(app)
    }

    private fun tv(playing: String = "null", can: String = ALL) = deviceData(can = can, playing = playing)
    private fun tablet(playing: String = "null", can: String = ALL) =
        deviceData(ref = TABLET, name = "Kitchen tablet", kind = "tablet", can = can, playing = playing)

    private fun StandInServer.refuse(reason: String) {
        asked = { respondText("""{"error":"device_refused","reason":"$reason"}""", HttpStatusCode.Conflict) }
    }

    private val film = PagePress("play", "film-1", "Sintel", "Sintel", over = false)
    private val noTracks: suspend (String) -> ChosenTracks = { ChosenTracks() }

    // ---- moving from one device to another

    @Test
    fun aMoveAsksTheOtherDeviceToStartFromWhereTheTitleStands() = app(tv(playingData(positionSec = 60, ageMs = 1_000)), tablet()) { app ->
        app.server.silentAsk()
        app.bar.openList()
        app.phone.pass(4_000)
        app.bar.pick(app.means(TABLET)!!)
        runCurrent()

        val ask = app.server.asks.single()
        assertTrue(TABLET in ask.path)
        // 60 s, a second old when it came, and four more since.
        for (said in listOf("\"do\":\"start\"", "\"itemId\":\"item-1\"", "\"positionSec\":65", "\"audio\":\"a0\"", "\"subtitle\":null", "\"paused\":false", "\"session\":\"s-1\"")) {
            assertTrue(said in ask.body, "$said in ${ask.body}")
        }
        // Meanwhile the bar says where it loads, and its line stands.
        val bar = app.shown.bar!!
        assertEquals("Kitchen tablet", bar.name)
        assertEquals(PlayState.Loading, bar.playing?.state)
        assertEquals(bar.playing?.progress(BOOT + 4_000), bar.playing?.progress(BOOT + 60_000))
        assertFalse(app.shown.listOpen)
    }

    @Test
    fun theDeviceATitleWasMovedToCountsAsChosen() = app(tv(playingData()), tablet()) { app ->
        app.bar.pick(app.means(TABLET)!!)
        runCurrent()
        assertEquals(TABLET, app.shown.chosen)
        assertNull(app.shown.starting)
        assertNull(app.shown.notice)
    }

    @Test
    fun aMoveHasTwentyOneSecondsAndASecondPressDoesNothingMeanwhile() = app(tv(playingData()), tablet(), deviceData(ref = LAPTOP, name = "Cellar", can = ALL)) { app ->
        app.server.silentAsk()
        val toTablet = app.means(TABLET)!!
        val toLaptop = app.means(LAPTOP)!!
        val toHere = app.means(null)!!
        app.bar.pick(toTablet)
        runCurrent()
        for (again in listOf(toTablet, toLaptop, toHere)) app.bar.pick(again)
        app.phone.pass(20_900)
        assertNotNull(app.shown.starting)
        assertEquals(1, app.server.asks.size)
        assertEquals(emptyList(), app.here)

        app.phone.pass(200)
        assertNull(app.shown.starting)
        assertEquals(DeviceNotice(TABLET, "Kitchen tablet", AskOutcome.NoAnswer), app.shown.notice)
        // The bar is about what plays again, and nobody is chosen.
        assertEquals(TV, app.shown.bar?.key)
        assertNull(app.shown.chosen)
        assertEquals(1, app.server.asks.size)
    }

    @Test
    fun whyATitleWasNotStartedIsSaid() = app(tv(playingData()), tablet()) { app ->
        val said = mapOf(
            "cannot_play" to AskOutcome.CannotPlay,
            "title_not_found" to AskOutcome.CannotPlay,
            "needs_click" to AskOutcome.NeedsClick,
            "too_many_streams" to AskOutcome.TooManyStreams,
            "not_now" to AskOutcome.NoAnswer,
            "something_new" to AskOutcome.NoAnswer,
        )
        for ((reason, outcome) in said) {
            app.server.refuse(reason)
            app.bar.pick(app.means(TABLET)!!)
            runCurrent()
            assertEquals(DeviceNotice(TABLET, "Kitchen tablet", outcome), app.shown.notice, reason)
            assertNull(app.shown.chosen)
        }
        // The next press takes it away.
        app.server.silentAsk()
        app.bar.pick(app.means(TABLET)!!)
        runCurrent()
        assertNull(app.shown.notice)
    }

    @Test
    fun aStartWaitsForTheAskThatIsOutAndAStopEndsIt() = app(tv(), tablet(playingData())) { app ->
        val first = CompletableDeferred<Unit>()
        app.server.asked = {
            first.await()
            respondJson("""{"state":"paused"}""")
        }
        app.bar.press(app.shown.bar!!)
        runCurrent()
        // Started there anew while its pause is not answered.
        app.bar.choose(TABLET)
        runCurrent()
        assertTrue(app.bar.startsOnChosen(film, noTracks))
        runCurrent()
        assertEquals(1, app.server.asks.size)
        first.complete(Unit)
        runCurrent()
        assertEquals(2, app.server.asks.size)
        assertTrue("\"do\":\"start\"" in app.bodies.last())
    }

    @Test
    fun aStopOfTheDeviceGivesTheStartUpWithoutAWord() = app(tablet(playingData())) { app ->
        for (queued in listOf(false, true)) {
            app.server.silentAsk()
            app.bar.openControls(TABLET)
            app.bar.choose(TABLET)
            runCurrent()
            if (queued) {
                app.bar.ask(Ask(Control.Toggle, "pause"))
                runCurrent()
            }
            val before = app.server.asks.size
            app.bar.startsOnChosen(film, noTracks)
            runCurrent()
            assertNotNull(app.shown.starting, "queued: $queued")
            app.bar.ask(Ask(Control.Stop, "stop"))
            runCurrent()
            assertNull(app.shown.starting, "queued: $queued")
            assertNull(app.shown.notice)
            assertEquals(if (queued) 0 else 1, app.bodies.drop(before).count { "\"do\":\"start\"" in it })
            app.phone.pass(30_000)
            app.bar.dismissNotice()
            runCurrent()
        }
    }

    @Test
    fun aRowDoesWhatItMeantWhenItWasPressedOrNothing() = app(tv(playingData()), tablet()) { app ->
        val move = app.means(TABLET)!!
        val here = app.means(null)!!
        // The TV goes on to the next title before the finger is down.
        app.phone.last.device(tv(playingData(itemId = "item-2", session = "s-2")))
        runCurrent()
        app.bar.pick(move)
        app.bar.pick(here)
        // It stops: the row would choose now.
        app.phone.last.device(tv())
        runCurrent()
        app.bar.pick(move)
        runCurrent()
        assertEquals(emptyList(), app.bodies)
        assertEquals(emptyList(), app.here)
        assertNull(app.shown.chosen)
        // It left.
        val choose = app.means(TABLET)!!
        app.phone.last.event("gone", """{"ref":"$TABLET"}""")
        runCurrent()
        app.bar.pick(choose)
        runCurrent()
        assertNull(app.shown.chosen)
    }

    @Test
    fun anExtraMovesAsWhatItIs() = app(tv(playingData().replace("\"extraId\":null", "\"extraId\":\"extra-1\"")), tablet()) { app ->
        app.bar.pick(app.means(TABLET)!!)
        runCurrent()
        assertTrue("\"extraId\":\"extra-1\"" in app.bodies.single())
    }

    @Test
    fun aPlaceNobodySaysIsLeftToTheOtherDevice() = app(tv(playingData(positionSec = null)), tablet()) { app ->
        app.bar.pick(app.means(TABLET)!!)
        runCurrent()
        assertFalse("positionSec" in app.bodies.single())
    }

    @Test
    fun anotherAccountEndsAStartWithoutAWord() = app(tv(playingData()), tablet()) { app ->
        app.server.asked = {
            delay(5_000)
            respondText("""{"error":"device_refused","reason":"cannot_play"}""", HttpStatusCode.Conflict)
        }
        app.bar.pick(app.means(TABLET)!!)
        runCurrent()
        app.server.signedIn = "ben"
        app.phone.devices.want(DevicesWanted("ben", true))
        runCurrent()
        app.phone.last.hello(tv(playingData()), tablet())
        app.phone.pass(10_000)
        assertNull(app.shown.starting)
        assertNull(app.shown.notice)
        assertNull(app.shown.chosen)
        // And the next account's own start goes out.
        app.server.silentAsk()
        app.bar.pick(app.means(TABLET)!!)
        runCurrent()
        assertNotNull(app.shown.starting)
    }

    /** What comes of it after that is said to nobody, chooses nothing and
     *  leaves the next account's own start as it is. */
    @Test
    fun aStartOfTheAccountBeforeEndsWithoutAWord() = runTest {
        val row = RowPlaying("item-1", "Sintel", PlayState.Playing, 0, 600_000, 1.0, 0, 0)
        for (ends in listOf(AskOutcome.Done, AskOutcome.CannotPlay, null)) {
            val answers = mapOf("before" to CompletableDeferred<AskOutcome?>(), "after" to CompletableDeferred())
            val chosen = mutableListOf<String>()
            val moves = DeviceMoves(word = { null }, send = { key, _ -> answers.getValue(key).await() }, here = { _, _ -> null }, choose = { chosen += it })
            backgroundScope.launch { moves.startElsewhere("before", "Laptop", row) { StartWish("item-1") } }
            runCurrent()
            moves.reset()
            backgroundScope.launch { moves.startElsewhere("after", "Cellar", row) { StartWish("item-1") } }
            runCurrent()

            answers.getValue("before").complete(ends)
            runCurrent()
            assertEquals(MovesState(starting = Starting("after", "Cellar", row)), moves.state.value, "$ends")
            assertEquals(emptyList(), chosen, "$ends")

            answers.getValue("after").complete(AskOutcome.Done)
            runCurrent()
            assertEquals(MovesState(), moves.state.value)
            assertEquals(listOf("after"), chosen)
        }
    }

    // ---- moving to this phone

    @Test
    fun thisPhonesRowStartsTheTitleHereAndEndsTheChoice() = app(tv(playingData(state = "paused", positionSec = 90)), tablet()) { app ->
        app.bar.choose(TV)
        runCurrent()
        app.bar.pick(app.means(null)!!)
        runCurrent()
        val (wish, onCast) = app.here.single()
        assertFalse(onCast)
        assertEquals(StartWish("item-1", null, 90, "a0", null, subtitleSaid = true, paused = true, session = "s-1", local = true), wish)
        assertNull(app.shown.chosen)
        assertNull(app.shown.notice)
        assertEquals(emptyList(), app.bodies)
    }

    @Test
    fun aMoveHereSaysThisPhonesReasonOrThatTheOtherDeviceDoesNotAnswer() = app(tv(playingData())) { app ->
        val own = { outcome: AskOutcome -> DeviceNotice(TV, "", outcome, thisDevice = true) }
        val said = mapOf(
            "cannot_play" to own(AskOutcome.CannotPlay),
            "title_not_found" to own(AskOutcome.CannotPlay),
            "too_many_streams" to own(AskOutcome.TooManyStreams),
            "not_now" to DeviceNotice(TV, "Living Room TV", AskOutcome.NoAnswer),
        )
        for ((reason, notice) in said) {
            app.hereAnswers = { DeviceAnswer.refused(reason) }
            app.bar.pick(app.means(null)!!)
            runCurrent()
            assertEquals(notice, app.shown.notice, reason)
        }
        // The person did something else before it was there.
        app.hereAnswers = { null }
        app.bar.pick(app.means(null)!!)
        runCurrent()
        assertNull(app.shown.notice)
    }

    @Test
    fun whileATitleComesHereNoOtherStartGoesOut() = app(tv(playingData()), tablet()) { app ->
        app.hereAnswers = {
            delay(10_000)
            DeviceAnswer.done("playing", 0)
        }
        val move = app.means(TABLET)!!
        app.bar.pick(app.means(null)!!)
        runCurrent()
        app.bar.pick(move)
        app.phone.pass(5_000)
        assertEquals(emptyList(), app.bodies)
        app.phone.pass(6_000)
        app.bar.pick(app.means(TABLET)!!)
        runCurrent()
        assertEquals(1, app.bodies.size)
    }

    // ---- while nothing plays

    @Test
    fun theChosenDeviceStandsReadyInTheBarUntilTheChoiceEnds() = app(tv(), tablet()) { app ->
        assertNull(app.shown.bar)
        app.bar.openList()
        app.bar.pick(app.means(TABLET)!!)
        runCurrent()
        assertEquals(TABLET, app.shown.bar?.key)
        assertNull(app.shown.bar?.playing)
        assertNull(app.shown.acts)
        assertFalse(app.shown.listOpen)
        assertEquals(emptyList(), app.bodies)
        assertNull(app.means(TABLET))

        // This phone's row ends it.
        app.bar.pick(app.means(null)!!)
        runCurrent()
        assertNull(app.shown.bar)
        assertEquals(emptyList(), app.here)

        // So does its leaving, for good.
        app.bar.choose(TV)
        runCurrent()
        app.phone.last.event("gone", """{"ref":"$TV"}""")
        runCurrent()
        assertNull(app.shown.bar)
        app.phone.last.device(tv())
        runCurrent()
        assertNull(app.shown.bar)
    }

    @Test
    fun aServerThatMovesNothingKeepsTheListAsItWas() = app(tv(playingData()), tablet()) { app ->
        app.moves.value = false
        runCurrent()
        assertNull(app.means(TABLET))
        assertNull(app.means(null))
        app.bar.choose(TABLET)
        runCurrent()
        assertEquals(TV, app.shown.bar?.key)
        assertFalse(app.bar.startsOnChosen(film, noTracks))
        app.phone.last.device(tv())
        runCurrent()
        assertNull(app.shown.bar)
    }

    // ---- from a title's page

    @Test
    fun aTitleStartsOnTheChosenDeviceWithThePagesPlaceAndThisPhonesTracks() = app(tv(), tablet()) { app ->
        assertFalse(app.bar.startsOnChosen(film, noTracks))
        app.bar.choose(TV)
        runCurrent()
        app.server.silentAsk()
        assertTrue(app.bar.startsOnChosen(film.copy(positionSec = 700), { ChosenTracks("a1", "s2", subtitleSaid = true) }))
        runCurrent()
        val body = app.bodies.single()
        for (said in listOf("\"itemId\":\"film-1\"", "\"positionSec\":700", "\"audio\":\"a1\"", "\"subtitle\":\"s2\"")) assertTrue(said in body, body)
        assertFalse("session" in body, body)
        assertEquals("film-1", app.bar.waiting.value?.itemId)
        assertEquals("Sintel", app.shown.bar?.playing?.title)
        // Pressed again it is still that device's, and asked once.
        assertTrue(app.bar.startsOnChosen(film, noTracks))
        runCurrent()
        assertEquals(1, app.bodies.size)
        app.phone.pass(21_000)
        assertNull(app.bar.waiting.value)
        assertEquals(AskOutcome.NoAnswer, app.shown.notice?.outcome)
        assertEquals(TV, app.shown.chosen)
    }

    @Test
    fun tracksThatCannotBeReadAreLeftToTheOtherDevice() = app(tv()) { app ->
        app.bar.choose(TV)
        runCurrent()
        app.bar.startsOnChosen(film, { error("no answer") })
        runCurrent()
        val body = app.bodies.single()
        for (unsaid in listOf("audio", "subtitle", "positionSec")) assertFalse(unsaid in body, body)
    }

    @Test
    fun theTitleThatIsThereAlreadyPlaysOnAndStartOverBeginsIt() = app(tv(playingData(itemId = "film-1", state = "paused"))) { app ->
        app.bar.choose(TV)
        runCurrent()
        assertTrue(app.bar.startsOnChosen(film, noTracks))
        runCurrent()
        assertTrue("\"do\":\"play\"" in app.bodies.single(), app.bodies.single())
        assertNull(app.bar.waiting.value)

        assertTrue(app.bar.startsOnChosen(film.copy(button = "start over", over = true, positionSec = 700), noTracks))
        runCurrent()
        assertTrue("\"do\":\"start\"" in app.bodies.last() && "\"positionSec\":0" in app.bodies.last(), app.bodies.last())
    }

    @Test
    fun anExtraOfTheTitleIsNotTheTitle() = app(tv(playingData(itemId = "film-1").replace("\"extraId\":null", "\"extraId\":\"extra-1\""))) { app ->
        app.bar.choose(TV)
        runCurrent()
        app.bar.startsOnChosen(film, noTracks)
        runCurrent()
        assertTrue("\"do\":\"start\"" in app.bodies.single())
    }

    @Test
    fun theLastChoiceCountsWhileTheTracksWereRead() = app(tv(), tablet()) { app ->
        val changes = listOf<() -> Unit>(
            { app.bar.choose(TABLET) },
            { app.bar.pick(app.means(null)!!) },
            { runCatching { app.phone.devices.want(DevicesWanted("ben", true)) } },
        )
        for ((i, change) in changes.withIndex()) {
            app.bar.choose(TV)
            runCurrent()
            val read = CompletableDeferred<ChosenTracks>()
            assertTrue(app.bar.startsOnChosen(film, { read.await() }))
            runCurrent()
            change()
            runCurrent()
            read.complete(ChosenTracks())
            runCurrent()
            assertEquals(emptyList(), app.bodies, "change $i")
            assertNull(app.bar.waiting.value, "change $i")
        }
    }

    @Test
    fun aDeviceThatCannotStartOrIsNotThereLeavesTheTitleHere() = app(tv(can = """["play"]"""), tablet()) { app ->
        app.bar.choose(TV)
        runCurrent()
        assertFalse(app.bar.startsOnChosen(film, noTracks))
        app.bar.choose(TABLET)
        app.phone.last.device(deviceData(ref = TABLET, name = "Kitchen tablet", connected = false, can = ALL))
        runCurrent()
        assertFalse(app.bar.startsOnChosen(film, noTracks))
        assertEquals(emptyList(), app.bodies)
    }

    @Test
    fun aPressBeforeTheListIsThereAgainIsNotStartedHereAtOnce() = app(tv()) { app ->
        app.bar.choose(TV)
        runCurrent()
        app.phone.put(away = true)
        app.phone.put(away = false)
        assertTrue(app.bar.startsOnChosen(film, noTracks))
    }

    /** The TV is chosen, and the app was put away and is back: the list is not
     *  there again yet. */
    private fun TestScope.backWithoutTheList(app: App) {
        app.bar.choose(TV)
        runCurrent()
        app.phone.put(away = true)
        app.phone.put(away = false)
    }

    @Test
    fun aPressWaitsForTheListTwoSecondsAtMost() = app(tv()) { app ->
        for (afterMs in listOf(0L, 1_900L, 2_100L)) {
            backWithoutTheList(app)
            var here = 0
            val before = app.server.asks.size
            assertTrue(app.bar.startsOnChosen(film, noTracks) { here++ }, "$afterMs")
            assertEquals(film, app.bar.waiting.value, "$afterMs")
            app.phone.pass(afterMs)
            app.phone.last.hello(tv())
            runCurrent()
            val there = if (afterMs < 2_000) 1 else 0
            assertEquals(there, app.server.asks.size - before, "$afterMs")
            assertEquals(1 - there, here, "$afterMs")
            assertNull(app.bar.waiting.value, "$afterMs")
        }
    }

    @Test
    fun withoutAListTheTitleStartsHereAtTwoSeconds() = app(tv()) { app ->
        backWithoutTheList(app)
        var here = 0
        app.bar.startsOnChosen(film, noTracks) { here++ }
        app.phone.pass(1_999)
        assertEquals(0, here)
        app.phone.pass(1)
        assertEquals(1, here)
        assertNull(app.bar.waiting.value)
    }

    @Test
    fun theListThatSaysNoStartsTheTitleHere() = app(tv()) { app ->
        val lists = listOf(
            emptyArray(),
            arrayOf(tablet()),
            arrayOf(tv(can = """["play"]""")),
            arrayOf(deviceData(connected = false, can = ALL)),
        )
        for ((i, list) in lists.withIndex()) {
            app.phone.last.device(tv())
            backWithoutTheList(app)
            // The choice is made of the list before.
            var here = 0
            assertTrue(app.bar.startsOnChosen(film, noTracks) { here++ }, "list $i")
            app.phone.last.hello(*list)
            runCurrent()
            assertEquals(1, here, "list $i")
            assertNull(app.bar.waiting.value, "list $i")
            app.phone.last.hello(tv())
            runCurrent()
        }
        assertEquals(emptyList(), app.bodies)
    }

    @Test
    fun afterTheConnectionWasLostThePressWaitsForTheListToo() = app(tv()) { app ->
        app.bar.choose(TV)
        runCurrent()
        app.phone.last.cut()
        app.phone.pass(11_000)
        assertNull(app.phone.seen.ref)
        var here = 0
        assertTrue(app.bar.startsOnChosen(film, noTracks) { here++ })
        app.phone.last.hello(tv())
        runCurrent()
        assertEquals(1, app.bodies.size)
        assertEquals(0, here)
    }

    @Test
    fun nothingStartsOnceTheWaitingWasEnded() = app(tv(), tablet()) { app ->
        val ends = listOf<Pair<String, () -> Unit>>(
            "back" to { app.bar.stopWaiting() },
            "another row" to { app.bar.choose(TABLET) },
            "the list" to { app.bar.openList() },
        )
        for ((name, end) in ends) {
            app.phone.last.hello(tv(), tablet())
            runCurrent()
            backWithoutTheList(app)
            var here = 0
            app.bar.startsOnChosen(film, noTracks) { here++ }
            app.phone.pass(500)
            end()
            assertNull(app.bar.waiting.value, name)
            app.phone.pass(5_000)
            app.phone.last.hello(tv(), tablet())
            runCurrent()
            assertEquals(0, here, name)
            assertEquals(emptyList(), app.bodies, name)
        }
    }

    @Test
    fun ofTwoPressesOnlyTheSecondCounts() = app(tv()) { app ->
        backWithoutTheList(app)
        var first = 0
        var second = 0
        app.bar.startsOnChosen(film, noTracks) { first++ }
        app.phone.pass(1_500)
        assertTrue(app.bar.startsOnChosen(film.copy(itemId = "film-2"), noTracks) { second++ })
        assertEquals("film-2", app.bar.waiting.value?.itemId)
        app.phone.pass(1_999)
        assertEquals(0 to 0, first to second)
        app.phone.pass(1)
        assertEquals(0 to 1, first to second)
    }

    @Test
    fun anotherAccountEndsTheWaiting() = app(tv()) { app ->
        backWithoutTheList(app)
        var here = 0
        app.bar.startsOnChosen(film, noTracks) { here++ }
        app.server.signedIn = "ben"
        app.phone.devices.want(DevicesWanted("ben", true))
        runCurrent()
        assertNull(app.bar.waiting.value)
        app.phone.last.hello(tv())
        app.phone.pass(5_000)
        assertEquals(0, here)
        assertEquals(emptyList(), app.bodies)
    }

    @Test
    fun aServerThatMovesNothingIsNotWaitedFor() = app(tv()) { app ->
        backWithoutTheList(app)
        app.moves.value = false
        runCurrent()
        assertFalse(app.bar.startsOnChosen(film, noTracks))
        assertNull(app.bar.waiting.value)
    }

    // ---- this phone's cast

    private fun cast(session: String? = "s-cast") = CastHere("Bedroom", session, "item-cast", "Big Buck Bunny", PlayState.Playing, 60_000, 600_000, BOOT, BOOT)

    @Test
    fun theTvThisPhoneIsConnectedToTakesATitleByThePhoneItself() = app(tablet(playingData())) { app ->
        app.idle.value = "Bedroom"
        runCurrent()
        app.bar.pick(app.means(CAST_ROW)!!)
        runCurrent()
        assertEquals(true, app.here.single().second)
        assertEquals("s-1", app.here.single().first.session)
        assertEquals(emptyList(), app.bodies)
        assertEquals(CAST_ROW, app.shown.chosen)
        // The TV loads it: its choice stays, though it isn't idle any more.
        app.cast.value = cast()
        app.idle.value = null
        runCurrent()
        assertEquals(CAST_ROW, app.shown.chosen)
        // A title's page casts as it ever did.
        assertFalse(app.bar.startsOnChosen(film, noTracks))
        // The connection ends, and the choice with it.
        app.cast.value = null
        runCurrent()
        assertNull(app.shown.chosen)
    }

    @Test
    fun whatThisPhoneCastsMovesToAnotherDeviceAndHere() = app(tablet()) { app ->
        app.plays.value = shownBy(cast())
        app.cast.value = cast()
        runCurrent()
        app.server.refuse("cannot_play")
        app.bar.pick(app.means(TABLET)!!)
        runCurrent()
        val body = app.bodies.single()
        assertTrue("\"itemId\":\"item-cast\"" in body && "\"session\":\"s-cast\"" in body, body)
        // The TV's tracks aren't read: no subtitle is not "none".
        assertFalse("subtitle" in body, body)

        app.bar.pick(app.means(null)!!)
        runCurrent()
        assertEquals("s-cast", app.here.single().first.session)
        assertFalse(app.here.single().second)
    }

    @Test
    fun aCastWithoutASessionStaysWhereItIs() = app(tablet()) { app ->
        app.plays.value = shownBy(cast(session = null))
        app.cast.value = cast(session = null)
        runCurrent()
        assertNull(app.means(TABLET))
        assertNull(app.means(null))
    }

    // ---- from this phone's player

    @Test
    fun thePlayersTitleGoesWithTheSessionThatIsReadyAtThePress() = app(tv(), tablet()) { app ->
        val playing = RowPlaying("film-1", "Sintel", PlayState.Loading, 30_000, 600_000, 0.0, BOOT, 0)
        val meant = rowMeans(app.shown.rows.first { it.key == TV }, app.shown.list(inPlayer = true), moves = true)!!
        val moved = backgroundScope.async {
            app.bar.moveFromPlayer(meant, playing) {
                delay(1_000)
                StartWish("film-1", positionSec = 30, session = "s-own")
            }
        }
        runCurrent()
        // "loading on" at once, the ask with the session.
        assertEquals("film-1", app.shown.starting?.playing?.itemId)
        assertEquals(emptyList(), app.bodies)
        app.phone.pass(1_000)
        assertTrue(moved.await())
        assertTrue("\"session\":\"s-own\"" in app.bodies.single())
        assertEquals(TV, app.shown.chosen)
    }

    @Test
    fun handedOverTheTvIsChosenBeforeItAnswers() = app(tv(), tablet()) { app ->
        app.server.silentAsk()
        val meant = rowMeans(app.shown.rows.first { it.key == TV }, app.shown.list(inPlayer = true), moves = true)!!
        val playing = RowPlaying("film-1", "Sintel", PlayState.Loading, 30_000, 600_000, 0.0, BOOT, 0)
        backgroundScope.async { app.bar.moveFromPlayer(meant, playing) { StartWish("film-1", session = "s-own") } }
        runCurrent()
        app.bar.handedOver("another")
        runCurrent()
        assertNull(app.shown.chosen)
        app.bar.handedOver("film-1")
        runCurrent()
        assertEquals(TV, app.shown.chosen)
    }

    @Test
    fun aPlayerWithoutASessionMovesNothingAndSaysSo() = app(tv()) { app ->
        val meant = rowMeans(app.shown.rows.first { it.key == TV }, app.shown.list(inPlayer = true), moves = true)!!
        val playing = RowPlaying("film-1", "Sintel", PlayState.Loading, null, null, 0.0, BOOT, 0)
        assertFalse(app.bar.moveFromPlayer(meant, playing) { null })
        runCurrent()
        assertEquals(AskOutcome.NoAnswer, app.shown.notice?.outcome)
        assertEquals(emptyList(), app.bodies)
        // What plays there since is no place for it.
        app.phone.last.device(tv(playingData()))
        runCurrent()
        assertFalse(app.bar.moveFromPlayer(meant, playing) { StartWish("film-1", session = "s-own") })
        assertEquals(emptyList(), app.bodies)
    }
}
