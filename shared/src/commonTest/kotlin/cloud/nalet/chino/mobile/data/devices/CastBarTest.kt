@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.cast.TvTrack
import cloud.nalet.chino.mobile.cast.TvTrackType
import cloud.nalet.chino.mobile.ui.devices.ControlsView
import cloud.nalet.chino.mobile.ui.devices.MenuLanguages
import cloud.nalet.chino.mobile.ui.devices.RemoteTitle
import cloud.nalet.chino.mobile.ui.devices.STOP_CASTING
import cloud.nalet.chino.mobile.ui.devices.controlsView
import cloud.nalet.chino.mobile.ui.devices.ofCast
import cloud.nalet.chino.mobile.ui.devices.remoteMenu
import cloud.nalet.chino.mobile.ui.devices.stopAsk
import cloud.nalet.chino.mobile.ui.devices.toggle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * This phone's own cast in the bar and in the full controls (the
 * specification, chino, 14.9; change 14.C21), over a stand-in of its TV: what
 * is asked goes to the TV and never to the server, what shows is the TV's
 * word, and the controls wait for a cast that is found again.
 */
class CastBarTest {
    private class App(
        val phone: Phone,
        val server: StandInServer,
        val bar: DeviceBar,
        val here: MutableStateFlow<CastHere?>,
        val plays: MutableStateFlow<CastPlays?>,
        val tv: StandInTv,
        private val test: TestScope,
    ) {
        val shown: DeviceBarState get() = bar.state.value
        val controls: ControlsOf? get() = bar.controls.value

        /** The platform says what it casts, to the bar and to its controls. */
        fun says(cast: CastHere?, plays: CastPlays? = cast?.let { shownBy(it) }) {
            this.plays.value = plays
            here.value = cast
            test.runCurrent()
        }

        fun view(title: RemoteTitle = RemoteTitle()): ControlsView =
            checkNotNull(controls) { "the controls are closed" }.let { controlsView(it, title, BOOT + test.testScheduler.currentTime) }

        fun pass(ms: Long) = phone.pass(ms)
    }

    private fun app(connected: Boolean = true, block: suspend TestScope.(App) -> Unit) = runTest {
        val server = StandInServer(this)
        val phone = Phone(this, server)
        val here = MutableStateFlow<CastHere?>(null)
        val plays = MutableStateFlow<CastPlays?>(null)
        val tv = StandInTv()
        val bar = DeviceBar(
            phone.devices,
            here,
            plays,
            { askOwnCast(tv, it, BOOT + testScheduler.currentTime) },
            backgroundScope,
            now = { BOOT + testScheduler.currentTime },
        )
        val app = App(phone, server, bar, here, plays, tv, this)
        if (connected) phone.open()
        runCurrent()
        block(app)
    }

    private fun casting(state: PlayState = PlayState.Playing, positionMs: Long = 60_000) =
        CastHere("Bedroom", "s-cast", "item-cast", "Big Buck Bunny", state, positionMs, 600_000, BOOT, BOOT)

    @Test
    fun theBarsButtonAsksTheTvAndNotTheServer() = app { app ->
        app.tv.says = null
        app.says(casting())
        app.bar.press(app.shown.bar!!)
        app.bar.press(app.shown.bar!!)
        runCurrent()
        assertTrue(app.shown.pressing)
        assertEquals(listOf("pause"), app.tv.does)
        // Three seconds, by the clock the ask carries.
        assertEquals(BOOT + testScheduler.currentTime + 3_000, app.tv.asked.single().endsAtMs)
        app.pass(2_999)
        assertNull(app.shown.notice)
        app.pass(1)
        assertEquals(DeviceNotice(CAST_ROW, "Bedroom", AskOutcome.NoAnswer), app.shown.notice)
        assertTrue(app.server.asks.isEmpty())
        app.pass(30_000)
        assertEquals(1, app.tv.asked.size)
    }

    @Test
    fun aTvThatSaysNoSaysNothingToThePerson() = app { app ->
        app.tv.says = DeviceAnswer.notNow
        app.says(casting())
        app.bar.press(app.shown.bar!!)
        runCurrent()
        assertNull(app.shown.notice)
        assertTrue(!app.shown.pressing)
    }

    @Test
    fun theControlsOpenOverTheCastAndWorkItWithoutAServer() = app(connected = false) { app ->
        app.says(casting())
        app.bar.openControls(CAST_ROW)
        runCurrent()
        assertEquals(CAST_ROW, app.controls?.key)
        assertNull(app.controls?.unreachableAtMs)
        assertEquals("playing on Bedroom", app.view().where)
        assertEquals(STOP_CASTING, app.view().stopWord)

        app.tv.says = DeviceAnswer.done("paused", 61)
        app.bar.ask(app.view().toggle())
        runCurrent()
        assertEquals("paused on Bedroom", app.view().where)
        assertEquals(61.0, app.view().positionSec)
        // The TV's next word counts, not the answer.
        app.says(casting(positionMs = 70_000), shownBy(casting(positionMs = 70_000), word = 2))
        assertEquals("playing on Bedroom", app.view().where)

        app.tv.says = DeviceAnswer.done()
        app.bar.ask(app.view().stopAsk())
        runCurrent()
        assertEquals(listOf("pause", "stop"), app.tv.does)
        assertTrue(app.server.asks.isEmpty())
    }

    @Test
    fun anEpisodeIsSaidAsAnotherDevicesIs() = app { app ->
        val here = casting().copy(title = "Pioneer One — S01E03", show = "Pioneer One")
        app.says(here, shownBy(here, title = "Pioneer One · S01E03"))
        app.bar.openControls(CAST_ROW)
        runCurrent()
        val playing = checkNotNull(app.controls?.device?.told?.playing)
        assertEquals("Pioneer One" to "S01E03", playing.title to playing.code)
    }

    @Test
    fun mediaWithoutTheTagCanBePlayedPausedAndStopped() = app { app ->
        val tracks = listOf(TvTrack(2, TvTrackType.Audio, "en", "English"), TvTrack(5, TvTrackType.Text, "en", "English"))
        app.says(casting(), shownBy(casting(), tracks = tracks, tagged = false))
        app.bar.openControls(CAST_ROW)
        runCurrent()
        val view = app.view()
        assertTrue(view.stop && view.canToggle)
        assertEquals(STOP_CASTING, view.stopWord)
        assertEquals(List(7) { false }, listOf(view.seeks, view.back, view.forward, view.previous, view.next, view.tracks, view.volume))
    }

    @Test
    fun theControlsGoWithTheCastAndDoNotComeBackWithIt() = app { app ->
        app.says(casting())
        app.bar.openControls(CAST_ROW)
        runCurrent()
        assertNotNull(app.controls)
        app.says(null)
        assertNull(app.controls)
        app.says(casting())
        assertNull(app.controls)
    }

    @Test
    fun askedForFromOutsideTheyOpenAtOnceOrAsTheCastIsFound() = app { app ->
        app.bar.openCastControls()
        runCurrent()
        assertNull(app.controls)
        app.pass(CAST_FOUND_MS - 1)
        app.says(casting())
        assertEquals(CAST_ROW, app.controls?.key)

        app.bar.closeControls()
        runCurrent()
        // The cast is there: at once, and nothing waits after they are closed.
        app.bar.openCastControls()
        runCurrent()
        assertEquals(CAST_ROW, app.controls?.key)
        app.bar.closeControls()
        app.says(casting(positionMs = 61_000))
        assertNull(app.controls)
    }

    @Test
    fun theyDoNotOpenWhereNoCastIsFoundInTenSeconds() = app { app ->
        app.bar.openCastControls()
        app.pass(10_000)
        app.says(casting())
        assertNull(app.controls)
    }

    @Test
    fun askedForAgainTheyWaitTenSecondsAnew() = app { app ->
        app.bar.openCastControls()
        app.pass(8_000)
        app.bar.openCastControls()
        app.pass(8_000)
        app.says(casting())
        assertEquals(CAST_ROW, app.controls?.key)
    }

    @Test
    fun anotherAccountIsNotWaitedForNorShown() = app { app ->
        app.bar.openCastControls()
        app.server.signedIn = "ben"
        app.phone.devices.want(DevicesWanted("ben", true))
        runCurrent()
        app.says(casting())
        assertNull(app.controls)

        app.bar.openControls(CAST_ROW)
        runCurrent()
        app.server.signedIn = "anna"
        app.phone.devices.want(DevicesWanted("anna", true))
        runCurrent()
        assertNull(app.controls)
    }

    @Test
    fun theTracksAreTheTvsNamedAsTheAppNamesThemAndAskedByItsNumbers() = app { app ->
        val tracks = listOf(
            TvTrack(1, TvTrackType.Video, null, null),
            TvTrack(2, TvTrackType.Audio, "en", "English"),
            TvTrack(3, TvTrackType.Audio, "de", "German"),
            TvTrack(5, TvTrackType.Text, "en", "English"),
            // The same again, as a server names a second rendition.
            TvTrack(6, TvTrackType.Text, "en", "English (2)"),
            TvTrack(7, TvTrackType.Text, "en", "English", forced = true),
            TvTrack(8, TvTrackType.Text, "en", "English SDH", sdh = true),
            // Foreign-language parts alone: a language that has no subtitle.
            TvTrack(9, TvTrackType.Text, "fr", "French", forced = true),
        )
        val cast = shownBy(casting(), tracks = tracks, active = listOf(2, 6))
        app.says(casting(), cast)
        app.bar.openControls(CAST_ROW)
        runCurrent()
        val view = app.view()
        assertEquals("tv:2", view.audio)
        assertEquals("tv:6", view.subtitle)
        assertTrue("audio" in cast.device.told.can && "subtitles" in cast.device.told.can)

        val title = RemoteTitle().ofCast(cast, MenuLanguages(null, null, emptyList(), "en"))
        assertEquals(listOf("tv:2" to "English", "tv:3" to "German"), title.audio.map { it.name to it.label })
        val menu = remoteMenu(title, view.subtitle)
        // Named as the players name them, never numbered, the one on of two
        // that read the same, and no row of the foreign-language parts.
        assertEquals(
            setOf("tv:6" to "English", "tv:8" to "English · for deaf and hard of hearing"),
            (menu.top + menu.more).map { it.name to it.label }.toSet(),
        )
    }

    @Test
    fun oneAudioAndNoSubtitleIsNoMenu() = app { app ->
        val cast = shownBy(casting(), tracks = listOf(TvTrack(2, TvTrackType.Audio, "en", "English")), active = listOf(2))
        val title = RemoteTitle().ofCast(cast, MenuLanguages(null, null, emptyList(), "en"))
        assertTrue(!title.hasTracks)
    }
}
