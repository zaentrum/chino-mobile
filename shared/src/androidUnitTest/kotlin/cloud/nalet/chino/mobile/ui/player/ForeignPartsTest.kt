package cloud.nalet.chino.mobile.ui.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 12.C4 in the Android player: what of its text tracks the menu lists, what
 *  shows under "off", and what the control bar says is on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForeignPartsTest {
    private fun rows(vararg tracks: Triple<String, String, Int>, on: String? = null, mime: String = MimeTypes.TEXT_VTT) =
        withMenuLabels(
            collectSubtitleTracks(
                Tracks(
                    tracks.map { (id, lang, flags) ->
                        val format = Format.Builder().setId(id).setSampleMimeType(mime).setLanguage(lang).setSelectionFlags(flags).build()
                        Tracks.Group(TrackGroup(format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(id == on))
                    },
                ),
            ),
        )

    private fun track(id: String, lang: String, parts: Boolean = false) = Triple(id, lang, if (parts) C.SELECTION_FLAG_FORCED else 0)

    private val film = arrayOf(track("en", "en"), track("en-parts", "en", parts = true), track("de-parts", "de", parts = true))

    private fun menu(tracks: List<SubtitleTrack>) = subtitleMenuOf(tracks, "off", "orig", emptyList())

    private fun shows(session: SubtitleSession, audio: String?, tracks: List<SubtitleTrack> = rows(*film)) =
        subtitleKeyOn(session, tracks, menu(tracks), audio)

    @Test
    fun thePartsAreNoRowAndShowUnderOff_12_C4() {
        val menu = menu(rows(*film))
        assertEquals(listOf("en"), (menu.top + menu.more).map { it.key })
        assertEquals("English", (menu.top + menu.more).single().label)
        val session = SubtitleSession()
        assertEquals("en-parts", shows(session, "eng"))
        assertEquals("de-parts", shows(session, "ger"))
        assertEquals("", shows(session, "fre"))
        session.viewerPicks("en")
        assertEquals("en", shows(session, "ger"))
    }

    @Test
    fun theControlBarSaysAndAccentsAListedSubtitleOnly_12_C4() {
        assertNull(listedSubtitleOn(rows(*film, on = "en-parts")))
        assertEquals("English", listedSubtitleOn(rows(*film, on = "en")))
    }

    @Test
    fun theSelectedAudioTellsTheLanguageEvenWhereItHasNone_12_C4() {
        fun audio(lang: String?, selected: Boolean) = AudioTrack(
            id = "a", label = "a", detail = null, language = lang, name = null, selected = selected,
            playable = true, group = Tracks.Group(TrackGroup(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).build()), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(selected)), trackIndex = 0,
        )
        assertEquals("de", playingAudioLanguage(listOf(audio("de", true)), "en"))
        // Tagged with no language: not the one it would have started with.
        assertNull(playingAudioLanguage(listOf(audio(null, true)), "en"))
        assertEquals("en", playingAudioLanguage(emptyList(), "en"))
    }
}
