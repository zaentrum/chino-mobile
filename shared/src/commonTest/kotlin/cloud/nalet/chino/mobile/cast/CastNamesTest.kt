package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.play.Shown
import cloud.nalet.chino.mobile.ui.player.parseHlsMaster
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CastNamesTest {
    private val url = "https://media.example.com/api/v1/items/one/play/master.m3u8?stream=pass-1"

    /** As chino-stream writes a master: the renditions relative to it. */
    private val master = parseHlsMaster(
        "#EXTM3U\n" +
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"German\",LANGUAGE=\"de\",DEFAULT=YES,URI=\"a0/index.m3u8?stream=pass-1\"\n" +
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"English\",LANGUAGE=\"en\",URI=\"audio/1/index.m3u8\"\n" +
            "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"subs\",NAME=\"Deutsch\",LANGUAGE=\"de\",URI=\"s0/index.m3u8\"\n" +
            "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"subs\",NAME=\"Français\",LANGUAGE=\"fr\",URI=\"s1/index.m3u8\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=800000,AUDIO=\"aud\",SUBTITLES=\"subs\"\n" +
            "v0/index.m3u8\n",
    )

    private val video = TvTrack(1, TvTrackType.Video, null, null)
    private val german = TvTrack(2, TvTrackType.Audio, "de", "German")
    private val english = TvTrack(3, TvTrackType.Audio, "en", "English")
    private val germanText = TvTrack(4, TvTrackType.Text, "de", "Deutsch")
    private val french = TvTrack(5, TvTrackType.Text, "fr", "Français")
    private val italian = TvTrack(1000, TvTrackType.Text, "it", "Italiano", sidecarId = "sub-9")
    private val file = TvTrack(1001, TvTrackType.Text, "en", "English", sidecarId = "emb-4")
    private val parts = TvTrack(1002, TvTrackType.Text, "en", null, forced = true, sidecarId = "sub-parts")
    private val all = listOf(video, german, english, germanText, french, italian, file, parts)

    private fun seen(
        active: List<Long> = listOf(1, 2),
        tracks: List<TvTrack> = all,
        sidecars: List<SidecarSubtitle> = listOf(SidecarSubtitle(id = "sub-de", lang = "de", url = "u")),
    ) = CastTracksSeen(tracks, active, master, url, sidecars)

    @Test
    fun aRenditionIsTheFolderOfItsPlaylistBesideTheMaster() {
        assertEquals("a0", renditionFolder(url, "a0/index.m3u8?stream=x"))
        assertEquals("audio/1", renditionFolder(url, "./audio/1/index.m3u8"))
        assertEquals("a0", renditionFolder(url, "/api/v1/items/one/play/a0/index.m3u8"))
        assertEquals("a0", renditionFolder(url, "https://media.example.com/api/v1/items/one/play/a0/index.m3u8"))
        assertNull(renditionFolder(url, "/elsewhere/a0/index.m3u8"))
        assertNull(renditionFolder(url, "../a0/index.m3u8"))
        assertNull(renditionFolder(url, "index.m3u8"))
        assertNull(renditionFolder(url, null))
    }

    @Test
    fun theTvsTracksGoByTheNamesEveryPlayerKnows() {
        val seen = seen()
        assertEquals("a0", castTrackName(german, seen))
        assertEquals("audio/1", castTrackName(english, seen))
        // A rendition of a subtitle the server lists goes by its id, one only
        // the master has by its folder.
        assertEquals("sub-de", castTrackName(germanText, seen))
        assertEquals("s1", castTrackName(french, seen))
        assertEquals("sub-9", castTrackName(italian, seen))
        assertEquals("emb:4", castTrackName(file, seen))
        assertNull(castTrackName(video, seen))
    }

    @Test
    fun aTvThatNamesNoTrackIsReadByTheirPlaces() {
        val bare = seen(tracks = listOf(german.copy(name = null), english.copy(name = null)))
        assertEquals("audio/1", castTrackName(english.copy(name = null), bare))
        // Unless it lists fewer than the master has.
        assertNull(castTrackName(english.copy(name = null), seen(tracks = listOf(english.copy(name = null)))))
    }

    @Test
    fun withNoMasterReadOnlyTheSidecarsHaveNames() {
        val unread = CastTracksSeen(all, listOf(1, 2), null, null, emptyList())
        assertNull(castTrackName(german, unread))
        assertEquals("sub-9", castTrackName(italian, unread))
    }

    /** A master with German subtitles of [names], in that order, as the TV
     *  lists them, and the server's [listed]. */
    private fun germans(vararg names: String, listed: List<SidecarSubtitle>): CastTracksSeen {
        val renditions = names.mapIndexed { i, name ->
            "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"subs\",NAME=\"$name\",LANGUAGE=\"de\",URI=\"s$i/index.m3u8\"\n"
        }.joinToString("")
        val tracks = names.mapIndexed { i, name -> TvTrack(10L + i, TvTrackType.Text, "de", name) }
        val of = parseHlsMaster("#EXTM3U\n$renditions#EXT-X-STREAM-INF:BANDWIDTH=800000,SUBTITLES=\"subs\"\nv0/index.m3u8\n")
        return CastTracksSeen(tracks, emptyList(), of, url, listed)
    }

    private fun CastTracksSeen.named() = tracks.map { castTrackName(it, this) }

    private fun sidecar(id: String, label: String? = null, format: String? = null) =
        SidecarSubtitle(id = id, lang = "de", url = "u", label = label, format = format)

    @Test
    fun twoSubtitlesOfALanguageArePairedByTheirNamesNotTheirPlaces() {
        val seen = germans("Dialog", "Original", listed = listOf(sidecar("sub-o", "Original"), sidecar("sub-d", "Dialog")))
        assertEquals(listOf("sub-d", "sub-o"), seen.named())
        assertEquals(listOf(11L), castSubtitleIds(seen, "sub-o"))
    }

    @Test
    fun twoWhoseNamesDontTellThemApartGoByTheirFolders() {
        val bare = germans("German", "German (2)", listed = listOf(sidecar("sub-1"), sidecar("sub-2")))
        assertEquals(listOf("s0", "s1"), bare.named())
        assertNull(castSubtitleIds(bare, "sub-1"))
        assertEquals(listOf(11L), castSubtitleIds(bare, "s1"))
        // One label twice, and one that the master's numbering took apart.
        assertEquals(listOf("s0", "s1"), germans("Dialog", "Dialog (2)", listed = listOf(sidecar("sub-1", "Dialog"), sidecar("sub-2", "Dialog"))).named())
        assertEquals(listOf("s0", "s1"), germans("Dialog", "Dialog (2)", listed = listOf(sidecar("sub-1", "Dialog"), sidecar("sub-2"))).named())
    }

    @Test
    fun ofThreeOnlyThoseWhoseNamesPairThemGoByAnId() {
        val seen = germans("Dialog", "Original", "Kurz", listed = listOf(sidecar("sub-o", "Original"), sidecar("sub-d", "Dialog"), sidecar("sub-x", "Lang")))
        assertEquals(listOf("sub-d", "sub-o", "s2"), seen.named())
    }

    @Test
    fun aCommentaryFirstInTheFileIsNotTakenForTheDialogue() {
        val seen = germans("Kommentar", "German", listed = listOf(sidecar("sub-d"), sidecar("sub-k", "Kommentar")))
        assertEquals(listOf("sub-k", "s1"), seen.named())
    }

    @Test
    fun whereTheSidesDontCountTheSameOnlyANamePairs() {
        assertEquals(listOf("s0", "sub-o"), germans("Dialog", "Original", listed = listOf(sidecar("sub-o", "Original"))).named())
        assertEquals(listOf("s0"), germans("Dialog", listed = listOf(sidecar("sub-1"), sidecar("sub-2"))).named())
        assertEquals(listOf("sub-d"), germans("Dialog", listed = listOf(sidecar("sub-o", "Original"), sidecar("sub-d", "Dialog"))).named())
        // A picture subtitle is no rendition of the master.
        assertEquals(listOf("sub-1"), germans("German", listed = listOf(sidecar("sub-p", format = "pgs"), sidecar("sub-1"))).named())
    }

    @Test
    fun aSubtitleTheTvDoesNotNameIsNeverPairedByItsPlace() {
        val two = germans("Dialog", "Original", listed = listOf(sidecar("sub-o", "Original"), sidecar("sub-d", "Dialog")))
        val unnamed = CastTracksSeen(two.tracks.map { it.copy(name = null) }, two.active, two.master, two.masterUrl, two.sidecars)
        assertEquals(listOf(null, null), unnamed.named())
        assertNull(castSubtitleIds(unnamed, "sub-d"))
    }

    @Test
    fun beforeTheServersAreReadNoRenditionOfASubtitleIsNamed() {
        val unread = CastTracksSeen(all, listOf(1, 2), master, url, null)
        assertNull(castTrackName(germanText, unread))
        assertNull(castTrackName(french, unread))
        assertEquals("sub-9", castTrackName(italian, unread))
        assertEquals("a0", castTrackName(german, unread))
    }

    @Test
    fun anAudioAskedForTakesThePlaceOfTheOneOn() {
        assertEquals(listOf(1L, 1002, 3), castAudioIds(seen(active = listOf(1, 2, 1002)), "audio/1"))
        assertNull(castAudioIds(seen(), "a7"))
    }

    @Test
    fun aSubtitleAskedForIsTheOnlyOneOn() {
        val on = seen(active = listOf(1, 2, 1000))
        assertEquals(listOf(1L, 2, 4), castSubtitleIds(on, "sub-de"))
        assertEquals(listOf(1L, 2, 1001), castSubtitleIds(on, "emb:4"))
        assertEquals(listOf(1L, 2), castSubtitleIds(on, null))
        assertNull(castSubtitleIds(on, "sub-7"))
        // The foreign-language parts are in no list to ask from.
        assertNull(castSubtitleIds(on, "sub-parts"))
    }

    @Test
    fun aBeatSaysWhatTheTvPlays() {
        val shows = castShows(seen(active = listOf(1, 3, 1001)), loading = true, durationMs = 2_483_900, rate = 1.5, volume = 0.4, muted = false, part = Shown("intro"))
        assertEquals(true, shows.loading)
        assertEquals(2483, shows.durationSec)
        assertEquals(1.5, shows.rate)
        assertEquals("audio/1", shows.audio)
        assertEquals(Shown("emb:4"), shows.subtitle)
        assertEquals(40, shows.volume)
        assertEquals(false, shows.muted)
        assertEquals(Shown("intro"), shows.part)
    }

    @Test
    fun whatIsNotKnownIsNotSaidAndNoSubtitleIs() {
        // The parts on by themselves are no subtitle of the viewer's.
        assertEquals(Shown(null), castShows(seen(active = listOf(1, 2, 1002)), false, 0, null, null, null, null).subtitle)
        val unknown = castShows(seen(tracks = emptyList()), false, null, null, null, null, null)
        assertNull(unknown.subtitle)
        assertNull(unknown.audio)
        assertNull(unknown.durationSec)
        assertNull(unknown.volume)
    }
}
