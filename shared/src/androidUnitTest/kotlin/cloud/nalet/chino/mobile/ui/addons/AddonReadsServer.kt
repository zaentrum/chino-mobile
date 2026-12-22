package cloud.nalet.chino.mobile.ui.addons

import android.app.Application
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.addons.ABOUT_SINTEL
import cloud.nalet.chino.mobile.data.addons.LIST
import cloud.nalet.chino.mobile.data.addons.LIST_ETAG
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import org.junit.After
import org.junit.Rule
import org.robolectric.RuntimeEnvironment
import java.util.Collections

/**
 * The server that answers as portal-api does and the app that reads from
 * it, for the tests of an addon's content and pictures.
 */
abstract class AddonReadsServer {
    protected val app = RuntimeEnvironment.getApplication() as Application

    @get:Rule
    val graphs = AppGraphs()
    protected val seen: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    // A picture of one dot, which the server says may be kept for an hour.
    private val dot = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==".decodeBase64()!!

    protected val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                seen += request
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{"extensions":true}}""")
                    path == "/api/portal/contributions/chino?schema=1" -> json(LIST).setHeader("ETag", LIST_ETAG)
                    path.startsWith("/api/portal/contributions/chino/sample/about?") -> json(ABOUT_SINTEL)
                    path.startsWith("/api/portal/contributions/chino/sample/pictures/") -> MockResponse()
                        .setHeader("Content-Type", "image/png")
                        .setHeader("Cache-Control", "private, max-age=3600")
                        .setBody(Buffer().write(dot))
                    // The sign-in service is down.
                    path.startsWith("/auth") -> MockResponse().setResponseCode(503)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    @After
    fun tearDown() {
        web.shutdown()
    }

    protected fun paths() = synchronized(seen) { seen.map { it.path.orEmpty() } }

    /** The app as it starts on this phone. */
    protected fun appStarts() = AppContainer(
        buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
        accountStoreFactory = PlatformAccountStoreFactory(app),
        tokenStoreFactory = PlatformTokenStoreFactory(app),
        settingsStoreFactory = PlatformSettingsStoreFactory(app),
        serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
        deviceStaticContext = emptyMap(),
    ).also { graphs.ends(it) }

    /** The app as it starts on this phone, Anna signed in with the list of
     *  what the addons add answered; her token ran out an hour ago. */
    protected fun annaWhoseTokenRanOut(): AppContainer {
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino"),
            )
        }
        val c = appStarts()
        val anna = Account(
            id = "anna", displayName = "Anna", email = "", accessToken = "tok-anna", refreshToken = "refresh-anna",
            expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
        )
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            c.accountStore.addOrUpdate(anna, setActive = true)
            c.contributions.accountChanged()
            c.contributions.read()
            // The token runs out; the list stays as answered.
            c.accountStore.addOrUpdate(anna.copy(expiresAtEpochMillis = 0), setActive = true)
        }
        return c
    }
}
