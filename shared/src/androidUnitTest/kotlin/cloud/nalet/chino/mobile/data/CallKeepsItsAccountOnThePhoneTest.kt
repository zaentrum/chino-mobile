package cloud.nalet.chino.mobile.data

import android.app.Application
import android.os.Looper
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.cast.CastMediaInput
import cloud.nalet.chino.mobile.cast.CastSubtitleStart
import cloud.nalet.chino.mobile.cast.ChinoCast
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.callsOf
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.ui.browse.BrowseQuery
import cloud.nalet.chino.mobile.ui.browse.BrowseScreenModel
import cloud.nalet.chino.mobile.ui.browse.KnownBrowse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A call belongs to the account it was made for (issue 102), with the app's
 * own graph and its own HTTP client: Anna, signed in, and Ben on the phone,
 * against a chino-api, a sign-in service and another host of the test's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallKeepsItsAccountOnThePhoneTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    /** Every request of an account, as "path bearer"; and the renewals. */
    private val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val renewals: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** The grid's page is held back until then. */
    private val asked = CountDownLatch(1)
    private val answer = CountDownLatch(1)

    /** What the other host was sent as the sign-in. */
    private val otherSaw: MutableList<String?> = Collections.synchronizedList(mutableListOf())
    private val other = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                otherSaw += request.getHeader("Authorization")
                return MockResponse().setResponseCode(401)
            }
        }
        start()
    }

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore('?')
                if (path == "/token") {
                    val who = if ("refresh-ben" in request.body.readUtf8()) "ben" else "anna"
                    renewals += who
                    return json("""{"access_token":"tok-$who-renewed","refresh_token":"refresh-$who","expires_in":300}""")
                }
                request.getHeader("Authorization")?.let { seen += "$path ${it.removePrefix("Bearer ")}" }
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{}}""")
                    path.endsWith("/stream-token") -> json("""{"stream_token":"stream","expires_at":"2099-01-01T00:00:00Z"}""")
                    path.endsWith("/v1/genres") -> json("""{"genres":["Action"]}""")
                    path.endsWith("/v1/items") -> {
                        asked.countDown()
                        answer.await(WAIT_MS, TimeUnit.MILLISECONDS)
                        json("""{"items":[{"id":"film","title":"A Film","type":"movie"}]}""")
                    }
                    path.endsWith("/v1/me/watchlists") -> MockResponse().setResponseCode(302).setHeader("Location", other.url("/lists"))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private lateinit var c: AppContainer

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "", accessToken = "tok-$id", refreshToken = "refresh-$id",
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    @Before
    fun setUp() {
        KnownBrowse.clear()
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
        c = AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
        )
    }

    @After
    fun tearDown() {
        answer.countDown()
        c.close()
        web.shutdown()
        other.shutdown()
        KnownBrowse.clear()
    }

    private fun settleUntil(done: () -> Boolean) {
        val until = System.currentTimeMillis() + WAIT_MS
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(20)
        }
    }

    @Test
    fun issue102_aRedirectToAnotherHostNeverCarriesATokenNorARenewedOne() {
        val refused = assertIs<ApiStatusException>(runBlocking { runCatching { c.chinoApi.listWatchlists() } }.exceptionOrNull())
        assertEquals(401, refused.status)
        assertTrue(otherSaw.isNotEmpty(), "the redirect was followed")
        assertTrue(otherSaw.all { it == null }, "the other host was sent $otherSaw")
    }

    @Test
    fun issue102_aCallForAnAccountThatLeftThePhoneIsNotSentAtAll() {
        val refused = runBlocking {
            c.accountStore.remove("anna")
            withContext(callsOf("anna")) { runCatching { c.chinoApi.listGenres() } }
        }.exceptionOrNull()
        assertEquals(false, assertIs<ApiStatusException>(refused).answered)
        assertEquals(0, web.requestCount)
    }

    /** The account casting holds for the one signed in, told by the store on
     *  a thread of its own. */
    private fun knownToCasting(): Any? =
        ChinoCast::class.java.getDeclaredField("activeAccountId").apply { isAccessible = true }.get(ChinoCast)

    @Test
    fun issue102_aTitleCastIsSignedForTheAccountThatPressedThoughAnotherIsSignedInByThen() {
        ChinoCast.attach(app, c)
        val session = ChinoCast.hasSession
        ChinoCast.hasSession = { true }
        val press = CoroutineScope(Dispatchers.Unconfined)
        try {
            settleUntil { knownToCasting() == "anna" }
            assertEquals("anna", knownToCasting())
            val load = press.async {
                ChinoCast.load(
                    CastMediaInput(
                        apiBase = c.serverBase, itemId = "film", phoneMasterUrl = "${c.serverBase}/v1/items/film/play/master.m3u8",
                        item = null, seriesTitle = null, durationMs = 60_000, startMs = 0, autoplay = true, sidecars = emptyList(),
                        subtitleStart = CastSubtitleStart.Off, writesProgress = false,
                    ),
                )
            }
            // The press waits for the main thread; Ben is signed in first.
            runBlocking { c.accountStore.setActive("ben") }
            settleUntil { load.isCompleted }
            assertTrue(load.isCompleted, "seen: $seen")
            assertEquals(listOf("/api/v1/me/stream-token tok-anna"), seen.filter { "/stream-token" in it })
            // Its play session too: never one of the account signed in by then.
            assertEquals(listOf("/api/v1/play/sessions tok-anna"), seen.filter { "/play/sessions" in it })
        } finally {
            press.cancel()
            ChinoCast.hasSession = session
            // With no TV the load fails, and casting is one per process: its
            // warning would stand on the pages later tests draw.
            ChinoCast.dismissFailure()
        }
    }

    @Test
    fun issue102_aGridsPageIsKeptForTheAccountItWasAskedFor() {
        val model = BrowseScreenModel(c, "movie")
        settleUntil { asked.count == 0L }
        runBlocking { c.accountStore.setActive("ben") }
        answer.countDown()
        settleUntil { !model.state.value.loading }

        val base = c.config.apiBaseUrl
        assertNull(KnownBrowse.list("$base|ben", "movie", BrowseQuery()))
        assertNotNull(KnownBrowse.list("$base|anna", "movie", BrowseQuery()))
        assertTrue(seen.none { it.endsWith("/v1/items tok-ben") }, "seen: $seen")
    }

    private companion object {
        const val WAIT_MS = 30_000L
    }
}
