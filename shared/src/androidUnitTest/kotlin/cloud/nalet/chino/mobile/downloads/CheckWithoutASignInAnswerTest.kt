package cloud.nalet.chino.mobile.downloads

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.downloads.DownloadedTitle
import cloud.nalet.chino.mobile.data.downloads.OwnerClaim
import cloud.nalet.chino.mobile.data.downloads.Reach
import cloud.nalet.chino.mobile.data.model.Item
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowSystemClock
import java.io.IOException
import java.time.Duration
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A job in the background that threw a renewal's failure on (issue 17): the
 * downloads' watch of the server asks, each time the server answers again,
 * which downloads the account may still watch - with the account's token,
 * renewed where it has run out. A renewal the sign-in service did not answer
 * was thrown on by that job, in the app's scope, and ended the process. It
 * is no answer of the check's now: nothing reaches the thread's
 * uncaught-exception handler, the watch lives, and it asks again the next
 * time the server answers. The app's own graph and downloads, against a
 * chino-api and a sign-in service of the test's, with one title of the
 * account's on the phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = CheckWithoutASignInAnswerTest.Host::class)
class CheckWithoutASignInAnswerTest {
    /** The app's host, as the Application is: the graph it has now. */
    class Host : Application(), AppContainerHost {
        override lateinit var container: AppContainer
    }

    private val app = RuntimeEnvironment.getApplication() as Host

    /** Whether the sign-in service answers a renewal, or drops it. */
    @Volatile
    private var signInAnswers = false

    private val renewals = AtomicInteger()

    /** The bearers the server was asked with which downloads may still be
     *  watched. */
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/config" -> json("""{"product":"chino","features":{"downloads":true}}""")
                "/token" -> {
                    renewals.incrementAndGet()
                    if (signInAnswers) {
                        json("""{"access_token":"tok-renewed","refresh_token":"refresh-renewed","expires_in":300}""")
                    } else {
                        MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    }
                }
                "/api/v1/me/available" -> {
                    asked += request.getHeader("Authorization").orEmpty().removePrefix("Bearer ")
                    json("""{"ids":["film"]}""")
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        start()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    /** What reached the thread's uncaught-exception handler: on a phone, it
     *  records the crash and ends the process. */
    private val uncaught: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())
    private var handlerBefore: Thread.UncaughtExceptionHandler? = null

    @Before
    fun setUp() {
        forgetTheEngine()
        handlerBefore = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
    }

    /** The graph the test built: its work ends with it. */
    private var graph: AppContainer? = null

    @After
    fun tearDown() {
        graph?.close()
        Thread.setDefaultUncaughtExceptionHandler(handlerBefore)
        web.shutdown()
        forgetTheEngine()
    }

    /** The downloads' engine is one for the process, and the tests share a
     *  process: this test takes a new one, and leaves none to the test after
     *  it - it would be this test's, its application gone. */
    private fun forgetTheEngine() {
        DownloadEngine::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
    }

    private fun waitFor(timeoutMs: Long = 20_000, what: () -> Boolean) {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (!what() && System.nanoTime() < end) Thread.sleep(20)
    }

    private fun Throwable.isIoFailure(): Boolean = generateSequence(this) { it.cause }.take(8).any { it is IOException }

    /** A phone with one account signed in, whose token has run out, and one
     *  title of its on the phone. */
    private fun phone(): AppContainer {
        // The phone has a connection: the server is asked at all.
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val internet = ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, internet)
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(
                    baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino",
                    tokenEndpoint = web.url("/token").toString(), userinfoEndpoint = web.url("/userinfo").toString(),
                ),
            )
            // The account as the phone keeps it, before the graph is built:
            // the graph's own store starts from what is kept then. Written
            // through the graph's store, an older value of the file could
            // reach that store after the write, and stand for a moment.
            val kept = PlatformAccountStoreFactory(app).create()
            kept.snapshotBlocking().accounts.forEach { kept.remove(it.id) }
            kept.addOrUpdate(
                Account(
                    id = "viewer", displayName = "Viewer", email = "", accessToken = "tok-run-out", refreshToken = "refresh-viewer",
                    expiresAtEpochMillis = 0, lastUsedAt = 0,
                ),
                setActive = true,
            )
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
        val engine = DownloadEngine.get(app)
        runBlocking { engine.titles.awaitReady() }
        engine.titles.put(
            DownloadedTitle(
                itemId = "film",
                item = Item(id = "film", title = "A Film", kind = "movie"),
                quality = "720p",
                server = c.serverBase,
                owners = listOf(OwnerClaim("viewer", addedAtMs = 1, checkedAtMs = 1)),
            ),
        )
        // The downloads, and their watch of the server with them.
        c.downloads
        return c
    }

    @Test
    fun issue17_theDownloadsCheckWhoseRenewalGetsNoAnswerLeavesTheAppRunningAndAsksAgain() {
        val c = phone()

        // The server answers, the sign-in service does not: the check that
        // follows has no token to ask with.
        assertEquals(Reach.Reachable, runBlocking { c.serverReach.check() })
        waitFor { renewals.get() >= 1 }
        // Time for what the renewal threw to arrive where it ends.
        waitFor(timeoutMs = 2_000) { uncaught.any { it.isIoFailure() } }

        assertTrue(renewals.get() >= 1, "the check asked for the token")
        assertEquals(emptyList(), uncaught.filter { it.isIoFailure() }, "nothing reaches the uncaught-exception handler")
        assertTrue(c.appScope.isActive, "the scope lives")
        assertEquals(emptyList(), asked.toList(), "nothing is asked without a token")
        // No answer is no lapsed sign-in.
        assertEquals("refresh-viewer", c.accountStore.snapshotBlocking().activeAccount?.refreshToken)

        // The sign-in service answers again. The next time the server is
        // found again, the same watch checks again, with the renewed token:
        // once the pause after the renewal without an answer is over, which
        // the device's clock counts.
        signInAnswers = true
        waitFor {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
            c.serverReach.report(false)
            Thread.sleep(200)
            runBlocking { c.serverReach.check() }
            Thread.sleep(300)
            asked.isNotEmpty()
        }

        assertEquals("tok-renewed", asked.firstOrNull(), "the check asks again")
        assertEquals(emptyList(), uncaught.filter { it.isIoFailure() })
    }
}
