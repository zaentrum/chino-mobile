package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.api.TrackInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The captions menu the iOS player shows: chino-api's sidecars, then the
 *  embedded text streams, named by language, picture formats listed but not
 *  selectable, and the one that comes on by itself. */
class SubtitleChoicesTest {
    private val apiBase = "https://media.example.org/api/"

    private val sidecars = listOf(
        SidecarSubtitle(id = "s-en", lang = "eng", url = "/api/v1/play/subs/s-en.vtt", format = "webvtt"),
        SidecarSubtitle(id = "s-fr", lang = "fre", url = "/api/v1/play/subs/s-fr.vtt", format = "srt"),
        SidecarSubtitle(id = "s-de", lang = "ger", label = "SDH", url = "/api/v1/play/subs/s-de.vtt", format = "pgs"),
        // An older server sends no format for WebVTT, and a blank url.
        SidecarSubtitle(id = "s-it", lang = "ita", url = ""),
    )

    private val embedded = listOf(
        TrackInfo(index = 3, codec = "subrip", language = "ger"),
        TrackInfo(index = 4, codec = "hdmv_pgs_subtitle", language = "fre", forced = true),
        // A packaged title's row: no stream index, nothing to address.
        TrackInfo(index = null, codec = "webvtt", language = "eng"),
    )

    private val choices = buildSubtitleChoices("m1", sidecars, embedded, apiBase, streamToken = "tok")

    @Test
    fun sidecarsThenEmbeddedTextStreamsNamedByLanguage() {
        assertEquals(
            listOf(
                "s-en" to "English",
                "s-fr" to "French",
                "s-de" to "German · for deaf and hard of hearing",
                "s-it" to "Italian",
                "emb-3" to "German",
                // The foreign-language parts, apart from the listed ones.
                "emb-4" to "French",
            ),
            choices.map { it.id to it.label },
        )
    }

    @Test
    fun theCueFilesCarryTheStreamToken() {
        assertEquals("https://media.example.org/api/v1/play/subs/s-en.vtt?stream=tok", choices[0].url)
        assertEquals("https://media.example.org/api/v1/play/subs/s-it.vtt?stream=tok", choices[3].url)
        assertEquals("https://media.example.org/api/v1/items/m1/play/subtitles/3.vtt?stream=tok", choices[4].url)
    }

    @Test
    fun pictureSubtitlesAreListedButNotAvailableWhereNothingDrawsThem() {
        assertEquals(listOf("s-de", "emb-4"), choices.filter { !it.available }.map { it.id })
        assertEquals(SubtitleKind.Pgs, choices.single { it.id == "s-de" }.kind)
        assertEquals(SubtitleKind.Bitmap, subtitleKind("dvd_subtitle"))
        assertEquals(SubtitleKind.Text, subtitleKind(null))
        assertEquals(SubtitleKind.Text, subtitleKind("SRT"))
        // A player that draws PGS may offer a PGS sidecar, never an embedded
        // picture stream (the extractor cannot turn it into WebVTT).
        val withPgs = buildSubtitleChoices("m1", sidecars, embedded, apiBase, "tok", drawsPgs = true)
        assertEquals(listOf("emb-4"), withPgs.filter { !it.available }.map { it.id })
    }

    @Test
    fun offUnlessTheAudioIsInAnotherLanguageAndThenAFullTrackTheOverlayCanDraw() {
        // English audio, English subtitles preferred, no forced English: off.
        assertNull(autoSubtitleChoice(choices, audioLang = "eng", subtitlePref = "eng"))
        // German audio, English subtitles preferred: the English sidecar.
        assertEquals("s-en", autoSubtitleChoice(choices, "ger", "eng")?.id)
        // Japanese audio, German subtitles preferred: the PGS sidecar cannot be
        // drawn, so the embedded German text stream comes on.
        assertEquals("emb-3", autoSubtitleChoice(choices, "jpn", "deu")?.id)
        // The mobile default (subtitles off) switches none on but a forced
        // one; the forced French stream is a picture one, not drawn here.
        assertNull(autoSubtitleChoice(choices, "jpn", "off"))
        assertNull(autoSubtitleChoice(choices, "fre", "off"))
    }

    @Test
    fun aForcedSidecarSaysSoOrItsLabelDoes() {
        val forced = buildSubtitleChoices(
            "m1",
            listOf(
                SidecarSubtitle(id = "s-en", lang = "eng", url = "", format = "webvtt"),
                SidecarSubtitle(id = "s-en-f", lang = "eng", url = "", format = "webvtt", forced = true),
                // A server that does not pass the flag on: the label tells.
                SidecarSubtitle(id = "s-de-f", lang = "ger", label = "Forced", url = "", format = "webvtt"),
            ),
            emptyList(),
            apiBase,
            "tok",
        )
        assertEquals(listOf(false, true, true), forced.map { it.forced })
        assertEquals(listOf("English", "English", "German"), forced.map { it.label })
    }

    @Test
    fun theForcedTrackInTheAudiosLanguageWhereNoneWouldComeOnAndOneThePlayerCanDraw() {
        val choices = buildSubtitleChoices(
            "m1",
            listOf(
                SidecarSubtitle(id = "s-en", lang = "eng", url = "", format = "webvtt"),
                SidecarSubtitle(id = "s-en-pgs", lang = "eng", url = "", format = "pgs", forced = true),
                SidecarSubtitle(id = "s-en-f", lang = "eng", url = "", format = "webvtt", forced = true),
            ),
            listOf(TrackInfo(index = 5, codec = "subrip", language = "fre", forced = true)),
            apiBase,
            "tok",
        )
        // English audio, subtitles off in Settings: the forced English text
        // track; the PGS one cannot be drawn here, and comes after it anyway.
        assertEquals("s-en-f", autoSubtitleChoice(choices, audioLang = "eng", subtitlePref = "off")?.id)
        assertEquals("s-en-f", autoSubtitleChoice(choices.filter { it.id != "s-en-pgs" }, "eng", "off")?.id)
        assertNull(autoSubtitleChoice(choices.filter { it.id != "s-en-f" }, "eng", "off"))
        // French audio: the embedded forced French stream.
        assertEquals("emb-5", autoSubtitleChoice(choices, audioLang = "fre", subtitlePref = "off")?.id)
        // Japanese audio, English subtitles chosen: the full English track.
        assertEquals("s-en", autoSubtitleChoice(choices, audioLang = "jpn", subtitlePref = "eng")?.id)
    }

    @Test
    fun thePlayerDecidesAtTheStartAndAsTheAudiosLanguageChangesUntilTheViewerPicks() {
        val session = SubtitleSession()
        assertTrue(session.playerDecides("eng"))
        // English 5.1 to English, "eng" to "en": the same language, no change.
        assertFalse(session.playerDecides("en"))
        assertFalse(session.playerDecides("eng"))
        // German audio: decided again, and English again after it.
        assertTrue(session.playerDecides("ger"))
        assertTrue(session.playerDecides("eng"))
        // The viewer's Off (or a track): theirs for the rest of the session.
        session.viewerPicks(null)
        assertTrue(session.viewerPicked)
        assertFalse(session.playerDecides("ger"))
        assertFalse(session.playerDecides("eng"))
    }

    @Test
    fun anAudioOfNoKnownLanguageIsOneLanguageToo() {
        val session = SubtitleSession()
        assertTrue(session.playerDecides(null))
        assertFalse(session.playerDecides("und"))
        assertTrue(session.playerDecides("fre"))
    }

    @Test
    fun theAudioThatPlaysFirstPreferenceThenTheFilesDefaultThenTheFirst() {
        val tracks = listOf(
            TrackInfo(index = 1, language = "jpn", default = true),
            TrackInfo(index = 2, language = "ger"),
            TrackInfo(index = 3, language = "eng"),
        )
        assertEquals(3, preferredAudioTrack(tracks, "eng")?.index)
        assertEquals(2, preferredAudioTrack(tracks, "deu")?.index)
        assertEquals(1, preferredAudioTrack(tracks, "orig")?.index)
        assertEquals(1, preferredAudioTrack(tracks, "ita")?.index)
        assertEquals(2, preferredAudioTrack(tracks.drop(1), "ita")?.index)
        assertNull(preferredAudioTrack(emptyList(), "eng"))
    }

    /** A text track as Media3 lists it: the master's SUBTITLES renditions in
     *  their order, then the side-loaded sidecars. */
    private data class Track(val id: String, val lang: String?, val forced: Boolean = false, val sidecar: Boolean = false)

    private fun menu(tracks: List<Track>) =
        sidecarsThenOtherRenditions(tracks, { it.sidecar }, { it.lang }, { it.forced }).map { it.id }

    @Test
    fun aPackagesRenditionsDoNotDoubleItsSidecars() {
        // The packager's master with HLS_SUBTITLES: English, English (Forced),
        // German — the same files as the title's sidecars.
        val tracks = listOf(
            Track("hls-en", "en"),
            Track("hls-en-forced", "en", forced = true),
            Track("hls-de", "de"),
            Track("side-en", "eng", sidecar = true),
            Track("side-en-forced", "eng", forced = true, sidecar = true),
            Track("side-de", "ger", sidecar = true),
        )
        assertEquals(listOf("side-en", "side-en-forced", "side-de"), menu(tracks))
    }

    @Test
    fun aRenditionNoSidecarCarriesStays() {
        val tracks = listOf(
            Track("hls-en", "en"),
            // Forced English: no sidecar is forced, so this one is not a copy.
            Track("hls-en-forced", "en", forced = true),
            Track("hls-fr", "fr"),
            Track("side-en", "en", sidecar = true),
        )
        assertEquals(listOf("side-en", "hls-en-forced", "hls-fr"), menu(tracks))
        // No sidecars at all: the master's renditions, as they come.
        assertEquals(listOf("hls-en", "hls-fr"), menu(listOf(Track("hls-en", "en"), Track("hls-fr", "fr"))))
    }

    @Test
    fun aRenditionOfAnotherKindOrRegionIsNoCopy() {
        data class Labelled(val id: String, val lang: String, val title: String?, val sidecar: Boolean = false)
        val tracks = listOf(
            Labelled("hls-en-sdh", "en", "English SDH"),
            Labelled("hls-pt-pt", "pt-PT", "Português"),
            Labelled("hls-en", "en", "English"),
            Labelled("side-en", "eng", "English", sidecar = true),
            Labelled("side-pt-br", "pt-BR", null, sidecar = true),
        )
        val menu = sidecarsThenOtherRenditions(tracks, { it.sidecar }, { it.lang }, { false }, sdh = { isSdhSubtitle(it.title) })
        // Plain English is the sidecar again; SDH and European Portuguese are not.
        assertEquals(listOf("side-en", "side-pt-br", "hls-en-sdh", "hls-pt-pt"), menu.map { it.id })
    }

    @Test
    fun aSubtitleForTheDeafSaysSo() {
        assertTrue(isSdhSubtitle("English SDH"))
        assertTrue(isSdhSubtitle("English (CC)"))
        assertTrue(isSdhSubtitle("Hard of hearing"))
        assertTrue(isSdhSubtitle(null, "public.accessibility.describes-music-and-sound"))
        assertFalse(isSdhSubtitle("English"))
        assertFalse(isSdhSubtitle("Ascii"))
        assertFalse(isSdhSubtitle(null))
    }

    @Test
    fun aSidecarIsForcedWhereTheServerOrItsLabelSaysSo() {
        fun sidecar(label: String?, forced: Boolean = false) =
            SidecarSubtitle(id = "s", lang = "eng", label = label, url = "", format = "pgs", forced = forced)
        // A server that passes the flag on.
        assertTrue(sidecarForced(sidecar("English", forced = true)))
        // One that does not: the label, in the words a menu reads.
        assertTrue(sidecarForced(sidecar("English (foreign parts only)")))
        assertTrue(sidecarForced(sidecar("Foreign-language parts")))
        assertTrue(sidecarForced(sidecar("German (Forced)")))
        assertTrue(sidecarForced(sidecar("Forced Narrative")))
        assertFalse(sidecarForced(sidecar("English")))
        assertFalse(sidecarForced(sidecar(null)))
        // The menu names it so.
        val choice = buildSubtitleChoices("m1", listOf(sidecar("English (foreign parts only)")), emptyList(), apiBase, "tok", drawsPgs = true).single()
        assertTrue(choice.forced)
        assertEquals("English", choice.label)
    }

    // 12.C4: the foreign-language parts stand in no list and come on where no
    // listed subtitle is on.
    private fun sub(id: String, lang: String, label: String? = null, forced: Boolean = false, format: String = "webvtt") =
        SidecarSubtitle(id = id, lang = lang, label = label, url = "", format = format, forced = forced)

    private fun choicesOf(vararg subs: SidecarSubtitle) = buildSubtitleChoices("m1", subs.toList(), emptyList(), apiBase, "tok", drawsPgs = true)

    private val film = choicesOf(
        sub("en", "eng"),
        sub("de", "ger"),
        sub("en-parts", "eng", forced = true),
        sub("de-parts", "ger", label = "Forced"),
        sub("pt-parts", "pt", label = "SDH (foreign parts only)"),
    )

    private fun SubtitleSession.shows(audio: String?, choices: List<SubtitleChoice> = film) =
        on(choices, choices, { it.id }, { it.lang }, { it.forced }, { it.kind == SubtitleKind.Text }, audio)

    @Test
    fun thePartsAreNoRowWhateverSaysATrackIsOne_12_C4() {
        assertEquals(listOf("en", "de"), listedSubtitles(film).map { it.id })
        // A title that has them alone lists nothing, and a label that denies
        // being one is listed.
        assertEquals(emptyList(), listedSubtitles(choicesOf(sub("p", "eng", forced = true))))
        assertEquals(listOf("n"), listedSubtitles(choicesOf(sub("n", "eng", label = "Non-forced"))).map { it.id })
        // Read alike, a listed one and the parts are two, each in its group.
        assertEquals(listOf("English" to false, "German" to false, "English" to true), film.take(3).map { it.label to it.forced })
    }

    @Test
    fun withNoListedSubtitleOnTheAudiosPartsAreAndFollowIt_12_C4() {
        val session = SubtitleSession()
        assertNull(session.handoffKey)
        session.playerDecides("eng")
        session.playerChose(null)
        assertEquals("", session.handoffKey)
        assertEquals("en-parts", session.shows("eng"))
        assertEquals("de-parts", session.shows("deu"))
        // None in the audio's language: nothing.
        assertNull(session.shows("fre"))
        // The language counts, not the region; an audio of none has no parts.
        assertEquals("pt-parts", session.shows("pt-BR"))
        assertNull(session.shows(null))
        assertNull(session.shows("und"))
    }

    @Test
    fun aListedSubtitleKeepsThePartsOffAndOffBringsThemBack_12_C4() {
        val session = SubtitleSession()
        session.viewerPicks("de")
        assertEquals("de", session.shows("eng"))
        assertEquals("de", session.handoffKey)
        session.viewerPicks(null)
        assertEquals("en-parts", session.shows("eng"))
        assertEquals("de-parts", session.shows("ger"))
        // The player's own choice changes nothing after the viewer's.
        session.playerChose("en")
        assertEquals("en-parts", session.shows("eng"))
    }

    @Test
    fun aChosenSubtitleTheTitleNoLongerHasCountsAsNone_12_C4() {
        val session = SubtitleSession()
        session.viewerPicks("de")
        assertEquals("en-parts", session.shows("eng", film.filter { it.id != "de" }))
        // One that is now the parts is no listed one either.
        session.viewerPicks("en-parts")
        assertEquals("de-parts", session.shows("ger"))
    }

    @Test
    fun thePartsInTheSettingsLanguageAreNotSubtitlesInIt_12_C4() {
        val choices = choicesOf(sub("de-parts", "ger", forced = true), sub("en-parts", "eng", forced = true))
        // German wanted, English audio, German has the parts alone.
        assertEquals("en-parts", autoSubtitleChoice(choices, audioLang = "eng", subtitlePref = "ger")?.id)
        assertNull(autoSubtitleChoice(choices.filter { it.id != "en-parts" }, audioLang = "eng", subtitlePref = "ger"))
    }

    @Test
    fun theButtonNeedsAListedSubtitleOrASecondAudio_12_C4() {
        assertFalse(hasSubtitlesButton(listedSubtitle = false, audioTracks = 1))
        assertFalse(hasSubtitlesButton(listedSubtitle = false, audioTracks = 0))
        assertTrue(hasSubtitlesButton(listedSubtitle = false, audioTracks = 2))
        assertTrue(hasSubtitlesButton(listedSubtitle = true, audioTracks = 1))
    }

    @Test
    fun theDefaultRuleReadsTheMenuNotTheCopies() {
        val tracks = sidecarsThenOtherRenditions(
            listOf(Track("hls-de", "de"), Track("side-de", "deu", sidecar = true)),
            { it.sidecar },
            { it.lang },
            { it.forced },
        )
        val on = defaultSubtitleTrack(tracks, { it.lang }, { it.forced }, audioLang = "jpn", subtitlePref = "ger")
        assertEquals("side-de", on?.id)
    }
}
