package cloud.nalet.chino.mobile.downloads

import android.app.Application
import android.net.ConnectivityManager
import android.os.Looper
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.downloads.DownloadFailure
import cloud.nalet.chino.mobile.data.downloads.DownloadedTitle
import cloud.nalet.chino.mobile.data.downloads.Owner
import cloud.nalet.chino.mobile.data.downloads.OwnerClaim
import cloud.nalet.chino.mobile.data.downloads.STOP_OWNER_AWAY
import cloud.nalet.chino.mobile.data.downloads.downloadKey
import cloud.nalet.chino.mobile.data.model.Item
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A download is the account's that asked for it (issue 102): Anna asks, the
 * server refuses her token while it works the download out, and by then Ben
 * is signed in, or she has left the phone. It is worked out with her own
 * token, renewed, and waits on the phone for her - or is not asked for any
 * more -, never as his. The app's own graph and downloads, against a
 * chino-api and a sign-in service of the test's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = DownloadKeepsItsAccountTest.Host::class)
class DownloadKeepsItsAccountTest {
    /** The app's host, as the Application is: the graph it has now. */
    class Host : Application(), AppContainerHost {
        override lateinit var container: AppContainer
    }

    private val app = RuntimeEnvironment.getApplication() as Host

    /** Every request about the title, as "path bearer", and the renewals. */
    private val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val renewals: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** The first answer about the title is held back until then. */
    private val asked = CountDownLatch(1)
    private val answer = CountDownLatch(1)

    private val master = """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=2500000,AVERAGE-BANDWIDTH=2000000,RESOLUTION=1280x720,CODECS="avc1.64001f,mp4a.40.2"
        v1/playlist.m3u8
    """.trimIndent()

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore('?')
                val bearer = request.getHeader("Authorization")?.removePrefix("Bearer ") ?: "-"
                if (path == "/token") {
                    val who = if ("refresh-ben" in request.body.readUtf8()) "ben" else "anna"
                    renewals += who
                    return json("""{"access_token":"tok-$who-renewed","refresh_token":"refresh-$who","expires_in":300}""")
                }
                if ("/items/film" in path || path.endsWith("/stream-token")) seen += "$path $bearer"
                if (path.endsWith("/play/info")) {
                    asked.countDown()
                    answer.await(WAIT_MS, TimeUnit.MILLISECONDS)
                }
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{"downloads":true}}""")
                    path.endsWith("/play/master.m3u8") -> MockResponse().setBody(master)
                    bearer == "tok-anna" -> MockResponse().setResponseCode(401)
                    path.endsWith("/play/info") -> json("""{"mode":"packaged","duration_ms":7200000}""")
                    path.endsWith("/stream-token") -> json("""{"stream_token":"stream","expires_at":"2099-01-01T00:00:00Z"}""")
                    path.endsWith("/items/film") -> json("""{"id":"film","title":"A Film","type":"movie","duration_ms":7200000}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private var graph: AppContainer? = null

    @Before
    fun setUp() = forgetTheEngine()

    @After
    fun tearDown() {
        answer.countDown()
        graph?.close()
        web.shutdown()
        forgetTheEngine()
    }

    /** The downloads' engine is one for the process: each test its own. */
    private fun forgetTheEngine() {
        DownloadEngine::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
    }

    private fun settleUntil(done: () -> Boolean) {
        val until = System.currentTimeMillis() + WAIT_MS
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(20)
        }
    }

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "", accessToken = "tok-$id", refreshToken = "refresh-$id",
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    /** Anna, signed in, and Ben on the phone; Anna has asked for the title,
     *  and the server has the request. */
    private fun annaAsks(): AppContainer {
        val c = phone()
        c.downloadStarts.start("film")
        assertTrue(asked.await(WAIT_MS, TimeUnit.MILLISECONDS), "asked for the title")
        return c
    }

    /** Anna, signed in, and Ben on the phone. */
    private fun phone(): AppContainer {
        // Room for the title: 40 GB.
        ShadowStatFs.registerStats(app.filesDir, 10_000_000, 10_000_000, 10_000_000)
        // No connection for the media: the download waits.
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(
                    baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino",
                    tokenEndpoint = web.url("/token").toString(), userinfoEndpoint = web.url("/userinfo").toString(),
                ),
            )
            val kept = PlatformAccountStoreFactory(app).create()
            kept.snapshotBlocking().accounts.forEach { kept.remove(it.id) }
            kept.addOrUpdate(account("ben"))
            kept.addOrUpdate(account("anna"), setActive = true)
        }
        val c = AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
            downloadsPlatform = AndroidDownloadsPlatform(app),
        )
        app.container = c
        graph = c
        c.downloads
        return c
    }

    /** The title on the phone, for [who], none of its media there. */
    private fun titleOf(c: AppContainer, who: String): DownloadEngine {
        val engine = DownloadEngine.get(app)
        runBlocking { engine.titles.awaitReady() }
        engine.titles.put(
            DownloadedTitle(
                itemId = "film", item = Item(id = "film", title = "A Film", kind = "movie"), quality = "720p", server = c.serverBase,
                owners = listOf(OwnerClaim(who, addedAtMs = 1, checkedAtMs = 1)), failure = DownloadFailure.NoSpace,
            ),
        )
        return engine
    }

    @Test
    fun issue102_aDownloadTriedAgainIsWorkedOutAsTheAccountThatPressed() {
        val c = phone()
        val engine = titleOf(c, "anna")
        settleUntil { c.activeOwner.value?.subject == "anna" }
        c.downloads?.retry("film")
        assertTrue(asked.await(WAIT_MS, TimeUnit.MILLISECONDS), "asked for the title")
        runBlocking { c.accountStore.setActive("ben") }
        answer.countDown()
        settleUntil { engine.starting.value.isEmpty() }

        assertTrue(engine.starting.value.isEmpty(), "worked out")
        assertTrue(seen.any { it.endsWith("/items/film tok-anna-renewed") }, "seen: $seen")
        assertTrue(seen.none { "tok-ben" in it }, "seen: $seen")
        assertEquals(listOf("anna"), engine.titles[downloadKey(c.serverBase, "film")]?.owners?.map { it.subject })
    }

    @Test
    fun issue102_aDownloadsMediaIsSignedAsTheAccountItIsForThoughAnotherIsSignedInByThen() {
        val c = phone()
        val engine = titleOf(c, "anna")
        // Hers as the request begins; his by the time its token is minted.
        runBlocking { c.accountStore.setActive("ben") }
        val media = "${c.serverBase}/v1/items/film/play/v1/seg-1.m4s".toHttpUrl()
        assertEquals("stream", engine.tokenFor(media, Owner(c.serverBase, "anna")))
        assertEquals(listOf("/api/v1/me/stream-token tok-anna", "/api/v1/me/stream-token tok-anna-renewed"), seen.toList())
    }

    @Test
    fun issue102_aDownloadRefusedAfterASwitchIsWorkedOutAndKeptForTheAccountThatAsked() {
        val c = annaAsks()
        runBlocking { c.accountStore.setActive("ben") }
        settleUntil { c.activeOwner.value?.subject == "ben" }
        answer.countDown()
        settleUntil { c.downloadStarts.workingFor("anna").isEmpty() }

        val engine = DownloadEngine.get(app)
        val key = downloadKey(c.serverBase, "film")
        assertEquals(listOf("anna"), engine.titles[key]?.owners?.map { it.subject }, "seen: $seen")
        assertNull(engine.titles[key]?.failure)
        assertEquals(listOf("anna"), renewals.toList())
        assertTrue(seen.none { "tok-ben" in it }, "seen: $seen")
        // It waits for her: nothing of it is fetched while he is signed in.
        settleUntil { engine.indexRead.value && engine.manager.downloadIndex.getDownload(key) != null }
        assertEquals(STOP_OWNER_AWAY, engine.manager.downloadIndex.getDownload(key)?.stopReason)
    }

    @Test
    fun issue102_aDownloadRefusedWhoseAccountLeftIsNotAskedForAsTheNextOne() {
        val c = annaAsks()
        runBlocking {
            c.accountStore.remove("anna")
            c.accountStore.setActive("ben")
        }
        answer.countDown()
        settleUntil { c.downloadStarts.workingFor("anna").isEmpty() }

        assertNull(DownloadEngine.get(app).titles[downloadKey(c.serverBase, "film")])
        assertEquals(1, seen.count { "/items/film" in it }, "seen: $seen")
        assertTrue(seen.none { "tok-ben" in it }, "seen: $seen")
        assertEquals(emptyList(), renewals.toList())
    }

    private companion object {
        const val WAIT_MS = 30_000L
    }
}
