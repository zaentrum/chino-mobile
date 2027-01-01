package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.cast.CastMediaInput
import cloud.nalet.chino.mobile.cast.CastProgressReporter
import cloud.nalet.chino.mobile.cast.CastProgressWrite
import cloud.nalet.chino.mobile.cast.CastSubtitleStart
import cloud.nalet.chino.mobile.cast.CastTag
import cloud.nalet.chino.mobile.cast.CastWriter
import cloud.nalet.chino.mobile.cast.RemoteMediaStatus
import cloud.nalet.chino.mobile.cast.RemotePlayerState
import cloud.nalet.chino.mobile.cast.castProgressBody
import cloud.nalet.chino.mobile.cast.withKeptPicks
import cloud.nalet.chino.mobile.cast.castAtOpening
import cloud.nalet.chino.mobile.data.AppSettings
import cloud.nalet.chino.mobile.data.api.AudioPick
import cloud.nalet.chino.mobile.data.api.ChinoJson
import cloud.nalet.chino.mobile.data.api.ProgressBody
import cloud.nalet.chino.mobile.data.api.ProgressResponse
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.api.SubtitlePick
import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.api.TrackPicks
import cloud.nalet.chino.mobile.data.devices.AskedControls
import cloud.nalet.chino.mobile.data.devices.FakePlayer
import cloud.nalet.chino.mobile.data.devices.StartWish
import cloud.nalet.chino.mobile.data.devices.StartedPlayer
import cloud.nalet.chino.mobile.data.devices.chooseTracks
import cloud.nalet.chino.mobile.ui.zap.expandedPlayer
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private data class Row(
    val id: String,
    val language: String?,
    val commentary: Boolean = false,
    val described: Boolean = false,
    val sdh: Boolean = false,
    val forced: Boolean = false,
)

class TrackPicksTest {
    private val audios = listOf(
        Row("en", "eng"),
        Row("de-commentary", "ger", commentary = true),
        Row("de-5.1", "ger"),
        Row("de-stereo", "de"),
        Row("de-described", "deu", described = true),
    )

    private fun audio(pick: AudioPick) =
        pickedAudioTracks(audios, pick, { it.language }, { it.commentary }, { it.described }).map { it.id }

    private val subtitles = listOf(
        Row("de", "de"),
        Row("de-sdh", "ger", sdh = true),
        Row("de-parts", "de", forced = true),
        Row("de-commentary", "de", commentary = true),
        Row("zh-hans", "zh-Hans"),
        Row("zh-hant", "zh-Hant"),
    )

    private fun subtitle(pick: SubtitlePick) =
        pickedSubtitleTrack(subtitles, pick, { it.language }, { it.sdh }, { it.forced }, { it.commentary })?.id

    @Test
    fun theWireFormOfThePicks11C56() {
        val answer = ChinoJson.decodeFromString(
            ProgressResponse.serializer(),
            """{"position_sec":600,"tracks":{"audio":{"language":"de","commentary":false,"described":false},"subtitle":{"language":"off"}}}""",
        )
        assertEquals(TrackPicks(AudioPick("de"), SubtitlePick("off")), answer.tracks)
        // An older server.
        assertNull(ChinoJson.decodeFromString(ProgressResponse.serializer(), """{"position_sec":600}""").tracks)
        // Only what is held is sent: a member left out keeps what is stored.
        assertEquals(
            """{"position_sec":600,"duration_sec":2700,"tracks":{"subtitle":{"language":"en","sdh":true}}}""",
            ChinoJson.encodeToString(
                ProgressBody.serializer(),
                ProgressBody(600, 2700, tracks = TrackPicks(subtitle = SubtitlePick("en", sdh = true))),
            ),
        )
    }

    @Test
    fun anUntaggedPickStillSaysItsLanguage11C56() {
        // The server drops a pick without `language`, so it is never a default.
        val picks = TrackPicks(AudioPick(pickLanguage(null)), subtitlePickOf(null, sdh = false, forced = false, commentary = false))
        assertEquals(
            """{"position_sec":600,"duration_sec":2700,"tracks":{"audio":{"language":"und"},"subtitle":{"language":"und"}}}""",
            ChinoJson.encodeToString(ProgressBody.serializer(), ProgressBody(600, 2700, tracks = picks)),
        )
    }

    @Test
    fun anAudioIsFoundByItsLanguageAndKind11C56() {
        assertEquals(listOf("de-5.1", "de-stereo"), audio(AudioPick("de")))
        assertEquals(listOf("de-commentary"), audio(AudioPick("de", commentary = true)))
        assertEquals(listOf("de-described"), audio(AudioPick("de", described = true)))
        assertEquals(emptyList(), audio(AudioPick("en", commentary = true)))
        assertEquals("und", pickLanguage(null))
        assertEquals("de", pickLanguage("ger"))
    }

    @Test
    fun theExactTagComesFirstAndAPlainOneMatchesItsLanguage11C56() {
        val tracks = listOf(Row("pt", "por"), Row("pt-pt", "pt-PT"), Row("pt-br", "pt-BR"))
        fun found(language: String, of: List<Row> = tracks) =
            pickedAudioTracks(of, AudioPick(language), { it.language }, { it.commentary }, { it.described }).map { it.id }
        assertEquals(listOf("pt-br"), found("pt-BR"))
        assertEquals(listOf("pt"), found("pt"))
        assertEquals(listOf("pt-br"), found("pt", listOf(tracks[2])))
        assertEquals(listOf("pt"), found("pt-BR", listOf(tracks[0], tracks[1])))
        // Two different regions, or scripts, are not the same.
        assertEquals(emptyList(), found("pt-BR", listOf(tracks[1])))
        assertNull(
            pickedSubtitleTrack(
                listOf(Row("zh-hans", "zh-Hans")), SubtitlePick("zh-Hant"),
                { it.language }, { it.sdh }, { it.forced }, { it.commentary },
            ),
        )
    }

    @Test
    fun aPlayerAsksForThePickedLanguageAndThenTakesTheKind11C56() {
        fun step(selected: String, pick: AudioPick, mayPrefer: Boolean = true) = audioStep(
            pickedAudioTracks(audios, pick, { it.language }, { it.commentary }, { it.described }),
            audios.first { it.id == selected },
            pick,
            { it.language },
            mayPrefer,
        )
        // Another language: asked for, so the output rule picks 5.1 or stereo.
        assertEquals(AudioStep.Prefer("de"), step("en", AudioPick("de")))
        // The rule's own version of it stays.
        assertEquals(AudioStep.Keep, step("de-stereo", AudioPick("de")))
        // The language, but another kind.
        assertEquals(AudioStep.Select(audios[1]), step("de-5.1", AudioPick("de", commentary = true)))
        assertEquals(AudioStep.Select(audios[2]), step("en", AudioPick("de"), mayPrefer = false))
        // Gone from the title: the settings' stays.
        assertEquals(AudioStep.Keep, step("de-5.1", AudioPick("fr")))
    }

    @Test
    fun aSubtitleIsFoundByItsLanguageAndKind11C56() {
        assertEquals("de", subtitle(SubtitlePick("de")))
        assertEquals("de-sdh", subtitle(SubtitlePick("de", sdh = true)))
        assertEquals("de-commentary", subtitle(SubtitlePick("de", commentary = true)))
        assertEquals("zh-hant", subtitle(SubtitlePick("zh-Hant")))
        // A plain tag matches the language's first.
        assertEquals("zh-hans", subtitle(SubtitlePick("zh")))
        assertNull(subtitle(SubtitlePick("fr")))
        assertNull(subtitle(SubtitlePick(PICKED_OFF)))
        assertEquals(SubtitlePick("zh-Hant-TW", sdh = true), subtitlePickOf("zh-Hant-TW", sdh = true, forced = false, commentary = false))
        assertEquals(SubtitlePick("pt-BR"), subtitlePickOf("pt_br", sdh = false, forced = false, commentary = false))
    }

    @Test
    fun aKeptSubtitleIsTheViewersAndOneTheTitleLostLeavesTheSettings11C56() {
        fun restored(pick: SubtitlePick?) = SubtitleSession().also { session ->
            session.restorePick(pick, subtitles, { it.id }, { it.language }, { it.sdh }, { it.forced }, { it.commentary })
        }
        restored(SubtitlePick("de", sdh = true)).let {
            assertEquals("de-sdh", it.chosen)
            assertEquals(false, it.playerDecides("en"))
        }
        restored(SubtitlePick(PICKED_OFF)).let {
            assertEquals(true, it.viewerPicked)
            assertNull(it.chosen)
        }
        assertEquals(false, restored(SubtitlePick("fr")).viewerPicked)
        assertEquals(false, restored(null).viewerPicked)
    }

    @Test
    fun aPlayHoldsOnlyWhatWasPickedOrKept11C56() {
        val picks = HeldPicks()
        picks.restore(null)
        assertNull(picks.held)
        picks.picked(SubtitlePick(PICKED_OFF))
        assertEquals(TrackPicks(subtitle = SubtitlePick(PICKED_OFF)), picks.held)
        // A pick made before the server answered stays over what it kept.
        picks.restore(TrackPicks(AudioPick("de"), SubtitlePick("en")))
        assertEquals(TrackPicks(AudioPick("de"), SubtitlePick(PICKED_OFF)), picks.held)
        picks.picked(AudioPick("en"))
        assertEquals(TrackPicks(AudioPick("en"), SubtitlePick(PICKED_OFF)), picks.held)
    }

    @Test
    fun whichStartsReadTheKeptPicks11C56() {
        // Resume or start over from a page.
        assertEquals(true, readsPicks(followsSettings = false, resumeSec = 0, opened = false))
        // Another device's start at a place.
        assertEquals(true, readsPicks(followsSettings = false, resumeSec = 700, opened = true))
        // The next episode or a preview expanded, and a hand-off nobody asked for.
        assertEquals(false, readsPicks(followsSettings = true, resumeSec = 0, opened = false))
        assertEquals(false, readsPicks(followsSettings = false, resumeSec = 700, opened = false))
    }

    @Test
    fun aKeptPickTheTitleHasNoTrackForIsStillSentBack11C56() {
        val kept = TrackPicks(AudioPick("fr", commentary = true), SubtitlePick("fr"))
        val picks = HeldPicks()
        picks.restore(kept)
        // Never applied: the settings' stay.
        val session = SubtitleSession()
        session.restorePick(picks.held?.subtitle, subtitles, { it.id }, { it.language }, { it.sdh }, { it.forced }, { it.commentary })
        assertEquals(false, session.viewerPicked)
        assertEquals(emptyList(), audio(picks.held!!.audio!!))
        // Sent back as it was, so that start over keeps it.
        assertEquals(kept, picks.held)
    }

    @Test
    fun aViewersPickStaysOverOneReadLater11C56() {
        // The first read failed, the viewer picked, the title loaded again.
        val picks = HeldPicks()
        picks.restore(null)
        picks.picked(AudioPick("en"))
        picks.picked(SubtitlePick("de", sdh = true))
        picks.restore(TrackPicks(AudioPick("de"), SubtitlePick(PICKED_OFF)))
        assertEquals(TrackPicks(AudioPick("en"), SubtitlePick("de", sdh = true)), picks.held)
    }

    @Test
    fun aCastSavesThePicksItStartedWithAndTheOnesMadeOnTheTv11C56() {
        val me = CastWriter("anna", "anna-1")
        val writes = mutableListOf<CastProgressWrite>()
        var mono = 0L
        val reporter = CastProgressReporter(writer = { me }, now = { mono }, write = { writes += it })
        val kept = TrackPicks(AudioPick("de"), SubtitlePick("en"))
        reporter.starts("film", kept)
        reporter.loading("L1", "film", startMs = 600_000)
        val tag = CastTag("film", null, me.owner, writesProgress = true, load = "L1", linksExpireAtMs = 0L)
        reporter.onStatus(RemoteMediaStatus(tag, RemotePlayerState.Playing, positionMs = 600_000, durationMs = 5_400_000))
        reporter.onStatus(RemoteMediaStatus(tag, RemotePlayerState.Paused, positionMs = 600_000, durationMs = 5_400_000))
        assertEquals(kept, writes.last().tracks)
        // Picked while paused: saved at once.
        val before = writes.size
        reporter.picked("film", subtitle = SubtitlePick(PICKED_OFF))
        assertEquals(before + 1, writes.size)
        assertEquals(TrackPicks(AudioPick("de"), SubtitlePick(PICKED_OFF)), writes.last().tracks)
        assertEquals(writes.last().tracks, castProgressBody(writes.last()).tracks)
        // Another title starts from its own.
        reporter.starts("other", null)
        reporter.loading("L2", "other", startMs = 0)
        val next = CastTag("other", null, me.owner, writesProgress = true, load = "L2", linksExpireAtMs = 0L)
        reporter.onStatus(RemoteMediaStatus(next, RemotePlayerState.Playing, positionMs = 40_000, durationMs = 5_400_000))
        reporter.onSessionEnding()
        assertNull(writes.last().tracks)
    }

    @Test
    fun aCastThatReadsTheSavedPlaceStartsByItsPicks11C56() {
        val input = CastMediaInput(
            apiBase = "https://media.example.com/api", itemId = "film", phoneMasterUrl = "u", item = null,
            seriesTitle = null, durationMs = null, startMs = 600_000, autoplay = true,
            sidecars = listOf(SidecarSubtitle(id = "s1", lang = "eng", url = "/1.vtt")),
            audioLang = "eng", subtitleStart = CastSubtitleStart.Auto("fr"), writesProgress = true,
        )
        val kept = TrackPicks(AudioPick("de"), SubtitlePick("en"))
        input.withKeptPicks(kept, listOf(TrackInfo(language = "eng"), TrackInfo(language = "ger"))).let {
            assertEquals("ger", it.audioLang)
            assertEquals("s1", (it.subtitleStart as CastSubtitleStart.Sidecar).sidecarId)
            assertEquals(kept, it.picks)
        }
        assertEquals(input, input.withKeptPicks(null, emptyList()))
    }

    @Test
    fun anExpandedPreviewIsNoResume11C56() {
        // Also where the preview stood at the head, and the player goes to the
        // title's saved place.
        for (at in listOf(0, 1, 700)) {
            val player = expandedPlayer("film", at)
            assertEquals(false, readsPicks(player.followsSettings, at, opened = false), "at $at")
        }
    }

    @Test
    fun thePhoneKeepsPicksOnlyWithAPlaceToResume11C56() {
        val picks = TrackPicks(AudioPick("de"))
        assertEquals(picks, picksAtPlace(picks, 600, 5_400))
        assertNull(picksAtPlace(picks, 30, 5_400))
        assertNull(picksAtPlace(picks, 5_390, 5_400))
    }

    @Test
    fun theTracksAStartBringsAlongAreNoPickOfThisPlay11C56() = runTest {
        val picked = mutableListOf<String>()
        val brought = mutableListOf<String>()
        val controls = object : AskedControls by FakePlayer() {
            override fun audio(track: String) = picked.add(track)
            override fun subtitles(track: String?) = picked.add("$track")
            override fun startAudio(track: String) = brought.add(track)
            override fun startSubtitles(track: String?) = brought.add("$track")
        }
        val player = object : StartedPlayer {
            override fun failure(): String? = null
            override fun controls(): AskedControls = controls
            override fun loaded() = true
            override fun audioTracks() = emptyList<TrackInfo>()
            override suspend fun moreAudioTracks() = emptyList<TrackInfo>()
            override suspend fun save(positionMs: Long) = Unit
        }
        chooseTracks(StartWish("film", audio = "a1", subtitle = "sub-1", subtitleSaid = true), player, controls)
        assertEquals(listOf("a1", "sub-1"), brought)
        assertEquals(emptyList(), picked)
    }

    @Test
    fun aTitleThatStartsOnTheTvTakesItsPicks11C56() {
        val tracks = listOf(TrackInfo(language = "eng"), TrackInfo(language = "ger"))
        val sidecars = listOf(
            SidecarSubtitle(id = "s1", lang = "eng", url = "/1.vtt"),
            SidecarSubtitle(id = "s2", lang = "eng", url = "/2.vtt", label = "English SDH"),
        )
        fun start(picks: TrackPicks?) = castAtOpening(0L, AppSettings(), tracks[0], false, picks, tracks, sidecars)
        start(TrackPicks(AudioPick("de"), SubtitlePick("en", sdh = true))).let {
            assertEquals("ger", it.audioLang)
            assertEquals("s2", (it.subtitle as CastSubtitleStart.Sidecar).sidecarId)
        }
        assertEquals(CastSubtitleStart.Off, start(TrackPicks(subtitle = SubtitlePick(PICKED_OFF))).subtitle)
        // Gone from the title: the settings'.
        start(TrackPicks(AudioPick("fr"), SubtitlePick("fr"))).let {
            assertEquals("eng", it.audioLang)
            assertEquals(start(null).subtitle, it.subtitle)
        }
    }
}
