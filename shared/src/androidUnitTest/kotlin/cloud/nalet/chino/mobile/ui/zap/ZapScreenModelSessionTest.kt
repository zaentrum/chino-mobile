package cloud.nalet.chino.mobile.ui.zap

import android.app.Application
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.play.SessionState
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The Zap screen's model and its visit's play session: opened as the cards
 *  stream, not while the app is hidden, ended as Zap is left. The server is
 *  stood up in the test; the account and the films are invented. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ZapScreenModelSessionTest {
    private val app = RuntimeEnvironment.getApplication() as Application

    /** Every request: its method and path, in the order it came. */
    private val asked = CopyOnWriteArrayList<String>()

    /** The feed's titles are answered once this is counted down. */
    private val feed = CountDownLatch(1)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                asked += "${request.method} $path"
                return when {
                    path == "/api/v1/me/stream-token" -> json("""{"stream_token":"t"}""")
                    path == "/api/v1/play/sessions" -> json("""{"id":"s1","stream":"pass-1","beatSeconds":30}""", 201)
                    path.startsWith("/api/v1/play/sessions/") -> MockResponse().setResponseCode(204)
                    path.startsWith("/api/v1/items?") && "type=movie" in path -> {
                        feed.await(30, TimeUnit.SECONDS)
                        json("""{"items":[{"id":"film","title":"Harbour Lights","type":"movie","duration_ms":5400000}]}""")
                    }
                    path == "/api/v1/play/packaged-ids" -> json("""{"ids":["film"]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    private fun json(body: String, status: Int = 200) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private var container: AppContainer? = null
    private var model: ZapScreenModel? = null

    @After
    fun tearDown() {
        feed.countDown()
        model?.closeSession()
        ShadowLooper.idleMainLooper()
        container?.close()
        web.shutdown()
    }

    private fun zap(): ZapScreenModel {
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino"),
            )
        }
        val c = AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
        )
        container = c
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            c.accountStore.addOrUpdate(
                Account(id = "anna", displayName = "Anna", email = "anna@example.com", accessToken = "access", refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0),
                setActive = true,
            )
        }
        return ZapScreenModel(c, Random(1)).also { model = it }
    }

    /** Waits for [done], what the main thread was given run at each look. */
    private fun waitFor(what: String, done: () -> Boolean) {
        repeat(600) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(50)
        }
        throw AssertionError("never $what; asked: ${asked.joinToString("\n")}")
    }

    /** Whatever would come of itself meanwhile, comes. */
    private fun aWhile() {
        repeat(20) {
            ShadowLooper.idleMainLooper(10, TimeUnit.SECONDS)
            Thread.sleep(20)
        }
    }

    private fun openings() = asked.count { it == "POST /api/v1/play/sessions" }

    private fun beats() = asked.count { it.endsWith("/beat") }

    @Test
    fun aVisitOpensAsItsCardsStreamAndEndsAsItIsLeft() {
        feed.countDown()
        val zap = zap()
        waitFor("showed the cards") { zap.state.value is ZapUiState.Active }
        assertEquals(1, openings())
        assertIs<SessionState.Open>(zap.playSession.value?.state?.value)

        zap.closeSession()
        waitFor("ended the session") { "DELETE /api/v1/play/sessions/s1" in asked }
    }

    @Test
    fun putAwayWhileTheFeedLoadsNothingOpensOrBeatsUntilBack() {
        val zap = zap()
        waitFor("asked for the titles") { asked.any { "type=movie" in it } }
        zap.away(true)
        feed.countDown()
        waitFor("came to the visit's session") { zap.playSession.value != null }
        aWhile()
        assertEquals(0, openings(), asked.joinToString("\n"))
        assertEquals(0, beats())

        zap.away(false)
        waitFor("opened the session") { openings() == 1 }
        waitFor("showed the cards") { zap.state.value is ZapUiState.Active }
    }

    @Test
    fun putAwayAndLeftNothingWasEverOpened() {
        val zap = zap()
        waitFor("asked for the titles") { asked.any { "type=movie" in it } }
        zap.away(true)
        feed.countDown()
        waitFor("came to the visit's session") { zap.playSession.value != null }

        zap.closeSession()
        zap.away(false)
        aWhile()

        assertEquals(0, openings(), asked.joinToString("\n"))
    }
}
