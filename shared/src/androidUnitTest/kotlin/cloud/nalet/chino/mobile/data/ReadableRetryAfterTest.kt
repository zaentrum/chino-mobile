package cloud.nalet.chino.mobile.data

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.api.HttpClientFactory
import cloud.nalet.chino.mobile.data.api.SharedConnections
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.ui.addons.addonPictureClient
import cloud.nalet.chino.mobile.ui.theme.SignedAppImages
import coil3.SingletonImageLoader
import coil3.network.HttpException
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import io.ktor.client.request.get
import kotlinx.coroutines.runBlocking
import okhttp3.Request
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A Retry-After of more seconds than OkHttp can read ends no client of the app
 * (issue 92): each is answered the 503 it was sent. Without the guard OkHttp
 * throws a NumberFormatException instead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReadableRetryAfterTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application

    @Volatile private var named = "2147483648"

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(503).addHeader("Retry-After", named)
        }
        start()
    }

    private val url get() = server.url("/api/v1/me").toString()

    private val config = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino")

    @After
    fun stop() = server.shutdown()

    @Test
    fun issue92_theProbeTheSignInTheContributionsAndTheAddonPicturesClientsAreAnswered() {
        val clients = listOf(
            "probe" to HttpClientFactory.createProbe(),
            "sign-in" to HttpClientFactory.createUnauthenticated(config),
            // The API's client is on the same shared connections.
            "contributions" to HttpClientFactory.createContributions(),
            "addon pictures" to addonPictureClient(),
        )
        for (value in listOf("2147483648", "99999999999999999999")) {
            named = value
            for ((what, client) in clients) {
                assertEquals(503, runBlocking { client.get(url) }.status.value, what)
            }
        }
        clients.forEach { it.second.close() }
    }

    @Test
    fun issue92_theSharedConnectionsAreAnswered_andAReadableTimeIsLeftAsItIs() {
        val sent = listOf("120" to "120", "2147483647" to "2147483647", "2147483648" to "2147483647", "soon" to "soon")
        for ((value, read) in sent) {
            named = value
            SharedConnections.client.newCall(Request.Builder().url(url).build()).execute().use {
                assertEquals(503, it.code)
                assertEquals(read, it.header("Retry-After"))
            }
        }
    }

    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @Test
    fun issue92_theLoaderOfTheAppsPicturesIsAnswered() {
        SingletonImageLoader.reset()
        val container = AppContainer(
            buildConfig = config,
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
        )
        compose.setContent { SignedAppImages(container) }
        compose.waitForIdle()
        val request = ImageRequest.Builder(app).data(url).diskCachePolicy(CachePolicy.DISABLED).build()
        val result = runBlocking { SingletonImageLoader.get(app).execute(request) }
        val failure = (result as ErrorResult).throwable
        assertTrue(failure is HttpException && failure.response.code == 503, "$failure")
        SingletonImageLoader.reset()
    }
}
