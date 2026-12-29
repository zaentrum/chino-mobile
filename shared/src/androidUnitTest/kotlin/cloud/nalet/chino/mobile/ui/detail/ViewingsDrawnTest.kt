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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import io.ktor.client.plugins.plugin
import io.ktor.client.plugins.HttpSend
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
import kotlin.test.assertTrue

/**
 * How many times a title was watched, and when (change 6.C27), drawn on a
 * title's page and its episode rows against a chino-api stood up in the test.
 * The titles are invented.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class ViewingsDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** What chino-api answers for the viewings; null: a server without them. */
    @Volatile private var viewings: String? = null

    /** What it answers them with once a mark was written. */
    @Volatile private var viewingsAfter: String? = null

    @Volatile private var movie = """{"id":"film","title":"Demo Film","type":"movie","year":2019,"description":"An invented story."}"""

    /** The viewings requests: path and zone. */
    private val asked = CopyOnWriteArrayList<Pair<String, String?>>()

    /** The viewings requests the app's client has its answer to. */
    private val answered = AtomicInteger()

    /** While set, the viewings are not answered. */
    @Volatile private var held: CountDownLatch? = null

    /** The show's one season. */
    @Volatile private var episodes =
        """{"id":"ep1","title":"First Episode","season_number":1,"episode_number":1,"duration_ms":2460000},""" +
            """{"id":"ep2","title":"Second Episode","season_number":1,"episode_number":2,"duration_ms":2460000}"""

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                val path = url.encodedPath
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{}}""")
                    path == "/api/v1/me/stream-token" -> json("""{"stream_token":"tok","expires_at":"2099-01-01T00:00:00Z"}""")
                    path == "/api/v1/items/film" -> json(movie)
                    path == "/api/v1/items/show" -> json("""{"id":"show","title":"Demo Show","type":"series","year":2019,"description":"An invented show."}""")
                    path == "/api/v1/series/show/episodes" -> json("""{"seasons":[{"season":1,"episodes":[$episodes]}]}""")
                    // A server with dated viewings.
                    path == "/api/v1/me/viewings/months" -> json("""{"months":[]}""")
                    path.endsWith("/viewings") -> {
                        asked += path to url.queryParameter("tz")
                        held?.await(60, TimeUnit.SECONDS)
                        viewings?.let(::json) ?: MockResponse().setResponseCode(404).setBody("404 page not found")
                    }
                    path.endsWith("/watched") -> {
                        viewings = viewingsAfter
                        MockResponse().setResponseCode(204)
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    @After
    fun tearDown() {
        held?.countDown()
        web.shutdown()
    }

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    private fun page(id: String) {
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
        c.http.plugin(HttpSend).intercept { request ->
            execute(request).also { if (it.request.url.encodedPath.endsWith("/viewings")) answered.incrementAndGet() }
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalAutoCloseGuard provides remember { AutoCloseGuard() },
            ) {
                cloud.nalet.chino.mobile.ui.theme.ChinoTheme {
                    Navigator(DetailScreen(id)) { CurrentScreen() }
                }
            }
        }
    }

    private fun shownText(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun waitForText(text: String) = compose.waitUntil(30_000) { shownText(text) }

    private fun top(text: String) = compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y

    private fun nothingSaid() =
        assertTrue(compose.onAllNodes(hasText("watched ", substring = true)).fetchSemanticsNodes().isEmpty())

    private fun openSeason() {
        compose.waitUntil(30_000) { shownText("Season 1") }
        compose.onNode(hasText("Season 1")).performScrollTo().performClick()
        waitForText("Second Episode")
    }

    /** Waits until the app has [answers] answers about the viewings, and for
     *  what they change to be drawn. */
    private fun settle(answers: Int = 1) {
        compose.waitUntil(30_000) {
            // Reading the page runs what waits on the main thread.
            compose.onAllNodes(isRoot()).fetchSemanticsNodes()
            answered.get() >= answers
        }
        compose.waitForIdle()
    }

    /** Marks by the [index]th "mark as watched" of the page, today. */
    private fun mark(index: Int) {
        compose.onAllNodes(hasContentDescription("mark as watched"))[index].performScrollTo().performClick()
        waitForText("When did you watch it?")
        compose.onNode(hasText("mark as watched")).performClick()
    }

    @Test
    fun change6C27_aMoviesPageSaysHowOftenAndOnWhichDaysBeforeItsDescription() {
        viewings = """{"count":3,"days":["2026-11-05","2026-11-05","2025-01-31"]}"""
        page("film")
        waitForText("watched 3 times")
        assertEquals(2, compose.onAllNodes(hasText("5 nov 2026")).fetchSemanticsNodes().size)
        assertTrue(top("watched 3 times") < top("31 jan 2025"))
        assertTrue(top("31 jan 2025") < top("An invented story."))
        assertEquals(listOf<Pair<String, String?>>("/api/v1/me/items/film/viewings" to TimeZone.getDefault().id), asked.toList())
    }

    @Test
    fun change6C27_aShowSaysItsRunThroughsAndEachEpisodeItsViewingsFromOneRequest() {
        viewings = """{"count":1,"days":["2026-03-02"],"episodes":{"ep1":{"count":2,"days":["2026-04-09","2026-03-02"]}}}"""
        page("show")
        waitForText("watched through once")
        openSeason()
        waitForText("watched 2 times")
        assertTrue(shownText("9 apr 2026"))
        // under the length of its episode, and only the watched one says it
        assertTrue(top("First Episode") < top("watched 2 times"))
        assertTrue(top("watched 2 times") < top("Second Episode"))
        assertEquals(1, compose.onAllNodes(hasText("watched 2 times")).fetchSemanticsNodes().size)
        assertEquals(listOf("/api/v1/me/items/show/viewings"), asked.map { it.first })
    }

    @Test
    fun change6C27_nothingIsSaidWithNoViewing() {
        viewings = """{"count":0,"days":[],"episodes":{}}"""
        page("show")
        openSeason()
        settle()
        nothingSaid()
    }

    @Test
    fun change6C27_aServerWithoutViewingsShowsThePageAndNothingMore() {
        page("film")
        waitForText("An invented story.")
        settle()
        nothingSaid()
        assertTrue(!shownText("couldn't load this title"))
    }

    @Test
    fun change6C27_theViewingsAreAskedAgainAfterAMarkAnUnmarkAndAMarkAgain() {
        viewings = """{"count":0,"days":[]}"""
        viewingsAfter = """{"count":1,"days":["2026-11-05"]}"""
        page("film")
        waitForText("An invented story.")
        settle()
        compose.onNode(hasContentDescription("mark as watched")).performScrollTo().performClick()
        waitForText("When did you watch it?")
        compose.onNode(hasText("mark as watched")).performClick()
        waitForText("watched once")

        viewingsAfter = """{"count":2,"days":["2026-11-06","2026-11-05"]}"""
        compose.onNode(hasContentDescription("mark again")).performScrollTo().performClick()
        waitForText("When did you watch it?")
        compose.onNode(hasText("mark as watched")).performClick()
        waitForText("watched 2 times")

        // Taking the mark off keeps the viewings (16.C31): asked again, and
        // the server's answer is the same.
        compose.onNode(hasContentDescription("watched")).performScrollTo().performClick()
        settle(4)
        assertTrue(shownText("watched 2 times"))
        assertEquals(4, asked.size)
    }

    @Test
    fun change6C27_anEpisodeRowsMarkAndUnmarkAskTheShowsViewingsAgain() {
        viewings = """{"count":0,"days":[],"episodes":{}}"""
        viewingsAfter = """{"count":0,"days":[],"episodes":{"ep1":{"count":1,"days":["2026-11-05"]}}}"""
        page("show")
        openSeason()
        settle()
        // the show's own mark is first, then the rows'
        mark(1)
        waitForText("watched once")
        compose.onNode(hasContentDescription("watched")).performScrollTo().performClick()
        settle(3)
        assertTrue(shownText("watched once"))
        assertEquals(List(3) { "/api/v1/me/items/show/viewings" }, asked.map { it.first })
    }

    @Test
    fun change6C27_aFileOfSeveralEpisodesSaysItsViewingsOnItsOneRow() {
        episodes =
            """{"id":"ep1","title":"First Episode","season_number":1,"episode_number":1,"covers":["ep2"],"episodeEnd":2},""" +
                """{"id":"ep2","title":"Second Episode","season_number":1,"episode_number":2,"coveredBy":"ep1"}"""
        fun both(count: Int) = """{"count":0,"days":[],"episodes":{""" +
            """"ep1":{"count":$count,"days":["2026-11-05"]},"ep2":{"count":$count,"days":["2026-11-05"]}}}"""
        viewings = both(2)
        viewingsAfter = both(3)
        page("show")
        openSeason()
        waitForText("watched 2 times")
        assertEquals(1, compose.onAllNodes(hasText("watched 2 times")).fetchSemanticsNodes().size)
        mark(1)
        waitForText("watched 3 times")
        assertEquals(2, asked.size)
    }

    @Test
    fun change6C27_viewingsThatDoNotAnswerDoNotHoldThePageBack() {
        held = CountDownLatch(1)
        page("film")
        waitForText("An invented story.")
        compose.waitUntil(30_000) { asked.isNotEmpty() }
        assertEquals(0, answered.get())
        nothingSaid()
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    private fun noAllAccounts() =
        assertTrue(compose.onAllNodes(hasText("all accounts", substring = true)).fetchSemanticsNodes().isEmpty())

    @Test
    fun change6C29_aMoviesLineStandsUnderItsOwnAndAboveTheDays() {
        viewings = """{"count":1,"days":["2026-11-05"],"all_accounts":5}"""
        page("film")
        waitForText("all accounts: 5 times")
        assertTrue(top("watched once") < top("all accounts: 5 times"))
        assertTrue(top("all accounts: 5 times") < top("5 nov 2026"))
        assertTrue(top("5 nov 2026") < top("An invented story."))
    }

    @Test
    fun change6C29_withNoViewingOfItsOwnTheLineStandsWhereThatWould() {
        viewings = """{"count":0,"days":[],"all_accounts":1}"""
        page("film")
        waitForText("all accounts: 1 time")
        assertTrue(top("all accounts: 1 time") < top("An invented story."))
        assertTrue(compose.onAllNodes(hasText("watched ", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun change6C29_aShowHasOneDecimalAndAnEpisodeNeverWatchedHereSaysItsOwnCount() {
        viewings = """{"count":0,"days":[],"episodes":{"ep1":{"count":1,"days":["2026-04-09"]}},""" +
            """"all_accounts":1,"episodes_all_accounts":{"ep1":2,"ep2":3}}"""
        page("show")
        waitForText("all accounts: 1.0 times")
        openSeason()
        waitForText("all accounts: 3 times")
        assertTrue(top("First Episode") < top("watched once"))
        assertTrue(top("watched once") < top("all accounts: 2 times"))
        assertTrue(top("all accounts: 2 times") < top("9 apr 2026"))
        assertTrue(top("9 apr 2026") < top("Second Episode"))
        assertTrue(top("Second Episode") < top("all accounts: 3 times"))
    }

    @Test
    fun change6C29_aShowWhoseNumberRoundsToNothingSaysSo() {
        viewings = """{"count":0,"days":[],"episodes":{},"all_accounts":0,"episodes_all_accounts":{}}"""
        page("show")
        waitForText("all accounts: 0.0 times")
        openSeason()
        assertEquals(1, compose.onAllNodes(hasText("all accounts", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun change6C29_aServerThatSendsNoTotalGetsNoLine() {
        viewings = """{"count":1,"days":["2026-11-05"]}"""
        page("film")
        waitForText("watched once")
        noAllAccounts()
    }

    @Test
    fun change6C29_aFileOfSeveralEpisodesSaysTheHighestTotalOfItsEpisodes() {
        episodes =
            """{"id":"ep1","title":"First Episode","season_number":1,"episode_number":1,"covers":["ep2"],"episodeEnd":2},""" +
                """{"id":"ep2","title":"Second Episode","season_number":1,"episode_number":2,"coveredBy":"ep1"}"""
        viewings = """{"count":0,"days":[],"episodes":{},"all_accounts":2.5,"episodes_all_accounts":{"ep1":2,"ep2":4}}"""
        page("show")
        waitForText("all accounts: 2.5 times")
        openSeason()
        waitForText("all accounts: 4 times")
        assertEquals(1, count("all accounts: 4 times"))
    }

    @Test
    fun change6C29_theTotalIsReadAgainAfterAMark() {
        viewings = """{"count":0,"days":[]}"""
        viewingsAfter = """{"count":1,"days":["2026-11-05"],"all_accounts":1}"""
        page("film")
        waitForText("An invented story.")
        settle()
        noAllAccounts()
        mark(0)
        waitForText("all accounts: 1 time")
    }
}
