package cloud.nalet.chino.mobile.ui.zap

import android.net.Uri
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import cloud.nalet.chino.mobile.data.play.OpenPlaySession
import cloud.nalet.chino.mobile.data.play.OpenedPlaySession
import cloud.nalet.chino.mobile.data.play.PlayBeat
import cloud.nalet.chino.mobile.data.play.PlayDevice
import cloud.nalet.chino.mobile.data.play.PlayOpenings
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.PlaySessionPort
import cloud.nalet.chino.mobile.ui.player.PlayerSession
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What Zap's player and prefetcher read through: each request signed with
 *  the visit's pass as it goes out, the bytes kept under the token's link. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ZapCacheTest {
    private val server = MockWebServer().apply {
        enqueue(MockResponse().setBody("bytes"))
        start()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val port = object : PlaySessionPort {
        override suspend fun open(body: OpenPlaySession) = OpenedPlaySession("s1", "pass-1")
        override suspend fun beat(id: String, body: PlayBeat) = Unit
        override suspend fun end(id: String) = Unit
    }
    private val play = ZapPlay(
        PlayerSession(
            open = { itemId, extraId, hidden ->
                PlaySession(port, "zap", { PlayDevice("d", "Pocket", "phone") }, "c", scope, PlayOpenings(), itemId = itemId, extraId = extraId, hidden = hidden)
            },
        ),
        streamToken = { "tok" },
    )
    private val dir = File(RuntimeEnvironment.getApplication().cacheDir, "zap-cache-test")
    private val cache = SimpleCache(dir, NoOpCacheEvictor(), StandaloneDatabaseProvider(RuntimeEnvironment.getApplication()))

    @After
    fun tearDown() {
        ZapLinks.leave(play)
        scope.cancel()
        cache.release()
        dir.deleteRecursively()
        server.shutdown()
    }

    private fun DataSource.Factory.read(url: String): String =
        DataSourceInputStream(createDataSource(), DataSpec(Uri.parse(url))).use { it.readBytes().decodeToString() }

    @Test
    fun aRequestCarriesThePassAndWhatWasFetchedIsNotFetchedAgain() {
        runBlocking { play.open("m1") }
        ZapLinks.serve(play)
        val sources = ZapMediaCache.cached(cache, "test")

        assertEquals("bytes", sources.read(server.url("/s0.m4s?stream=tok").toString()))
        assertEquals("/s0.m4s?stream=pass-1", server.takeRequest().path)

        // The same segment, as a playlist fetched with the pass names it.
        assertEquals("bytes", sources.read(server.url("/s0.m4s?stream=pass-1").toString()))
        assertEquals(1, server.requestCount)
    }
}
