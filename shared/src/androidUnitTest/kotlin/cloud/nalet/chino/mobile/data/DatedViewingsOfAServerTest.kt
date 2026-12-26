package cloud.nalet.chino.mobile.data

import android.app.Application
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * #121: the app's graph asks the connected server whether it keeps dated
 * viewings, once in each start: a server updated since is noticed at the next
 * one with the same sign-in, and another server is asked for itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatedViewingsOfAServerTest {
    @get:Rule
    val graphs = AppGraphs()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** A chino server: [months] is its status for the months of the history. */
    private class Server(@Volatile var months: Int) {
        /** The questions for the months: path with query, and the token. */
        val asked = CopyOnWriteArrayList<Pair<String, String?>>()

        val web = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.requestUrl?.encodedPath != "/api/v1/me/viewings/months") return MockResponse().setResponseCode(404)
                    asked += request.path.orEmpty() to request.getHeader("Authorization")
                    return if (months == 200) {
                        MockResponse().setHeader("Content-Type", "application/json").setBody("""{"months":[]}""")
                    } else {
                        MockResponse().setResponseCode(months)
                    }
                }
            }
            start()
        }
    }

    private val servers = mutableListOf<Server>()

    private fun server(months: Int) = Server(months).also { servers += it }

    @After
    fun tearDown() = servers.forEach { runCatching { it.web.shutdown() } }

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "", accessToken = "tok-$id", refreshToken = null,
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    private fun connect(to: Server) = runBlocking {
        PlatformServerConfigStoreFactory(app).create()
            .save(ServerConfig(baseUrl = to.web.url("/api/").toString(), issuer = to.web.url("/auth").toString(), clientId = "chino"))
    }

    /** A start of the app: a graph of its own on what the phone keeps. */
    private fun start(): AppContainer = graphs.ends(
        AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
        ),
    )

    private fun signedIn() = runBlocking {
        val kept = PlatformAccountStoreFactory(app).create()
        kept.snapshotBlocking().accounts.forEach { kept.remove(it.id) }
        kept.addOrUpdate(account("ben"))
        kept.addOrUpdate(account("anna"), setActive = true)
    }

    private fun AppContainer.ask() = runBlocking { datedViewings.check() }

    @Test
    fun issue121_anOlderServerIsAskedOnceForTheMonthsInTheViewersZone() {
        val old = server(404)
        connect(old)
        signedIn()
        val c = start()
        assertEquals(false, c.ask())
        assertEquals(false, c.ask())
        val (path, token) = old.asked.single()
        val zone = java.net.URLEncoder.encode(TimeZone.getDefault().id, "UTF-8")
        assertEquals("/api/v1/me/viewings/months?kind=all&tz=$zone", path)
        assertEquals("Bearer tok-anna", token)
    }

    @Test
    fun issue121_aServerUpdatedBetweenTwoStartsIsNoticedWithTheSameSignIn() {
        val server = server(404)
        connect(server)
        signedIn()
        val first = start()
        assertEquals(false, first.ask())
        server.months = 200
        // What the server said stands for the start that asked it.
        assertEquals(false, first.ask())
        graphs.end()
        assertEquals(true, start().ask())
        assertEquals(listOf("Bearer tok-anna", "Bearer tok-anna"), server.asked.map { it.second })
    }

    @Test
    fun issue121_anotherServerIsAskedForItself() {
        val old = server(404)
        val new = server(200)
        connect(old)
        signedIn()
        assertEquals(false, start().ask())
        graphs.end()
        connect(new)
        assertEquals(true, start().ask())
        assertEquals(1, old.asked.size)
        assertEquals(1, new.asked.size)
    }

    @Test
    fun issue121_anotherAccountOfTheSameServerIsNotAskedAgain() {
        val old = server(404)
        connect(old)
        signedIn()
        val c = start()
        assertEquals(false, c.ask())
        runBlocking { c.accountStore.setActive("ben") }
        assertEquals(false, c.ask())
        assertEquals(1, old.asked.size)
    }

    @Test
    fun issue121_aServerOutOfReachOrFailingHasSaidNothing() {
        val server = server(500)
        connect(server)
        signedIn()
        val c = start()
        assertNull(c.ask())
        server.months = 200
        assertEquals(true, c.ask())
        assertEquals(2, server.asked.size)

        graphs.end()
        val gone = server(404)
        connect(gone)
        gone.web.shutdown()
        val offline = start()
        assertNull(offline.ask())
        assertNull(offline.datedViewings.kept.value)
    }
}
