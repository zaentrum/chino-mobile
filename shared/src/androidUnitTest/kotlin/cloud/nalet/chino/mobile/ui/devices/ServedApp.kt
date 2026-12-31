package cloud.nalet.chino.mobile.ui.devices

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import cloud.nalet.chino.mobile.App
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.AndroidServerConfigStore
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.AndroidAccountStore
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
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
 *
 * The app writes what a server offers and what an account chose as it runs:
 * it has its server and account stores to itself, so that nothing it writes
 * reaches the tests that follow in the same process.
 */
internal class ServedApp(private val app: Application) {
    @Volatile var features = """{"devices":true}"""
    @Volatile var devices = HOUSEHOLD
    @Volatile var askCode = 200
    @Volatile var askBody = "{}"
    /** An ask is answered once this opens; null answers it at once. */
    @Volatile var askHeld: CountDownLatch? = null
    @Volatile var configCode = 200
    /** What the server answers to any other path; null: not found. */
    @Volatile var more: (path: String) -> MockResponse? = { null }
    /** The window as it is on a phone turned on its side. */
    var turned by mutableStateOf(false)
    /** The app laid out from right to left. */
    var rightToLeft = false

    /** The bodies of the connections asked for, and the asks. */
    val connects = CopyOnWriteArrayList<String>()
    val asks = CopyOnWriteArrayList<String>()

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/api/config" -> MockResponse()
                        .setResponseCode(configCode)
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"product":"chino","features":$features}""")
                    path == "/api/v1/me/devices/connect" -> {
                        connects += request.body.readUtf8()
                        stream()
                    }
                    path.endsWith("/ask") -> {
                        asks += "$path ${request.body.readUtf8()}"
                        askHeld?.await(30, TimeUnit.SECONDS)
                        MockResponse().setResponseCode(askCode).setBody(askBody)
                    }
                    else -> more(path) ?: MockResponse().setResponseCode(404)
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

    private var drawn by mutableStateOf<AppContainer?>(null)
    private var opened: AppContainer? = null
    private val stores = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val folder: File = Files.createTempDirectory("devices").toFile()

    private fun file(name: String) = PreferenceDataStoreFactory.create(scope = stores) { File(folder, "$name.preferences_pb") }

    /** The app, with the server and Anna's account open on it; [others] are
     *  on the phone too. */
    @OptIn(coil3.annotation.DelicateCoilApi::class)
    fun open(compose: ComposeContentTestRule, vararg others: Account): AppContainer {
        // The app sets the process's image loader as it starts.
        coil3.SingletonImageLoader.reset()
        val servers = AndroidServerConfigStore(file("server"))
        val accounts = AndroidAccountStore(file("accounts"), stores)
        val c = AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory { accounts },
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory { servers },
            deviceStaticContext = emptyMap(),
            downloadsPlatform = null,
        )
        runBlocking {
            servers.save(ServerConfig(baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino"))
            // The settings' store lives as long as the tests' process.
            c.settings.setShownOnOtherDevices(true)
            accounts.addOrUpdate(
                Account(id = "anna", displayName = "Anna", email = "anna@example.com", accessToken = "access", refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0),
                setActive = true,
            )
            others.forEach { accounts.addOrUpdate(it, setActive = false) }
        }
        opened = c
        drawn = c
        compose.setContent {
            val direction = if (rightToLeft) LayoutDirection.Rtl else LocalLayoutDirection.current
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(if (turned) Modifier.requiredSize(780.dp, 360.dp) else Modifier) { drawn?.let { App(it, NoSignIn) } }
            }
        }
        return c
    }

    /** The app taken out of the window and closed: nothing of it goes on
     *  beside the tests that follow. */
    @OptIn(coil3.annotation.DelicateCoilApi::class)
    fun shutdown(compose: ComposeContentTestRule) {
        drawn = null
        compose.waitForIdle()
        opened?.close()
        askHeld?.countDown()
        web.shutdown()
        stores.cancel()
        folder.deleteRecursively()
        coil3.SingletonImageLoader.reset()
    }

    private companion object {
        const val HEARTBEATS = 30_000
    }
}
