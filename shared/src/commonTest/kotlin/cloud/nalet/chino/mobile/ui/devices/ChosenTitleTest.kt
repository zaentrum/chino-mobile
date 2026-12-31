package cloud.nalet.chino.mobile.ui.devices

import cloud.nalet.chino.mobile.data.api.Episode
import cloud.nalet.chino.mobile.data.api.PlayInfo
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.devices.AskOutcome
import cloud.nalet.chino.mobile.data.devices.ChosenTracks
import cloud.nalet.chino.mobile.data.devices.DeviceNotice
import cloud.nalet.chino.mobile.data.devices.StartWish
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.play.Shown
import cloud.nalet.chino.mobile.ui.player.LeavingTitle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What goes with a title that is started on, or moved to, another device, and
 *  what is said where nothing came of it. */
class ChosenTitleTest {
    private val info = PlayInfo(
        mode = "packaged",
        audioTracks = listOf(TrackInfo(rendition = "a0", language = "eng", default = true), TrackInfo(rendition = "a1", language = "deu")),
    )
    private val english = SidecarSubtitle(id = "sub-1", lang = "eng", url = "/x.vtt")

    @Test
    fun theTracksAreTheOnesThisPhoneWouldTake() {
        assertEquals(ChosenTracks("a1", null, subtitleSaid = true), chosenTracks(info, listOf(english), "de", null))
        assertEquals(ChosenTracks("a1", "sub-1", subtitleSaid = true), chosenTracks(info, listOf(english), "de", "en"))
    }

    @Test
    fun whatCouldNotBeReadIsNotSaid() {
        assertEquals(ChosenTracks(), chosenTracks(null, listOf(english), "de", "en"))
        assertEquals(ChosenTracks("a1"), chosenTracks(info, null, "de", "en"))
        // A track no other device can name.
        val unnamed = info.copy(audioTracks = listOf(TrackInfo(language = "eng"), TrackInfo(rendition = "not a name", language = "deu")))
        assertNull(chosenTracks(unnamed, emptyList(), "de", null).audio)
    }

    @Test
    fun anEpisodeIsSaidByItsShowAndCode() {
        val show = Item(id = "show", title = "Pioneer One", kind = "series")
        val episodes = listOf(Episode(id = "e3", title = "Alone in the Night", seasonNumber = 1, episodeNumber = 3))
        val press = pagePress(show, episodes, "episode", "e3", over = false, resumeSec = 0)
        assertEquals("Pioneer One — S01E03", press.title)
        assertEquals("Pioneer One", press.show)
        // No place on the page: the title's own saved one, there.
        assertNull(press.positionSec)
        assertEquals("Pioneer One", pagePress(show, episodes, "play", "show", over = false, resumeSec = 90).title)
        assertEquals(90, pagePress(show, episodes, "play", "show", over = false, resumeSec = 90).positionSec)
    }

    private val leaving = LeavingTitle("e3", null, "Pioneer One — S01E03 · Alone in the Night", 65_900, 600_000, paused = true, audio = "a1", subtitle = Shown(null))

    @Test
    fun aPlayersTitleGoesAsItStands() {
        assertEquals(StartWish("e3", null, 65, "a1", null, subtitleSaid = true, paused = true, session = "s1"), leaving.wish("s1"))
        val extra = leaving.copy(extraId = "x1", audio = null, subtitle = null).wish("s1")
        assertEquals("x1", extra.extraId)
        assertEquals(false, extra.subtitleSaid)
    }

    @Test
    fun aPlayersTitleIsWrittenAsTheBarWritesOne() {
        val row = leaving.row(nowMs = 5)
        assertEquals("Pioneer One — S01E03", row.title)
        assertEquals("Pioneer One", row.show)
        assertEquals("Sintel", leaving.copy(title = "Sintel").row(5).title)
    }

    @Test
    fun everyEndHasItsSentence() {
        fun said(outcome: AskOutcome, here: Boolean = false, tablet: Boolean = false) = noticeSentence(DeviceNotice("k", "Laptop", outcome, here), tablet)
        assertEquals("Laptop can't play this title.", said(AskOutcome.CannotPlay))
        assertEquals("Laptop needs a click first.", said(AskOutcome.NeedsClick))
        assertEquals("Laptop doesn't answer.", said(AskOutcome.NoAnswer))
        assertEquals("This account already plays on as many devices as it may.", said(AskOutcome.TooManyStreams))
        assertEquals("This phone can't play this title.", said(AskOutcome.CannotPlay, here = true))
        assertEquals("This tablet can't play this title.", said(AskOutcome.CannotPlay, here = true, tablet = true))
    }
}
