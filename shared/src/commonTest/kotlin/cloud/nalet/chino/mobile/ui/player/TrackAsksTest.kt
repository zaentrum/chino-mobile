package cloud.nalet.chino.mobile.ui.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TrackAsksTest {
    private class Track(val name: String, val rendition: String?, val surround: String? = null)

    private val tracks = listOf(
        Track("German", "a0", surround = "a1"),
        Track("English", "a2", surround = "a3"),
        Track("Unnamed", null),
    )

    private fun asked(track: String, of: List<Track> = tracks) =
        askedAudio(of, track, rendition = { it.rendition }, surround = { it.surround })?.name

    @Test
    fun aTrackIsFoundByItsOwnFolderAndByItsCompanions() {
        assertEquals("German", asked("a0"))
        assertEquals("German", asked("a1"))
        assertEquals("English", asked("a2"))
        assertEquals("English", asked("a3"))
        assertNull(asked("a4"))
    }

    @Test
    fun itsOwnFolderGoesBeforeAnothersCompanion() {
        val twins = listOf(Track("Stereo of 5.1", "a0", surround = "a1"), Track("5.1 itself", "a1"))
        assertEquals("5.1 itself", asked("a1", of = twins))
    }

    @Test
    fun aSidecarIsNamedByTheServersIdAndAFilesStreamByItsNumber() {
        assertEquals("sub-1", sidecarSubtitleName("sub-1"))
        assertEquals("emb:4", sidecarSubtitleName("emb-4"))
    }
}
