package cloud.nalet.chino.mobile.ui.player

import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.LoadingInfo
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.FixedTrackSelection
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Which failed load of a title's media is final (MediaLoading.kt): as a rule
 * of its own, and as Media3's loaders act on it against a server on this
 * machine - the player's sources, read through OkHttp as the player reads
 * them. A refused stream token (401) is on the link itself: asked again with
 * it, the server refuses it again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaLoadingTest {
    private val asked = CopyOnWriteArrayList<String>()

    /** Each request with its query. */
    private val signedAsked = CopyOnWriteArrayList<String>()

    /** A pass whose session has ended: whatever carries it is answered 410. */
    private var endedPass: String? = null

    /** The status each path answers with, else the file at it. */
    private var refused: Map<String, Int> = emptyMap()

    private val files = mapOf(
        "/master.m3u8" to "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS=\"avc1.64001f\",RESOLUTION=640x360\nvideo.m3u8\n",
        "/video.m3u8" to "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-PLAYLIST-TYPE:VOD\n" +
            "#EXTINF:4.0,\ns0.ts\n#EXTINF:4.0,\ns1.ts\n#EXT-X-ENDLIST\n",
    )

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore('?')
                asked += path
                signedAsked += request.path.orEmpty()
                if (endedPass != null && request.path.orEmpty().endsWith("stream=$endedPass")) return MockResponse().setResponseCode(410)
                refused[path]?.let { return MockResponse().setResponseCode(it) }
                return files[path]?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
            }
        }
        start()
    }

    /** The sources and periods a test opened, given back as it ends, the
     *  last opened first: their loader threads end with them. */
    private val opened = ArrayDeque<() -> Unit>()

    @After
    fun tearDown() {
        while (opened.isNotEmpty()) opened.removeLast()()
        idle(100)
        server.shutdown()
    }

    /** [source] prepared, [timeline] told its timeline. */
    private fun prepare(source: MediaSource, timeline: (Timeline) -> Unit) {
        val caller = MediaSource.MediaSourceCaller { _, t -> timeline(t) }
        source.prepareSource(caller, null, PlayerId.UNSET)
        opened.add { source.releaseSource(caller) }
    }

    private val data = OkHttpDataSource.Factory(OkHttpClient())

    private fun url(path: String) = Uri.parse(server.url("$path?stream=refused").toString())

    private fun idle(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        Thread.sleep(3)
    }

    /** Runs the player's thread until [error] says one, then half a minute
     *  more, in which a load that is not final is asked again several times:
     *  the status of the answer the player is told of. */
    private fun toldOf(error: () -> Unit): Int? {
        fun status(): Int? = try {
            error()
            null
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            e.responseCode
        }
        val until = System.nanoTime() + 20_000_000_000L
        while (status() == null && System.nanoTime() < until) idle(100)
        halfAMinute()
        return status()
    }

    private fun halfAMinute() = repeat(100) { idle(300) }

    private fun master(): Pair<MediaSource, () -> Timeline?> {
        val source = titleSources(data).createMediaSource(
            MediaItem.Builder().setUri(url("/master.m3u8")).setMimeType(MimeTypes.APPLICATION_M3U8).build(),
        )
        var timeline: Timeline? = null
        prepare(source) { timeline = it }
        return source to { timeline }
    }

    /** The title's period with its first track selected, loading from the
     *  start: the stream the player reads. */
    private fun loading(source: MediaSource, timeline: () -> Timeline?): SampleStream {
        val until = System.nanoTime() + 20_000_000_000L
        while (timeline() == null && System.nanoTime() < until) idle(10)
        val period = source.createPeriod(MediaSource.MediaPeriodId(timeline()!!.getUidOfPeriod(0)), DefaultAllocator(true, 64 * 1024), 0)
        opened.add { source.releasePeriod(period) }
        var prepared = false
        period.prepare(
            object : MediaPeriod.Callback {
                override fun onPrepared(mediaPeriod: MediaPeriod) {
                    prepared = true
                }

                override fun onContinueLoadingRequested(source: MediaPeriod) = Unit
            },
            0,
        )
        while (!prepared && System.nanoTime() < until) idle(10)
        val streams = arrayOfNulls<SampleStream>(1)
        val selections = arrayOf<ExoTrackSelection?>(FixedTrackSelection(period.trackGroups[0], 0))
        period.selectTracks(selections, BooleanArray(1), streams, BooleanArray(1), 0)
        period.continueLoading(LoadingInfo.Builder().setPlaybackPositionUs(0).build())
        return streams[0]!!
    }

    @Test
    fun aRefusedMasterIsAskedForOnce() {
        refused = mapOf("/master.m3u8" to 401)
        val (source, _) = master()
        assertEquals(401, toldOf { source.maybeThrowSourceInfoRefreshError() })
        assertEquals(listOf("/master.m3u8"), asked.toList())
    }

    @Test
    fun aRefusedPlaylistIsAskedForOnce() {
        refused = mapOf("/video.m3u8" to 401)
        val (source, _) = master()
        assertEquals(401, toldOf { source.maybeThrowSourceInfoRefreshError() })
        assertEquals(listOf("/master.m3u8", "/video.m3u8"), asked.toList())
    }

    @Test
    fun aRefusedSegmentIsAskedForOnce() {
        refused = mapOf("/s0.ts" to 401)
        val (source, timeline) = master()
        val stream = loading(source, timeline)
        assertEquals(401, toldOf { stream.maybeThrowError() })
        assertEquals(listOf("/master.m3u8", "/video.m3u8", "/s0.ts"), asked.toList())
    }

    @Test
    fun aRefusedSidecarSubtitleIsAskedForOnce() {
        refused = mapOf("/subs.vtt" to 401)
        val config = MediaItem.SubtitleConfiguration.Builder(url("/subs.vtt")).setMimeType(MimeTypes.TEXT_VTT).setLanguage("en").build()
        val source = subtitleSources(data).createMediaSource(config, C.TIME_UNSET)
        var timeline: Timeline? = null
        prepare(source) { timeline = it }
        val stream = loading(source) { timeline }
        val until = System.nanoTime() + 20_000_000_000L
        while (asked.isEmpty() && System.nanoTime() < until) idle(100)
        halfAMinute()
        // Its load error ends the subtitle: the player is told nothing.
        stream.maybeThrowError()
        assertEquals(listOf("/subs.vtt"), asked.toList())
    }

    private fun failure(status: Int, path: String, errorCount: Int, body: String = ""): LoadErrorHandlingPolicy.LoadErrorInfo {
        val spec = DataSpec(Uri.parse("https://media.example.org$path?stream=t"))
        val error = HttpDataSource.InvalidResponseCodeException(status, null, null, emptyMap(), spec, body.encodeToByteArray())
        return LoadErrorHandlingPolicy.LoadErrorInfo(LoadEventInfo(0, spec, 0), MediaLoadData(C.DATA_TYPE_MEDIA), error, errorCount)
    }

    private fun delayFor(status: Int, path: String, errorCount: Int, body: String = ""): Long =
        MediaLoadErrorPolicy().getRetryDelayMsFor(failure(status, path, errorCount, body))

    /** A rendition Media3 could set aside: one of three, none set aside yet. */
    private val threeRenditions = LoadErrorHandlingPolicy.FallbackOptions(1, 0, 3, 0)

    @Test
    fun aSegmentOfAnEndedSessionIsAskedForAgainWithTheNewPass() {
        endedPass = "refused"
        var pass = "refused"
        val signed = sessionSources(data) { it.replace("stream=refused", "stream=$pass") }
        val source = titleSources(signed) { pass = "new" }.createMediaSource(
            MediaItem.Builder().setUri(url("/master.m3u8")).setMimeType(MimeTypes.APPLICATION_M3U8).build(),
        )
        var timeline: Timeline? = null
        prepare(source) { timeline = it }
        val until = System.nanoTime() + 20_000_000_000L
        while (timeline == null && System.nanoTime() < until) idle(100)
        source.maybeThrowSourceInfoRefreshError()
        assertEquals(
            listOf("/master.m3u8?stream=refused", "/master.m3u8?stream=new"),
            signedAsked.take(2),
        )
        // The rest is signed with the new one from the start: the playlist's
        // own links carry the pass it was fetched with, or none.
        assertEquals(emptyList(), signedAsked.drop(1).filter { it.endsWith("stream=refused") })
    }

    @Test
    fun anEndedSessionIsAskedAboutAndItsRequestMadeAgain() {
        var asks = 0
        val policy = MediaLoadErrorPolicy { asks += 1 }
        assertEquals(SESSION_REFUSED_RETRY_MS, policy.getRetryDelayMsFor(failure(410, "/s0.m4s", errorCount = 1)))
        assertEquals(1, asks)
        assertNull(policy.getFallbackSelectionFor(threeRenditions, failure(410, "/s0.m4s", errorCount = 1)))
    }

    @Test
    fun aSessionTheServerCouldNotCheckIsAskedAgainAndSetsNoRenditionAside() {
        val unchecked = """{"error":"session_unchecked"}"""
        assertEquals(SESSION_UNCHECKED_RETRY_MS, delayFor(503, "/s0.m4s", errorCount = 3, body = unchecked))
        assertNull(MediaLoadErrorPolicy().getFallbackSelectionFor(threeRenditions, failure(503, "/s0.m4s", 1, unchecked)))
        // Any other 503 keeps Media3's own rule.
        assertEquals(2_000L, delayFor(503, "/s0.m4s", errorCount = 3))
        assertNotNull(MediaLoadErrorPolicy().getFallbackSelectionFor(threeRenditions, failure(503, "/s0.m4s", 1)))
    }

    @Test
    fun aRefusedTokenIsFinalAtItsFirstAnswer() {
        for (path in listOf("/master.m3u8", "/video.m3u8", "/s0.m4s", "/subs.vtt")) {
            assertEquals(C.TIME_UNSET, delayFor(401, path, errorCount = 1), path)
        }
    }

    @Test
    fun aPlaylistThatIsNotThereIsFinalASegmentStillBacksOff() {
        assertEquals(C.TIME_UNSET, delayFor(404, "/master.m3u8", errorCount = 1))
        assertEquals(2_000L, delayFor(404, "/s0.m4s", errorCount = 3))
        // Any other answer keeps Media3's own rule.
        assertNotEquals(C.TIME_UNSET, delayFor(500, "/master.m3u8", errorCount = 1))
    }
}
