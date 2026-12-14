package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.auth.streamTokenOf
import cloud.nalet.chino.mobile.data.model.Item
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Change 14.C7: with the product's Cast application, the phone loads every
 * title with the request of section 14.6.1 - a cast pass of its own, the
 * server's address, the phone's name - and nothing it hands over carries the
 * person's stream pass; a refusal shows the reason of the chapter's words.
 * The loader against a fake TV and a fake server.
 */
class CastRequestTest {
    private class FakeTv : CastTv {
        override var device: String? = "Living Room TV"
        var status: RemoteMediaStatus? = null
        var tvTracks: List<TvTrack> = emptyList()
        var active: List<Long> = emptyList()
        val loads = mutableListOf<CastMedia>()
        val reloads = mutableListOf<CastReload>()
        val trackSets = mutableListOf<List<Long>>()
        val answers = ArrayDeque<CastAnswer>()

        override fun status(): RemoteMediaStatus? = status
        override fun playIntent(): Boolean? = null
        override fun contentUrl(): String? = null
        override fun tracks(): List<TvTrack> = tvTracks
        override fun activeTrackIds(): List<Long> = active

        override suspend fun load(media: CastMedia, owner: String): CastAnswer {
            loads += media
            val answer = answers.removeFirstOrNull() ?: CastAnswer.Playing
            if (answer == CastAnswer.Playing) {
                status = RemoteMediaStatus(media.tag(owner), RemotePlayerState.Playing, RemoteIdleReason.None, media.startMs, media.durationMs ?: 0)
            }
            return answer
        }

        override suspend fun reload(again: CastReload): CastAnswer {
            reloads += again
            return CastAnswer.Playing
        }

        override suspend fun setActiveTracks(ids: List<Long>): Boolean {
            trackSets += ids
            active = ids
            return true
        }

        override fun play() = Unit
    }

    private val tv = FakeTv()
    private val passes = mutableListOf<String>()
    private var passFails: Exception? = null
    private var tokens = 0
    private val fetched = mutableListOf<String>()
    private var loadIds = 0
    private var requestsOn = true

    private val loader = CastLoader(
        writer = { CastWriter("account-a", "owner-a") },
        token = { tokens++; CastToken("phone-stream-pass", 1_800_000_000_000) },
        fetchMaster = { url -> fetched += url; MasterFetch.Answered(200, "") },
        now = { 1_700_000_000_000 },
        newLoad = { "L${++loadIds}" },
        serverHost = { "media.example.com" },
        loading = { _, _, _, _ -> },
        request = {
            if (!requestsOn) {
                null
            } else {
                CastRequestSource(
                    pass = { itemId ->
                        passFails?.let { throw it }
                        "cpass_${itemId}_${passes.size + 1}".also { passes += it }
                    },
                    server = { castServerAddress("https://media.example.com/api/") },
                    device = { "Alex's phone" },
                )
            }
        },
    )

    private val episode = Item(
        id = "e3",
        title = "The Well",
        kind = "episode",
        parentId = "s1",
        seasonNumber = 1,
        episodeNumber = 3,
        durationMs = 2_640_000,
        posterUrl = "/api/v1/items/e3/poster?stream=phone-stream-pass",
    )

    private fun input(
        item: Item = episode,
        extraId: String? = null,
        subtitle: CastSubtitleStart = CastSubtitleStart.Sidecar("s2", "ger", forced = true),
        startMs: Long = 754_000,
    ) = CastMediaInput(
        apiBase = "https://media.example.com/api",
        itemId = item.id,
        extraId = extraId,
        phoneMasterUrl = "https://media.example.com/api/v1/items/${item.id}/play/master.m3u8?stream=phone-stream-pass&caps=hvc:2160,aac&q=high",
        item = item,
        seriesTitle = "The Quiet Orchard",
        durationMs = item.durationMs,
        startMs = startMs,
        autoplay = true,
        sidecars = listOf(
            SidecarSubtitle(id = "s2", lang = "ger", url = "https://media.example.com/api/v1/play/subs/s2.vtt?stream=phone-stream-pass", format = "srt", forced = true),
        ),
        audioLang = "eng",
        audioPref = "orig",
        subtitleStart = subtitle,
        writesProgress = true,
    )

    @Test
    fun change14_C7_withTheCastApplicationTheTitleGoesWithTheRequestAndNoStreamPass() = runTest {
        val r = loader.load(tv, input())

        assertEquals(CastLoadResult.Playing, r)
        val media = tv.loads.single()
        val request = media.request!!
        assertEquals(CastRequest(itemId = "e3", pass = "cpass_e3_1", server = "https://media.example.com", device = "Alex's phone", version = 1), request)
        assertEquals("e3", media.itemId)
        assertNull(media.extraId)
        // No stream's address, no side-loaded track; the artwork bare.
        assertEquals("", media.contentUrl)
        assertTrue(media.textTracks.isEmpty())
        assertNull(media.activeTextTrackId)
        assertTrue(media.metadata.images.isNotEmpty())
        media.metadata.images.forEach { assertNull(streamTokenOf(it.url), it.url) }
        assertFalse(media.toString().contains("phone-stream-pass"), media.toString())
        // The phone asked for no stream pass and fetched no master for it.
        assertEquals(0, tokens)
        assertTrue(fetched.isEmpty())
        // The title's line stays, for the phone's own bar and controls.
        assertEquals("The Quiet Orchard · S01E03", media.metadata.title)
    }

    @Test
    fun change14_C7_withoutTheCastApplicationTheTitleGoesToTheDefaultReceiverAsBefore() = runTest {
        requestsOn = false
        loader.load(tv, input())

        val media = tv.loads.single()
        assertNull(media.request)
        assertTrue(media.contentUrl.contains("stream=phone-stream-pass"))
        assertTrue(passes.isEmpty())
        assertFalse(castRequestsOn(""))
        assertFalse(castRequestsOn("  "))
        assertTrue(castRequestsOn("MADEUP01"))
    }

    @Test
    fun change14_C7_everyTitleLoadedGetsAPassOfItsOwn() = runTest {
        loader.load(tv, input())
        loader.load(tv, input(item = episode.copy(id = "e4", episodeNumber = 4)))

        assertEquals(listOf("cpass_e3_1", "cpass_e4_2"), tv.loads.map { it.request?.pass })
    }

    @Test
    fun change14_C7_aPassTheServerWontGiveIsShownAndTheTvIsNotAsked() = runTest {
        val cases = listOf(
            ApiStatusException(429, "v1/me/items/e3/cast-pass", "cast_pass_limit") to "the server is busy (HTTP 429)",
            ApiStatusException(403, "v1/me/items/e3/cast-pass", "cast_pass_account") to "the server doesn't let this account play it (HTTP 403)",
            ApiStatusException(401, "v1/me/items/e3/cast-pass", "account_deleted") to "the server no longer accepts this phone's sign-in (HTTP 401)",
            RuntimeException("offline") to "no answer from media.example.com",
        )
        for ((e, details) in cases) {
            passFails = e
            val r = assertIs<CastLoadResult.Failed>(loader.load(tv, input()))
            assertEquals(details, r.failure.details)
            assertEquals("Living Room TV can't play this title.", r.failure.headline)
            assertFalse(r.endsCasting)
        }
        assertTrue(tv.loads.isEmpty())
    }

    @Test
    fun change14_C7_aRefusalIsShownWithItsReasonAndNotSentAgain() = runTest {
        tv.answers += CastAnswer.Failed(CastErrorReport(refusal = castRefusalOf("cast_pass_used 409"), detailedCode = 104))

        val r = assertIs<CastLoadResult.Failed>(loader.load(tv, input()))

        assertEquals("the TV's pass was used or is too old (HTTP 409)", r.failure.details)
        assertTrue(r.endsCasting)
        assertEquals(1, tv.loads.size)
    }

    @Test
    fun change14_C7_aFailureASecondTryMayMendGoesOnceMoreWithANewPass() = runTest {
        tv.answers += CastAnswer.Failed(CastErrorReport(detailedCode = 315))

        assertEquals(CastLoadResult.Playing, loader.load(tv, input()))

        assertEquals(listOf("cpass_e3_1", "cpass_e3_2"), tv.loads.map { it.request?.pass })
        assertTrue(fetched.isEmpty())
    }

    @Test
    fun change14_C7_theRefusalReasonsReadAsTheChaptersWords() {
        fun details(reason: String, device: String? = "Living Room TV") =
            castFailureDetails(CastErrorReport(refusal = castRefusalOf(reason)), "media.example.com", device)
        assertEquals("the chino app on Living Room TV needs an update (cast request version 1)", details("version"))
        assertEquals("the chino app on the device needs an update (cast request version 1)", details("version", device = null))
        assertEquals("the cast request was incomplete", details("incomplete"))
        assertEquals("Living Room TV can't use this server's address", details("server"))
        assertEquals("the TV's pass was used or is too old (HTTP 401)", details("cast_pass_unknown 401"))
        assertEquals("the TV's pass was used or is too old (HTTP 410)", details("cast_pass_expired/410"))
        assertEquals("the server doesn't let this account play it (HTTP 403)", details("title_not_allowed 403"))
        assertEquals("the server no longer accepts this phone's sign-in (HTTP 401)", details("account_deleted 401"))
        assertEquals("the server ran into a problem (HTTP 502)", details("catalog_unavailable 502"))
        assertEquals(
            "the server no longer accepts this tablet's sign-in (HTTP 401)",
            castFailureDetails(CastErrorReport(refusal = castRefusalOf("account_deleted", 401)), "media.example.com", "Living Room TV", "tablet"),
        )
    }

    @Test
    fun change14_C7_aRefusalIsReadInTheFormsItComesIn() {
        assertEquals(CastRefusal("cast_pass_used", 409), castRefusalOf("cast_pass_used 409"))
        assertEquals(CastRefusal("cast_pass_used", 409), castRefusalOf("cast_pass_used:409"))
        assertEquals(CastRefusal("cast_pass_used", 409), castRefusalOf("cast_pass_used", 409))
        assertEquals(CastRefusal("version"), castRefusalOf("version"))
        assertNull(castRefusalOf(""))
        assertNull(castRefusalOf(null))
        assertFalse(castMayRetry(CastErrorReport(refusal = CastRefusal("incomplete"))))
    }

    @Test
    fun change14_C7_anExtraIsNotCastWithTheRequest() = runTest {
        val r = assertIs<CastLoadResult.Failed>(loader.load(tv, input(extraId = "x1")))

        assertEquals("extras can't be cast to the chino app on Living Room TV", r.failure.details)
        assertFalse(r.endsCasting)
        assertTrue(tv.loads.isEmpty())
        assertTrue(passes.isEmpty())
    }

    @Test
    fun change14_C7_theAudioAndSubtitleAreHandedOverAsTheTvListsItsTracks() = runTest {
        tv.tvTracks = listOf(
            TvTrack(1, TvTrackType.Video, null, null),
            TvTrack(2, TvTrackType.Audio, "de", "Deutsch"),
            TvTrack(3, TvTrackType.Audio, "en", "English (5.1)"),
            TvTrack(4, TvTrackType.Text, "de", "Deutsch"),
            TvTrack(5, TvTrackType.Text, "de", "Deutsch (forced)", forced = true),
        )
        tv.active = listOf(1, 2)

        loader.load(tv, input())

        // The position the phone was at goes as the load's start.
        assertEquals(754_000, tv.loads.single().startMs)
        assertEquals(listOf(listOf(1L, 3L, 5L)), tv.trackSets)
    }

    @Test
    fun change14_C7_aTitleThatFailedAsItPlayedIsLoadedAgainWithANewPassAndItsTracks() = runTest {
        tv.tvTracks = listOf(TvTrack(2, TvTrackType.Audio, "en", null), TvTrack(4, TvTrackType.Text, "en", null))
        loader.load(tv, input(subtitle = CastSubtitleStart.Off))
        tv.trackSets.clear()
        tv.active = emptyList()

        val failure = loader.recover(tv, CastStoppedAt("e3", 1_200_000, playing = true, activeTrackIds = listOf(2, 4)), CastErrorReport(detailedCode = 315))

        assertNull(failure)
        val again = tv.loads.last()
        assertEquals("cpass_e3_2", again.request?.pass)
        assertEquals(1_200_000, again.startMs)
        assertTrue(tv.reloads.isEmpty())
        assertEquals(listOf(listOf(2L, 4L)), tv.trackSets)
    }

    @Test
    fun change14_C7_theNextEpisodeGoesOnOnlyWhereThePhonesPlayerWould() {
        val previous = input(startMs = 0)
        assertTrue(castGoesOn(previous, "e3", autoPlayNext = true, confirmedMs = 2_600_000))
        assertFalse(castGoesOn(previous, "e3", autoPlayNext = false, confirmedMs = 2_600_000))
        assertFalse(castGoesOn(previous, "e3", autoPlayNext = true, confirmedMs = 9_000), "it played less than 10 seconds")
        assertFalse(castGoesOn(previous, "e9", autoPlayNext = true, confirmedMs = 2_600_000), "another title ended")
        assertFalse(castGoesOn(input(item = Item(id = "m1", title = "Sintel", kind = "movie"), startMs = 0), "m1", true, 800_000), "after a movie")
        assertFalse(castGoesOn(null, "e3", true, 2_600_000))
    }

    @Test
    fun change14_C7_theNextEpisodeIsLoadedWithANewRequestFromItsStart() = runTest {
        val previous = input()
        val next = episode.copy(id = "e4", episodeNumber = 4, title = "The Gate", durationMs = 2_500_000)

        loader.load(tv, castNextEpisodeInput(previous, next))

        val media = tv.loads.single()
        assertEquals("e4", media.request?.itemId)
        assertEquals("cpass_e4_1", media.request?.pass)
        assertEquals(0, media.startMs)
        assertTrue(media.autoplay)
        assertEquals("The Quiet Orchard · S01E04", media.metadata.title)
    }

    @Test
    fun change14_C7_theServersAddressIsTheOneTheAppTalksTo() {
        assertEquals("https://media.example.com", castServerAddress("https://media.example.com/api/"))
        assertEquals("https://media.example.com", castServerAddress("https://media.example.com/api"))
        assertEquals("https://example.org/chino", castServerAddress("https://example.org/chino/api/"))
        assertEquals("", castSenderName(null))
        assertEquals("Alex's phone", castSenderName(" Alex's phone "))
    }

    @Test
    fun change14_C7_thePhoneSignsTheArtworkForItsOwnWidgetsAlone() {
        val bare = "https://media.example.com/api/v1/items/e3/backdrop"
        assertEquals("$bare?stream=t1", castArtworkForThePhone(bare, "https://media.example.com/api/", "t1"))
        assertNull(castArtworkForThePhone(bare, "https://media.example.com/api/", null))
        assertNull(castArtworkForThePhone("https://images.example.net/e3.jpg", "https://media.example.com/api/", "t1"))
        assertNull(castArtworkForThePhone("$bare?stream=t0", "https://media.example.com/api/", "t1"))
    }
}
