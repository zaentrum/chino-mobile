package cloud.nalet.chino.mobile.data.downloads

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.api.respondText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A download worked out from the server: whether the title can come along,
 *  what it keeps, what it comes to - before it starts. */
class DownloadPlannerTest {
    private var master = """
        #EXTM3U
        #EXT-X-MEDIA:TYPE=AUDIO,URI="a0/playlist.m3u8?stream=TOKEN&v=1",GROUP-ID="audio",LANGUAGE="de",NAME="Deutsch",DEFAULT=YES,CHANNELS="2"
        #EXT-X-MEDIA:TYPE=AUDIO,URI="a1/playlist.m3u8?stream=TOKEN&v=1",GROUP-ID="audio",LANGUAGE="en",NAME="English",DEFAULT=NO,CHANNELS="2"
        #EXT-X-STREAM-INF:BANDWIDTH=6000000,AVERAGE-BANDWIDTH=4000000,CODECS="hvc1.1.2.L120.90,mp4a.40.2",RESOLUTION=1920x1080,AUDIO="audio"
        v0/playlist.m3u8?stream=TOKEN&v=1
        #EXT-X-STREAM-INF:BANDWIDTH=3000000,AVERAGE-BANDWIDTH=2000000,CODECS="hvc1.1.2.L93.90,mp4a.40.2",RESOLUTION=1280x720,AUDIO="audio"
        v1/playlist.m3u8?stream=TOKEN&v=1
    """.trimIndent()

    private val requests = mutableListOf<String>()
    private val asked = Mutex()

    // A series' episodes, for counts: their play info held by the server
    // until [countsAnswer] - "count-1", "count-2", ...
    private val countsAnswer = CompletableDeferred<Unit>()
    private val twoCountsAsked = CompletableDeferred<Unit>()

    private val server = FakeServer { request ->
        val path = request.url.encodedPath
        val counts = asked.withLock {
            requests += path
            requests.count { it.contains("/v1/items/count-") }
        }
        when {
            path.contains("/v1/items/count-") && path.endsWith("/play/info") -> {
                if (counts >= 2) twoCountsAsked.complete(Unit)
                countsAnswer.await()
                respondJson("""{"mode":"packaged","duration_ms":1800000}""")
            }
            path.endsWith("/v1/items/film/play/info") ->
                respondJson("""{"mode":"packaged","duration_ms":7200000,"audio_tracks":[{"language":"deu","name":"Deutsch","default":true}]}""")
            path.endsWith("/v1/items/marked/play/info") ->
                respondJson("""{"mode":"packaged","duration_ms":7200000,"audio_tracks":[{"language":"deu","default":true},{"language":"eng","original":true}]}""")
            path.endsWith("/v1/items/marked/play/master.m3u8") -> respondText(master, HttpStatusCode.OK)
            path.endsWith("/v1/items/marked") -> respondJson("""{"id":"marked","title":"Another Film","type":"movie"}""")
            path.endsWith("/v1/items/stream/play/info") -> respondJson("""{"mode":"transcode","duration_ms":7200000}""")
            path.endsWith("/v1/items/broken/play/info") -> respondText("bad gateway", HttpStatusCode.BadGateway)
            path.endsWith("/v1/items/film/play/master.m3u8") -> respondText(master, HttpStatusCode.OK)
            path.endsWith("/v1/items/ep1/play/info") ->
                respondJson("""{"mode":"packaged","duration_ms":1800000}""")
            path.endsWith("/v1/items/ep1/play/master.m3u8") -> respondText(master, HttpStatusCode.OK)
            path.endsWith("/v1/items/ep1") ->
                respondJson("""{"id":"ep1","title":"Earthfall","type":"episode","parent_id":"show","season_number":1,"episode_number":1}""")
            path.endsWith("/v1/items/show") -> respondJson("""{"id":"show","title":"Pioneer One","type":"series"}""")
            path.endsWith("/v1/items/film/subtitles") ->
                respondJson("""{"subtitles":[{"id":"s-en","lang":"eng","url":"/api/v1/play/subs/s-en.vtt","format":"webvtt"},{"id":"s-fr","lang":"fre","url":"/api/v1/play/subs/s-fr.vtt"}]}""")
            path.endsWith("/v1/items/film/segments") -> respondJson("""{"segments":[{"kind":"credits","start_ms":7000000,"end_ms":7200000}]}""")
            path.endsWith("/v1/items/film/progress") -> respondJson("""{"position_sec":1200,"tracks":{"audio":{"language":"de"}}}""")
            path.endsWith("/v1/items/film") -> respondJson("""{"id":"film","title":"A Film","type":"movie","duration_ms":7200000}""")
            path.endsWith("/v1/me/stream-token") -> respondJson("""{"stream_token":"TOKEN"}""")
            path.endsWith("/v1/play/packaged-ids") -> respondJson("""{"ids":["film"]}""")
            else -> respondText("not found", HttpStatusCode.NotFound)
        }
    }
    private val planner = DownloadPlanner(
        api = server.api,
        streamToken = { "TOKEN" },
        apiBase = { "https://media.example.com/api" },
        caps = { "avc:1080,hvc:2160,aac" },
        account = { null },
    )

    @Test
    fun aPackagedTitleOffersItsSizeAtTheChosenQuality() = runTest {
        // Two hours at the 720p rung's AVERAGE-BANDWIDTH.
        assertEquals(DownloadOffer.Available(2_000_000L * 7_200 / 8), planner.offer("film", 720, durationMs = null))
        assertEquals(DownloadOffer.Available(4_000_000L * 7_200 / 8), planner.offer("film", 1080, durationMs = null))
        // What was read is kept: one play info and one master for both.
        assertEquals(1, requests.count { it.endsWith("/play/info") })
        assertEquals(1, requests.count { it.endsWith("/master.m3u8") })
    }

    @Test
    fun aTitleThatOnlyStreamsCannotComeAlongAndItsMasterIsNotAskedFor() = runTest {
        assertEquals(DownloadOffer.StreamOnly, planner.offer("stream", 720, null))
        assertTrue(requests.none { it.contains("stream/play/master") })
        assertEquals(PlanResult.NotPossible(DownloadFailure.StreamOnly), planner.plan("stream", 720, "eng"))
    }

    @Test
    fun aServerThatFailsSaysSo() = runTest {
        assertEquals(DownloadOffer.Unknown(DownloadFailure.ServerProblem), planner.offer("broken", 720, null))
        assertEquals(DownloadOffer.Unknown(DownloadFailure.Gone), planner.offer("missing", 720, null))
    }

    @Test
    fun aPlanKeepsOneRenditionTheViewersAudioAndTheOriginalAndTheirSubtitles() = runTest {
        val plan = assertIs<PlanResult.Ready>(planner.plan("film", 720, audioPref = "eng")).plan
        assertEquals("v1/playlist.m3u8?stream=TOKEN&v=1", plan.variant.uri)
        assertEquals(listOf("en", "de"), plan.audios.map { it.language })
        // Every text subtitle the title has, whatever its language.
        assertEquals(listOf("s-en", "s-fr"), plan.subtitles.map { it.id })
        // The master without the token it was read with, at Auto: the whole
        // ladder this device is served.
        assertEquals("https://media.example.com/api/v1/items/film/play/master.m3u8?caps=avc:1080,hvc:2160,aac", plan.masterUrl)
        assertEquals((2_000_000L + EXTRA_AUDIO_BPS) * 7_200 / 8, plan.estimatedBytes)
        assertEquals("A Film", plan.item.title)
        assertEquals(1, plan.segments.size)
        assertEquals("https://media.example.com/api", plan.server)
        // Where the viewer was, kept for a resume without the server.
        assertEquals(1200, plan.savedPositionSec)
        // The offer before it said the size of exactly this: the variant and
        // both audios the viewer's language keeps - one number, before and
        // after.
        assertEquals(DownloadOffer.Available(plan.estimatedBytes), planner.offer("film", 720, null, audioPref = "eng"))
        // Where the original audio is the viewer's, one audio, and less.
        assertEquals(DownloadOffer.Available(2_000_000L * 7_200 / 8), planner.offer("film", 720, null, audioPref = "deu"))
    }

    @Test
    fun aPlanKeepsThePicksOfTheSavedPlace11C56() = runTest {
        val plan = assertIs<PlanResult.Ready>(planner.plan("film", 720, audioPref = "eng")).plan
        assertEquals("de", plan.savedTracks?.audio?.language)
    }

    @Test
    fun aPlanForOriginalKeepsTheMarkedTracksAudio() = runTest {
        val plan = assertIs<PlanResult.Ready>(planner.plan("marked", 720, audioPref = "orig")).plan
        assertEquals(listOf("de", "en"), plan.audios.mapNotNull { it.language }.sorted())
    }

    @Test
    fun originalKeepsTheTrackThePlayInfoMarksBesideTheMastersDefault() = runTest {
        // The offer says the size of both: the marked track is not the default.
        assertEquals(DownloadOffer.Available((2_000_000L + EXTRA_AUDIO_BPS) * 7_200 / 8), planner.offer("marked", 720, null, audioPref = "orig"))
        // Where nothing is marked, the default alone, as before.
        assertEquals(DownloadOffer.Available(2_000_000L * 7_200 / 8), planner.offer("film", 720, null, audioPref = "orig"))
    }

    @Test
    fun aPlanPicksFromTheMasterAsTheServerServesItNow() = runTest {
        // The size was read while the ladder had a 720p rung.
        assertEquals(DownloadOffer.Available(2_000_000L * 7_200 / 8), planner.offer("film", 720, null))
        // The server's ladder changed since: no 720p any more.
        master = master.replace(
            "#EXT-X-STREAM-INF:BANDWIDTH=3000000,AVERAGE-BANDWIDTH=2000000,CODECS=\"hvc1.1.2.L93.90,mp4a.40.2\",RESOLUTION=1280x720,AUDIO=\"audio\"\nv1/playlist.m3u8?stream=TOKEN&v=1",
            "#EXT-X-STREAM-INF:BANDWIDTH=1500000,AVERAGE-BANDWIDTH=1000000,CODECS=\"hvc1.1.2.L90.90,mp4a.40.2\",RESOLUTION=854x480,AUDIO=\"audio\"\nv2/playlist.m3u8?stream=TOKEN&v=2",
        )
        val plan = assertIs<PlanResult.Ready>(planner.plan("film", 720, audioPref = "eng")).plan
        // Read again, and the rung it has now: never the one of a stale ladder.
        assertEquals("v2/playlist.m3u8?stream=TOKEN&v=2", plan.variant.uri)
        assertEquals(2, requests.count { it.endsWith("/master.m3u8") })
    }

    @Test
    fun anEpisodesPlanSavesItsSeriesTitle() = runTest {
        val plan = assertIs<PlanResult.Ready>(planner.plan("ep1", 720, audioPref = "eng")).plan
        assertEquals("Pioneer One", plan.seriesTitle)
    }

    @Test
    fun aCountAsksThePlayInfoAloneNeverTheMaster() = runTest {
        // Whether it can come along, for "3 of 8 downloaded": no size.
        assertEquals(DownloadOffer.Available(null), planner.canCome("film"))
        assertEquals(1, requests.count { it.endsWith("/film/play/info") })
        assertTrue(requests.none { it.endsWith("/master.m3u8") })
        // Kept: asked again, nothing more is read.
        assertEquals(DownloadOffer.Available(null), planner.canCome("film"))
        assertEquals(1, requests.count { it.endsWith("/film/play/info") })
        // One that only streams, and a server that fails, as an offer says them.
        assertEquals(DownloadOffer.StreamOnly, planner.canCome("stream"))
        assertEquals(DownloadOffer.Unknown(DownloadFailure.ServerProblem), planner.canCome("broken"))
        assertEquals(DownloadOffer.Unknown(DownloadFailure.Gone), planner.canCome("missing"))
        // A size still reads the master; a count after it reads nothing.
        assertEquals(DownloadOffer.Available(2_000_000L * 1_800 / 8), planner.offer("ep1", 720, null))
        val before = requests.size
        assertEquals(DownloadOffer.Available(null), planner.canCome("ep1"))
        assertEquals(before, requests.size)
    }

    @Test
    fun countsNeverHoldUpASizeAskedForAndStopWhenThePageIsLeft() = runTest {
        // A series page counting six episodes, the server slow to answer:
        // two asked at a time, the others waiting their turn.
        val page = launch {
            coroutineScope { (1..6).map { n -> async { planner.canCome("count-$n") } }.awaitAll() }
        }
        twoCountsAsked.await()
        // A film's size asked meanwhile is answered all the same.
        assertEquals(DownloadOffer.Available(2_000_000L * 7_200 / 8), planner.offer("film", 720, null))
        // The page is left: the counts still waiting are never asked.
        page.cancelAndJoin()
        countsAnswer.complete(Unit)
        assertEquals(2, asked.withLock { requests.count { it.contains("/v1/items/count-") } })
        // Asked again by the next visit: answered, and it alone asked for.
        assertEquals(DownloadOffer.Available(null), planner.canCome("count-6"))
        assertEquals(
            listOf("count-6"),
            asked.withLock { requests.filter { it.contains("/v1/items/count-") } }.drop(2).map { it.substringAfter("/v1/items/").substringBefore('/') },
        )
    }

    @Test
    fun settingsShowNoFigureWhereTooFewTitlesSayIt() = runTest {
        // One packaged title: its qualities, without a figure.
        assertEquals(listOf(DownloadQuality(1080, null), DownloadQuality(720, null)), planner.qualities(audioPref = "eng"))
    }
}
