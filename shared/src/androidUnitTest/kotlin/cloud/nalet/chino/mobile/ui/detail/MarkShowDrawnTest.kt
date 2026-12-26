package cloud.nalet.chino.mobile.ui.detail

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import cloud.nalet.chino.mobile.ui.player.AutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.LocalAutoCloseGuard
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals

/**
 * A show's mark is its episodes' too (change 6.C28): after the watched
 * control on a show's page, its episode rows and its first button say what
 * chino-api has now, on the page as it stands. The titles are invented.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class MarkShowDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** The show and its episodes are marked, as chino-api has them. */
    @Volatile private var marked = false

    /** While set, the second episode has no mark of its own: added since the
     *  show was marked. */
    @Volatile private var added = false

    /** While set, a mark is answered as with the catalog down: nothing is written. */
    @Volatile private var catalogDown = false

    /** While set, the episodes can't be read once a mark is written. */
    @Volatile private var episodesDown = false

    /** The episode reads it has refused. */
    private val refused = AtomicInteger()

    /** The writes of a mark it has answered. */
    private val writes = AtomicInteger()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun watchedAt() = if (marked) ""","watched_at":"2026-11-05T12:00:00Z"""" else ""

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.requestUrl?.encodedPath) {
                    "/api/config" -> json("""{"product":"chino","features":{}}""")
                    // A server with dated viewings: it marks a show's episodes with it.
                    "/api/v1/me/viewings/months" -> json("""{"months":[]}""")
                    "/api/v1/me/stream-token" -> json("""{"stream_token":"tok","expires_at":"2099-01-01T00:00:00Z"}""")
                    "/api/v1/items/show" -> json("""{"id":"show","title":"Demo Show","type":"series"${watchedAt()}}""")
                    "/api/v1/series/show/episodes" -> if (episodesDown && writes.get() > 0) {
                        refused.incrementAndGet()
                        MockResponse().setResponseCode(502)
                    } else json(
                        """{"seasons":[{"season":1,"episodes":[""" +
                            """{"id":"ep1","title":"First Episode","season_number":1,"episode_number":1,"duration_ms":2460000${watchedAt()}},""" +
                            """{"id":"ep2","title":"Second Episode","season_number":1,"episode_number":2,"duration_ms":2460000${if (added) "" else watchedAt()}}]}]}""",
                    )
                    // The second episode stopped part way, until the mark.
                    "/api/v1/me/continue-watching" -> json(
                        if (marked) """{"items":[]}"""
                        else """{"items":[{"id":"ep2","title":"Second Episode","type":"episode","parent_id":"show","season_number":1,"episode_number":2,"position_sec":600,"duration_sec":2460}]}""",
                    )
                    "/api/v1/me/items/show/watched" -> {
                        writes.incrementAndGet()
                        if (catalogDown) MockResponse().setResponseCode(502)
                        else MockResponse().setResponseCode(204).also {
                            marked = request.method == "POST"
                            added = false
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    @After
    fun tearDown() = web.shutdown()

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    private fun page() {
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
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            c.accountStore.addOrUpdate(
                Account(
                    id = "viewer", displayName = "Viewer", email = "", accessToken = "access", refreshToken = null,
                    expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalAutoCloseGuard provides remember { AutoCloseGuard() },
            ) {
                cloud.nalet.chino.mobile.ui.theme.ChinoTheme {
                    Navigator(DetailScreen("show")) { CurrentScreen() }
                }
            }
        }
        waitUntil { shownText("Season 1") }
        compose.onNode(hasText("Season 1")).performScrollTo().performClick()
        waitUntil { shownText("Second Episode") }
    }

    private fun shownText(text: String) =
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(30_000) {
        // Reading the page runs what waits on the main thread.
        compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        condition()
    }

    /** The controls that say "watched": the show's and each marked row's. */
    private fun checks() = compose.onAllNodes(hasContentDescription("watched")).fetchSemanticsNodes().size

    /** Presses the show's control, the first on the page, and answers "today". */
    private fun markShow(control: String = "mark as watched") {
        // "mark again" shows once the server has said it keeps dated viewings.
        waitUntil { compose.onAllNodes(hasContentDescription(control)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasContentDescription(control))[0].performScrollTo().performClick()
        waitUntil { shownText("When did you watch it?") }
        compose.onNode(hasText("mark as watched")).performClick()
    }

    @Test
    fun change6C28_aShowsMarkAndUnmarkShowOnItsEpisodeRowsAndFirstButton() {
        page()
        assertEquals(0, checks())
        waitUntil { shownText("resume S01E02") }

        markShow()
        waitUntil { checks() == 3 && !shownText("resume S01E02") && shownText("play S01E01") }

        compose.onAllNodes(hasContentDescription("watched"))[0].performScrollTo().performClick()
        waitUntil { checks() == 0 && shownText("resume S01E02") }
    }

    @Test
    fun change6C28_markAgainOnAShowAsksForItsRowsAgain() {
        marked = true
        added = true
        page()
        assertEquals(2, checks())
        markShow("mark again")
        waitUntil { checks() == 3 }
    }

    @Test
    fun change6C28_episodesThatCantBeReadAfterAMarkStayOnThePageAsMarked() {
        episodesDown = true
        page()
        markShow()
        // The first button has the new state: the page's read has landed.
        waitUntil { refused.get() == 1 && shownText("play S01E01") }
        compose.waitForIdle()
        assertEquals(true, shownText("Second Episode"))
        assertEquals(3, checks())
    }

    @Test
    fun change6C28_aShowsMarkTheCatalogRefusesMarksNothing() {
        catalogDown = true
        page()
        markShow()
        waitUntil { writes.get() == 1 && !shownText("When did you watch it?") && checks() == 0 }
        assertEquals(3, compose.onAllNodes(hasContentDescription("mark as watched")).fetchSemanticsNodes().size)
    }
}
