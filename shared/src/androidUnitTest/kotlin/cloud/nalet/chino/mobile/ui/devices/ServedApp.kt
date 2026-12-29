package cloud.nalet.chino.mobile.ui.devices

import android.app.Application
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import cloud.nalet.chino.mobile.App
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
import cloud.nalet.chino.mobile.data.devices.LAPTOP
import cloud.nalet.chino.mobile.data.devices.TABLET
import cloud.nalet.chino.mobile.data.devices.TV
import cloud.nalet.chino.mobile.data.devices.deviceData
import cloud.nalet.chino.mobile.data.devices.helloData
import cloud.nalet.chino.mobile.data.devices.playingData
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** A TV that plays, a tablet that is paused and a laptop that plays
 *  nothing. */
internal val HOUSEHOLD = listOf(
    deviceData(TV, "Living Room TV", "tv", playing = playingData()),
    deviceData(
        TABLET, "Tablet", "tablet",
        playing = playingData(session = "s-2", itemId = "item-2", title = "Sintel", code = null, state = "paused", startedAt = "2026-11-15T17:00:00Z"),
    ),
    deviceData(LAPTOP, "Laptop", "computer"),
)

/**
 * The whole app drawn against a server stood up in the test: what it offers,
 * the account's devices over a stream that stays open, and the answer to an
 * ask. The account is invented.
 */
internal class ServedApp(private val app: Application) {
    @Volatile var features = """{"devices":true}"""
    @Volatile var devices = HOUSEHOLD
    @Volatile var askCode = 200

    /** The bodies of the connections asked for, and the asks. */
    val connects = CopyOnWriteArrayList<String>()
    val asks = CopyOnWriteArrayList<String>()

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/api/config" -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"product":"chino","features":$features}""")
                    path == "/api/v1/me/devices/connect" -> {
                        connects += request.body.readUtf8()
                        stream()
                    }
                    path.endsWith("/ask") -> {
                        asks += "$path ${request.body.readUtf8()}"
                        MockResponse().setResponseCode(askCode).setBody("{}")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    /** `hello` at once, then heartbeats every two seconds. */
    private fun stream(): MockResponse {
        // As the server says it: with when it was asked, by its own clock.
        val hello = "event: hello\ndata: ${helloData(*devices.toTypedArray(), arrived = System.currentTimeMillis())}\n\n"
        return MockResponse()
            .setHeader("Content-Type", "text/event-stream")
            .setBody(hello + ": hb\n\n".repeat(HEARTBEATS))
            .throttleBody(hello.toByteArray().size.toLong(), 2, TimeUnit.SECONDS)
    }

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    /** The app, with the server and Anna's account open on it. */
    fun open(compose: ComposeContentTestRule): AppContainer {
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
            downloadsPlatform = null,
        )
        runBlocking {
            // The settings' store lives as long as the tests' process.
            c.settings.setShownOnOtherDevices(true)
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            c.accountStore.addOrUpdate(
                Account(id = "anna", displayName = "Anna", email = "anna@example.com", accessToken = "access", refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0),
                setActive = true,
            )
        }
        compose.setContent { App(c, NoSignIn) }
        opened = c
        return c
    }

    private var opened: AppContainer? = null

    fun shutdown() {
        // Nothing of this app goes on in the tests' process: its connection
        // would be asked for again and again beside the tests that follow.
        opened?.appScope?.cancel()
        web.shutdown()
    }

    private companion object {
        const val HEARTBEATS = 30_000
    }
}
