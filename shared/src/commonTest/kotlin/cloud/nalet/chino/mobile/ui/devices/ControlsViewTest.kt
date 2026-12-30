package cloud.nalet.chino.mobile.ui.devices

import cloud.nalet.chino.mobile.data.devices.Answered
import cloud.nalet.chino.mobile.data.devices.Control
import cloud.nalet.chino.mobile.data.devices.ControlsOf
import cloud.nalet.chino.mobile.data.devices.DevicePlaying
import cloud.nalet.chino.mobile.data.devices.KnownDevice
import cloud.nalet.chino.mobile.data.devices.Pending
import cloud.nalet.chino.mobile.data.devices.ToldDevice
import cloud.nalet.chino.mobile.data.devices.placeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val AT = 1_000_000L

private val EVERYTHING = listOf(
    "play", "pause", "seek", "back", "forward", "skip", "next", "previous", "audio", "subtitles", "volume", "stop",
)

/** What the full controls draw and ask of what a device says. */
class ControlsViewTest {
    private val playing = DevicePlaying(
        session = "s-1", itemId = "item-1", title = "Pioneer One", code = "S01E03", state = "playing",
        positionSec = 100, ageMs = 2_000, durationSec = 600, rate = 1.0, volume = 40, muted = false,
    )

    private fun device(playing: DevicePlaying? = this.playing, can: List<String> = EVERYTHING, connected: Boolean = true) =
        KnownDevice(ToldDevice("d_tv", "Living Room TV", "tv", connected, can, playing), heardAtMs = AT, word = 1)

    private fun of(
        device: KnownDevice? = device(),
        answered: Answered? = null,
        pending: Pending? = null,
        unreachableAtMs: Long? = null,
        told: Boolean = true,
    ) = ControlsOf("d_tv", device, told, unreachableAtMs, answered, pending, null)

    private fun view(of: ControlsOf = of(), title: RemoteTitle = RemoteTitle(), now: Long = AT) = controlsView(of, title, now)

    @Test
    fun thePlaceIsCountedOnBetweenTwoWordsWhileItPlays() {
        assertEquals(102.0, view().positionSec)
        assertEquals(112.0, view(now = AT + 10_000).positionSec)
        assertEquals(100.0, view(of(device(playing.copy(state = "paused"))), now = AT + 10_000).positionSec)
        assertEquals(117.0, view(of(device(playing.copy(rate = 1.5))), now = AT + 9_333).positionSec!!, 1.5)
        // Never past its end.
        assertEquals(600.0, view(now = AT + 3_600_000).positionSec)
    }

    @Test
    fun withoutAConnectionThePlaceStandsWhereItWas() {
        assertEquals(102.0, view(of(device(connected = false)), now = AT + 30_000).positionSec)
        assertEquals(107.0, view(of(unreachableAtMs = AT + 5_000, told = false), now = AT + 30_000).positionSec)
    }

    @Test
    fun anAnswerCountsFromWhenItCame() {
        val answered = Answered(word = 1, state = "playing", positionSec = 200.0, positionAtMs = AT + 4_000)
        assertEquals(201.0, placeOf(device(), answered, AT + 5_000))
    }

    @Test
    fun aPlaceAskedForIsHeldForItsTitleAndForThreeSecondsAtMost() {
        val pending = Pending(setOf(Control.Seek), seekSec = 300, seekTitle = "item-1", seekAtMs = AT)
        assertEquals(300.0, view(of(pending = pending), now = AT + 2_999).positionSec)
        assertEquals(105.0, view(of(pending = pending), now = AT + 3_000).positionSec)
        assertEquals(102.0, view(of(pending = pending.copy(seekTitle = "item-0"))).positionSec)
    }

    @Test
    fun aDragAsksWhereItEndsAndNothingWhereItEndsWhereItBegan() {
        val view = view()
        assertEquals(300, view.seek(300, 102)?.positionSec)
        assertEquals("item-1", view.seek(300, 102)?.title)
        assertEquals(600, view.seek(900, 102)?.positionSec)
        assertEquals(0, view.seek(-5, 102)?.positionSec)
        assertNull(view.seek(102, 102))
        assertNull(view(of(device(can = EVERYTHING - "seek"))).seek(300, 102))
        // A title of no told length: no bar, no seek.
        val endless = view(of(device(playing.copy(durationSec = null))))
        assertNull(endless.durationSec)
        assertNull(endless.seek(300, 102))
    }

    @Test
    fun whilePausedTheButtonSaysPlayAndAsksIt() {
        val paused = view(of(device(playing.copy(state = "paused"))))
        assertTrue(paused.paused)
        assertEquals("play", paused.toggle().does)
        assertEquals("pause", view().toggle().does)
        assertEquals("loading on Living Room TV", view(of(device(playing.copy(state = "loading")))).where)
    }

    @Test
    fun aLevelAboveTheDevicesBringsTheSoundBackAndOneBelowAsksNothing() {
        val muted = view(of(device(playing.copy(muted = true))))
        assertTrue(muted.muted)
        assertEquals(50, muted.levelTo(50)?.level)
        assertNull(muted.levelTo(30))
        assertNull(muted.levelTo(40))
        assertEquals(30, view().levelTo(30)?.level)
        assertNull(view().levelTo(40))
        assertEquals(100, view().levelTo(140)?.level)
        assertEquals(false, muted.mute().muted)
        assertEquals(true, view().mute().muted)
    }

    @Test
    fun theVolumeIsThereWhereItCanAndSaidItsLevel() {
        assertTrue(view().volume)
        assertFalse(view(of(device(playing.copy(volume = null)))).volume)
        assertFalse(view(of(device(can = EVERYTHING - "volume"))).volume)
        // What is asked shows before the answer.
        assertEquals(70, view(of(pending = Pending(setOf(Control.Volume), level = 70))).level)
        assertTrue(view(of(pending = Pending(setOf(Control.Mute), muted = true))).muted)
    }

    @Test
    fun aSkipIsThereWhileItSaysThatPartPlays() {
        for (part in listOf("intro", "recap")) {
            val view = view(of(device(playing.copy(part = part))))
            assertEquals(part, view.skip)
            assertEquals(part, view.skipAsk()?.part)
        }
        assertNull(view(of(device(playing.copy(part = "credits")))).skip)
        assertNull(view().skipAsk())
        assertNull(view(of(device(playing.copy(part = "intro"), can = EVERYTHING - "skip"))).skip)
    }

    @Test
    fun previousAndNextAreThereOnlyForAnEpisodeThatHasOne() {
        assertFalse(view().previous)
        assertFalse(view().next)
        val first = view(title = RemoteTitle(hasNext = true))
        assertFalse(first.previous)
        assertTrue(first.next)
        val last = view(title = RemoteTitle(hasPrevious = true))
        assertTrue(last.previous)
        assertFalse(last.next)
        assertFalse(view(of(device(can = EVERYTHING - "next")), RemoteTitle(hasNext = true)).next)
    }

    @Test
    fun anEpisodeIsSaidByItsCodeAndNameAndAFilmByNeither() {
        assertEquals("S01E03", view().episode)
        assertEquals("S01E03 · Alone in the Night", view(title = RemoteTitle(episodeName = "Alone in the Night")).episode)
        assertNull(view(of(device(playing.copy(code = null)))).episode)
        assertNull(view(of(device(playing.copy(title = null)))).episode)
    }

    @Test
    fun nothingOfADeviceThatIsNotToldIsDrawn() {
        val blank = view(of(device = null, told = false))
        assertTrue(blank.blank)
        assertNull(blank.heading)
        assertNull(blank.positionSec)
        assertFalse(blank.canToggle)
        assertTrue(blank.devicesOff)
    }
}
