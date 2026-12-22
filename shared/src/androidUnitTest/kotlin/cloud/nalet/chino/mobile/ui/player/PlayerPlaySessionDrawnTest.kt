package cloud.nalet.chino.mobile.ui.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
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
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The player and its play session (the specification, "A play session", and
 * chino 17.10.1): the session opens before anything is streamed and signs
 * what is, it ends as the player is left, the limit of streams and a stop by
 * an admin are said where the player is, and a server without sessions plays
 * as before. The player is drawn whole against a server stood up in the
 * test; the account, the film and the screens are invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerPlaySessionDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** Every request: its method, path and query, in the order it came. */
    private val asked = CopyOnWriteArrayList<String>()

    /** What each beat said. */
    private val beats = CopyOnWriteArrayList<String>()

    /** What opening a session answers, one after the other; then the last. */
    private val openings = java.util.concurrent.LinkedBlockingDeque<MockResponse>()

    @Volatile private var lastOpening = opened("s1", "pass-1")

    /** The master and a beat: what the server says of the session. */
    @Volatile private var master: () -> MockResponse = { MockResponse().setResponseCode(404) }

    @Volatile private var beat: () -> MockResponse = { MockResponse().setResponseCode(204) }

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                asked += "${request.method} $path"
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{}}""")
                    path == "/api/v1/me/stream-token" -> json("""{"stream_token":"t"}""")
                    path == "/api/v1/play/sessions" -> openings.poll() ?: lastOpening
                    path.endsWith("/beat") -> beat().also { beats += request.body.readUtf8() }
                    path.startsWith("/api/v1/play/sessions/") -> MockResponse().setResponseCode(204)
                    path == "/api/v1/items/film" -> json("""{"id":"film","title":"Harbour Lights","type":"movie","year":2012}""")
                    path.startsWith("/api/v1/items/film/play/master.m3u8") -> master()
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    private fun json(body: String, status: Int = 200) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private fun opened(id: String, pass: String, beatSeconds: Int = 30) =
        json("""{"id":"$id","stream":"$pass","beatSeconds":$beatSeconds}""", 201)

    private fun elsewhere() = json(
        """{"error":"too_many_streams","maxStreams":1,"sessions":[{"id":"other",""" +
            """"device":{"name":"Living Room TV","kind":"tv"},"title":"Harbour Lights (2012)",""" +
            """"state":"playing","startedAt":"2026-11-15T18:42:00Z"}]}""",
        409,
    )

    private val containers = mutableListOf<AppContainer>()

    @After
    fun tearDown() {
        containers.forEach { it.close() }
        web.shutdown()
    }

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    /** What the player is opened over. */
    private class Under : Screen {
        @Composable
        override fun Content() = Text("under the player")
    }

    private lateinit var nav: Navigator

    private fun openPlayer() {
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
        containers += c
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            c.accountStore.addOrUpdate(
                Account(id = "anna", displayName = "Anna", email = "anna@example.com", accessToken = "access", refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0),
                setActive = true,
            )
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalAutoCloseGuard provides remember { AutoCloseGuard() },
            ) {
                ChinoTheme {
                    Navigator(Under()) {
                        nav = it
                        CurrentScreen()
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread { nav.push(PlayerScreen(itemId = "film", fromStart = true)) }
    }

    /** Waits for [done], the test's clock moved on at each look. */
    private fun waitFor(what: String, done: () -> Boolean) {
        try {
            compose.waitUntil(30_000) {
                compose.mainClock.advanceTimeBy(250)
                org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
                done()
            }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("never $what; asked: ${asked.joinToString("\n")}", e)
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun press(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
    }

    private fun openingsAsked() = asked.count { it == "POST /api/v1/play/sessions" }

    private fun masters() = asked.filter { it.startsWith("GET /api/v1/items/film/play/master.m3u8") }

    @Test
    fun theSessionOpensBeforeTheStreamWhichCarriesItsPassAndEndsAsThePlayerIsLeft() {
        openPlayer()
        waitFor("asked for the master") { masters().isNotEmpty() }
        assertTrue(asked.indexOf("POST /api/v1/play/sessions") in 0 until asked.indexOf(masters().first()), asked.joinToString("\n"))
        assertTrue("stream=pass-1" in masters().first(), masters().first())

        compose.runOnUiThread { nav.pop() }
        waitFor("ended the session") { "DELETE /api/v1/play/sessions/s1" in asked }
    }

    @Test
    fun atTheLimitNothingIsStreamedUntilOneStreamIsStopped() {
        openings += elsewhere()
        openPlayer()
        waitFor("said where it plays") { shows("playing elsewhere") }
        assertTrue(shows("This account plays on 1 device at a time, and it is playing."))
        assertTrue(shows("Living Room TV"))
        assertEquals(emptyList(), masters())

        press("stop")
        waitFor("asked for the master") { masters().isNotEmpty() }
        assertTrue("DELETE /api/v1/play/sessions/other" in asked)
        assertEquals(2, openingsAsked())
        assertTrue("stream=pass-1" in masters().first(), masters().first())
        assertTrue(!shows("playing elsewhere"))
    }

    @Test
    fun eachStopSaysWhichStreamItStopsAndTheFocusStartsAndReturnsToCancel() {
        val tv = """{"id":"other","device":{"name":"Living Room TV","kind":"tv"},"title":"Harbour Lights (2012)",""" +
            """"state":"playing","startedAt":"2026-11-15T18:42:00Z"}"""
        val desk = """{"id":"desk","device":{"name":"Desk","kind":"computer"},"title":"The Long Pier",""" +
            """"state":"paused","startedAt":"2026-11-15T18:50:00Z"}"""
        openings += json("""{"error":"too_many_streams","maxStreams":1,"sessions":[$tv,$desk]}""", 409)
        openings += json("""{"error":"too_many_streams","maxStreams":1,"sessions":[$desk]}""", 409)
        openPlayer()
        waitFor("said where it plays") { shows("playing elsewhere") }
        val cancel = hasText("cancel") and hasClickAction()
        val stopTv = hasContentDescription("stop: Living Room TV, Harbour Lights (2012)") and hasClickAction()

        compose.onNode(cancel).assertIsFocused()
        compose.onNode(hasContentDescription("stop: Desk, The Long Pier") and hasClickAction()).assertExists()
        compose.onNode(stopTv).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNode(stopTv).performClick()

        waitFor("listed one stream") { compose.onAllNodes(stopTv).fetchSemanticsNodes().isEmpty() }
        compose.waitForIdle()
        compose.onNode(cancel).assertIsFocused()
    }

    @Test
    fun cancelAtTheLimitLeavesThePlayerAndStopsNothing() {
        openings += elsewhere()
        openPlayer()
        waitFor("said where it plays") { shows("playing elsewhere") }

        press("cancel")
        waitFor("left the player") { shows("under the player") }
        assertTrue(asked.none { it.startsWith("DELETE") }, asked.joinToString("\n"))
        assertEquals(emptyList(), masters())
    }

    @Test
    fun aStreamAnAdminStoppedSaysSoAndStartsNothingAgain() {
        master = { MockResponse().setResponseCode(410) }
        beat = { json("""{"error":"session_ended","by":"admin","name":"Alex Urban"}""", 410) }
        openPlayer()

        waitFor("said it was stopped") { shows("this stream was stopped") }
        assertTrue(shows("Alex Urban, an admin of this server, stopped it."))
        assertEquals(1, openingsAsked())

        press("back")
        waitFor("left the player") { shows("under the player") }
        assertEquals(1, openingsAsked())
    }

    @Test
    fun aSessionTheServerCouldNotCheckIsAskedAgainAtTheSameQualityAndIsNoFailure() {
        master = { json("""{"error":"session_unchecked"}""", 503).setHeader("Retry-After", "1") }
        openPlayer()

        waitFor("asked again and again") { masters().size >= 12 }

        assertEquals(1, masters().distinct().size, masters().joinToString("\n"))
        assertTrue(!shows("try again") && !shows("couldn't play this title"))
    }

    @Test
    fun theErrorPanelSaysPausedNotPlaying() {
        lastOpening = opened("s1", "pass-1", beatSeconds = 5)
        master = { MockResponse().setResponseCode(500) }
        openPlayer()
        waitFor("said it failed") { shows("try again") }

        val before = beats.size
        waitFor("beat again") { beats.size > before + 1 }

        assertTrue("\"state\":\"paused\"" in beats.last(), beats.joinToString("\n"))
    }

    @Test
    fun aServerWithoutSessionsPlaysWithTheAccountsStreamTokenAsBefore() {
        lastOpening = MockResponse().setResponseCode(404)
        openPlayer()
        waitFor("asked for the master") { masters().isNotEmpty() }
        assertTrue("stream=t" in masters().first(), masters().first())

        compose.runOnUiThread { nav.pop() }
        waitFor("left the player") { shows("under the player") }
        assertTrue(asked.none { it.contains("/beat") || it.startsWith("DELETE") }, asked.joinToString("\n"))
    }
}
