package cloud.nalet.chino.mobile.cast

import android.app.Application
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.devices.DeviceAnswer
import cloud.nalet.chino.mobile.data.devices.DeviceAsked
import cloud.nalet.chino.mobile.data.model.Item
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The phone's casting itself, with no TV: another device's asks reach it, and
 *  a title one asked for never loads after the person did something else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChinoCastAsksTest {
    private val app = RuntimeEnvironment.getApplication() as Application
    private val asked = CopyOnWriteArrayList<String>()

    /** The details of the title another device asked for come when this opens. */
    private val details = CountDownLatch(1)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val route = request.path.orEmpty().substringBefore('?')
                asked += "${request.method} $route"
                return when {
                    route == "/api/config" -> json("""{"product":"chino","features":{"devices":true}}""")
                    route == "/api/v1/me/stream-token" -> json("""{"stream_token":"t"}""")
                    route == "/api/v1/play/sessions" -> json("""{"id":"s1","stream":"pass-1","beatSeconds":30}""", 201)
                    route.startsWith("/api/v1/play/sessions/") -> MockResponse().setResponseCode(204)
                    route == "/api/v1/items/next" -> {
                        details.await(30, TimeUnit.SECONDS)
                        json("""{"id":"next","title":"High Water","type":"episode"}""")
                    }
                    route.endsWith("/subtitles") -> json("""{"subtitles":[]}""")
                    route.endsWith("/play/master.m3u8") -> MockResponse()
                        .setHeader("Content-Type", "application/vnd.apple.mpegurl")
                        .setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nv0/index.m3u8\n")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    private fun json(body: String, status: Int = 200) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private lateinit var container: AppContainer
    private val sdkTv = ChinoCast.askedTv
    private val sdkSession = ChinoCast.hasSession

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "$id@example.com", accessToken = "access", refreshToken = null,
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    @Before
    fun setUp() {
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino"),
            )
        }
        container = AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
        )
        runBlocking {
            container.accountStore.snapshotBlocking().accounts.forEach { container.accountStore.remove(it.id) }
            container.accountStore.addOrUpdate(account("anna"), setActive = true)
        }
        // The casting is one for the process: it knows this server's owner id
        // once it is another than the test before left.
        val before = ChinoCast.castOwner
        ChinoCast.attach(app, container)
        ChinoCast.hasSession = { true }
        await("knew who casts") { ChinoCast.castOwner.let { it != null && it != before } }
    }

    @After
    fun tearDown() {
        details.countDown()
        ChinoCast.stopCasting()
        ChinoCast.connectionBack()
        ChinoCast.askedTv = sdkTv
        ChinoCast.hasSession = sdkSession
        web.shutdown()
    }

    /** Waits for [done], a state, the main thread's work done meanwhile. */
    private fun await(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "never $what; asked: ${asked.joinToString("\n")}")
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    private fun ask(what: String): DeviceAnswer? {
        val ask = DeviceAsked(
            id = "a-1", from = "Alex's phone", what = what, positionSec = null, part = null,
            track = null, level = null, muted = null, cast = true, trackSaid = false,
        )
        val answer = CoroutineScope(Dispatchers.Default).async { container.askedPlayers.take(ask, "anna") { true } }
        await("answered $what") { answer.isCompleted }
        return runBlocking { answer.await() }
    }

    @Test
    fun anAskForTheCastReachesTheTvThisPhoneCastsTo() {
        val told = mutableListOf<String>()
        ChinoCast.askedTv = object : AskedTv {
            override fun connected() = true
            override fun status() = RemoteMediaStatus(
                tag = CastTag("one", null, ChinoCast.castOwner.orEmpty(), writesProgress = true, load = "l1", linksExpireAtMs = 0),
                state = RemotePlayerState.Playing,
                positionMs = 60_000,
                durationMs = 120_000,
            )
            override suspend fun play() = true
            override suspend fun pause(): Boolean {
                told += "pause"
                return true
            }
            override suspend fun seek(ms: Long) = true
            override suspend fun tracks(ids: List<Long>) = true
            override fun level(): Double? = null
            override fun muted(): Boolean? = null
            override fun turn(level: Double) = Unit
            override fun mute(quiet: Boolean) = Unit
            override fun onVolume(heard: () -> Unit): () -> Unit = {}
        }
        assertEquals(DeviceAnswer.done("playing", 60), ask("pause"))
        assertEquals(listOf("pause"), told)
        // Cut off from the TV, nothing is asked of it.
        ChinoCast.connectionCut()
        assertEquals(DeviceAnswer.notNow, ask("pause"))
        assertEquals(listOf("pause"), told)
    }

    /** Waits for [done] with the clock standing: what a title's details are
     *  given to come in cannot run out meanwhile and pass for its end. */
    private fun awaitStill(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "never $what; asked: ${asked.joinToString("\n")}")
            ShadowLooper.idleMainLooper()
            Thread.sleep(5)
        }
    }

    /** Another device asks for the next title, whose details are slow to come. */
    private fun askedForNext() {
        ChinoCast.controls.load("next")
        awaitStill("read its details") { "GET /api/v1/items/next" in asked }
        assertTrue(ChinoCast.controls.coming("next"))
    }

    private fun masters() = asked.filter { it.endsWith("/play/master.m3u8") }

    private fun itStaysAway() {
        awaitStill("dropped it") { !ChinoCast.controls.coming("next") }
        details.countDown()
        await("came to rest") { !ChinoCast.keepAliveNow() }
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        assertFalse(masters().any { "/next/" in it }, "loaded after all: ${masters()}")
    }

    @Test
    fun theTitleThePersonPickedIsTheLastLoaded() {
        askedForNext()
        val base = container.config.apiBaseUrl.trimEnd('/')
        val picked = CoroutineScope(Dispatchers.Main).async(start = CoroutineStart.UNDISPATCHED) {
            ChinoCast.load(
                CastMediaInput(
                    apiBase = base,
                    itemId = "picked",
                    phoneMasterUrl = "$base/v1/items/picked/play/master.m3u8",
                    item = Item(id = "picked", title = "Harbour Lights", kind = "movie"),
                    seriesTitle = null,
                    durationMs = 120_000,
                    startMs = 0,
                    autoplay = true,
                    sidecars = emptyList(),
                    audioLang = null,
                    audioPref = null,
                    subtitleStart = CastSubtitleStart.Auto(null),
                    writesProgress = true,
                    restart = true,
                ),
            )
        }
        // Ended by the picking itself, not by what comes of the pick.
        assertFalse(ChinoCast.controls.coming("next"))
        await("loaded what was picked") { picked.isCompleted }
        itStaysAway()
        assertTrue(masters().last().contains("/picked/"), "the loads, in order: ${masters()}")
    }

    @Test
    fun castingStoppedEndsIt() {
        askedForNext()
        ChinoCast.stopCasting()
        itStaysAway()
    }

    @Test
    fun theSessionLeftEndsIt() {
        askedForNext()
        ChinoCast.detachSession(0)
        itStaysAway()
    }

    @Test
    fun theAccountChangedEndsIt() {
        askedForNext()
        runBlocking { container.accountStore.addOrUpdate(account("ben"), setActive = true) }
        itStaysAway()
    }

    @Test
    fun anotherDevicesStopEndsIt() {
        askedForNext()
        ChinoCast.controls.stop()
        itStaysAway()
    }
}
