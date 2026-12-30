package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.api.SurroundRendition
import cloud.nalet.chino.mobile.data.api.TrackInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The audio menu's words for a track, and which /play/info track a player's
 *  rendition plays. */
class AudioTracksTest {
    @Test
    fun codecsByTheNameAViewerKnowsWhicheverSpellingTheyCameIn() {
        assertEquals(listOf("AAC", "AAC", "AAC"), listOf("mp4a", "mp4a.40.2", "aac").map { audioCodecName(it) })
        assertEquals(listOf("E-AC-3", "E-AC-3", "AC-3", "AC-3"), listOf("ec-3", "eac3", "ac-3", "ac3").map { audioCodecName(it) })
        assertEquals(listOf("MP3", "MP3", "Opus", "FLAC"), listOf("mp3", "mp4a.40.34", "opus", "flac").map { audioCodecName(it) })
        assertNull(audioCodecName(null))
        assertNull(audioCodecName(" "))
    }

    @Test
    fun theDetailIsTheCodecThenTheChannels() {
        assertEquals("E-AC-3 · 5.1", audioDetail("ec-3", 6))
        assertEquals("AAC · Stereo", audioDetail("mp4a.40.2", 2))
        assertEquals("Mono", audioDetail(null, 1))
        assertEquals("AAC", audioDetail("aac", 0))
        assertEquals("7.1", audioDetail(null, 8))
        assertEquals("3ch", audioDetail(null, 3))
        assertNull(audioDetail(null, null))
    }

    @Test
    fun aNativePlayersTrackSaysWhatPlaysItInEitherGroup() {
        val track = TrackInfo(
            index = 0, codec = "mp4a", language = "eng", name = "English", channels = 2,
            surround = SurroundRendition(group = "audio-surround", rendition = "a1", codec = "ec-3", channels = 6),
        )
        assertEquals("AAC · Stereo or E-AC-3 · 5.1", audioDetail(track))
        assertEquals("AAC · Stereo", audioDetail(track.copy(surround = null)))
        assertNull(audioDetail(TrackInfo()))
    }

    /** /play/info of a client served the 5.1 companions: the demo's Sintel. */
    private val union = listOf(
        TrackInfo(index = 0, codec = "ec-3", language = "eng", name = "English 5.1", title = "English 5.1", default = true, channels = 6, group = "audio-surround", rendition = "a1"),
        TrackInfo(index = 1, codec = "mp4a.40.2", language = "eng", name = "English", title = "English", channels = 2, group = "audio-surround", rendition = "a0"),
    )

    private fun byName(name: String?): (TrackInfo) -> Boolean = { it.displayName == name }

    @Test
    fun aRenditionPlaysTheTrackOfItsName() {
        // In whichever order the player lists them.
        assertEquals("a0", audioTrackFor(union, place = 0, count = 2, language = "en", named = byName("English"))?.rendition)
        assertEquals("a1", audioTrackFor(union, place = 1, count = 2, language = "en", named = byName("English 5.1"))?.rendition)
    }

    @Test
    fun aServerThatNamesThemOtherwiseByPlaceThenByLanguage() {
        val old = listOf(
            TrackInfo(index = 1, codec = "aac", language = "eng", title = "Main"),
            TrackInfo(index = 2, codec = "ac3", language = "ger", title = "Deutsch"),
        )
        // As many tracks as renditions: the one in its place.
        assertEquals(2, audioTrackFor(old, place = 1, count = 2, language = "de", named = byName("audio_ger"))?.index)
        // Counts that differ: the first in its language, else none.
        assertEquals(2, audioTrackFor(old, place = 0, count = 1, language = "de", named = byName("audio_ger"))?.index)
        assertNull(audioTrackFor(old, place = 0, count = 1, language = "fr", named = byName("audio_fre")))
        assertNull(audioTrackFor(emptyList(), place = 0, count = 1, language = "en", named = byName("English")))
    }

    private fun track(rendition: String, language: String?, name: String?) =
        TrackInfo(language = language, name = name, rendition = rendition)

    private fun certain(tracks: List<TrackInfo>, vararg renditions: Pair<String?, String>) =
        certainAudioTracks(tracks, renditions.map { it.first }, renditions.map { it.second }).map { it?.rendition }

    @Test
    fun oneTrackOfALanguageOnBothSidesIsCertain() {
        val tracks = listOf(track("a0", "eng", "Main"), track("a1", "ger", "Deutsch"))
        // Named otherwise by the player, and listed the other way round.
        assertEquals(listOf("a1", "a0"), certain(tracks, "de" to "audio_ger", "en" to "audio_eng"))
        assertEquals(listOf("a0"), certain(listOf(track("a0", null, "Main")), null to "audio"))
    }

    @Test
    fun asManyOfALanguageOnBothSidesByTheirPlace() {
        val tracks = listOf(track("a0", "eng", "Main"), track("a1", "ger", "Deutsch"), track("a2", "eng", "Second"))
        assertEquals(listOf("a1", "a0", "a2"), certain(tracks, "de" to "x", "en" to "y", "en" to "z"))
    }

    @Test
    fun countsThatDifferInALanguageNameNoneOfIt() {
        val tracks = listOf(track("a0", "eng", "Main"), track("a1", "eng", "Second"), track("a2", "ger", "Deutsch"))
        // One English rendition for two tracks: neither is certain, German is.
        assertEquals(listOf(null, "a2"), certain(tracks, "en" to "x", "de" to "y"))
        assertEquals(listOf(null, null), certain(tracks, "fr" to "x", "de" to "y", "de" to "z").take(2))
    }

    @Test
    fun aNameThatIsAnotherTracksUnsettlesThePlace() {
        val tracks = listOf(track("a0", "eng", "English"), track("a1", "eng", "Commentary"))
        assertEquals(listOf("a0", "a1"), certain(tracks, "en" to "English", "en" to "Commentary"))
        // The player lists them the other way round: no name rather than the wrong one.
        assertEquals(listOf(null, null), certain(tracks, "en" to "Commentary", "en" to "English"))
    }

    @Test
    fun aTracksNameIsItsNameElseItsTitle() {
        assertEquals("English 5.1", union[0].displayName)
        assertEquals("Main", TrackInfo(title = " Main ").displayName)
        assertNull(TrackInfo(name = " ", title = "").displayName)
    }
}
