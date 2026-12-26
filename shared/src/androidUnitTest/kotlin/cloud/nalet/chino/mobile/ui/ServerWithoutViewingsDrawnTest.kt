package cloud.nalet.chino.mobile.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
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
import cloud.nalet.chino.mobile.ui.detail.DetailScreen
import cloud.nalet.chino.mobile.ui.player.AutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.LocalAutoCloseGuard
import cloud.nalet.chino.mobile.ui.profile.HISTORY_COULDNT_LOAD
import cloud.nalet.chino.mobile.ui.profile.NOTHING_WATCHED
import cloud.nalet.chino.mobile.ui.profile.VIEWING_MENU
import cloud.nalet.chino.mobile.ui.profile.WatchHistoryScreen
import cloud.nalet.chino.mobile.ui.profile.monthName
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToIndex
import org.junit.After
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ASK = "When did you watch it?"

/**
 * #121: the app against a chino-api from before dated viewings, stood up in
 * the test - no GET /me/viewings/months, a mark is today's, a show is marked
 * alone - and against one that has not said which it is. The titles are
 * invented.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class ServerWithoutViewingsDrawnTest {
    @get:Rule(order = 0)
    val graphs = AppGraphs()

    @get:Rule(order = 1)
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** The server's status for the months of the history: 404 from one
     *  without them. */
    @Volatile private var months = 404

    /** While set, the question for the months waits for it. */
    @Volatile private var monthsHeld: CountDownLatch? = null
    private val monthsAsked = CopyOnWriteArrayList<String>()

    /** What /api/config says of a ranked history. */
    @Volatile private var ranks = false

    /** While set, the watched list waits for it. */
    @Volatile private var listHeld: CountDownLatch? = null

    /** The titles marked. The server marks what it is sent, and no more. */
    private val marked = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** While set, the episodes read after a mark's write waits for it. */
    @Volatile private var rereadHeld: CountDownLatch? = null
    private val rereading = CountDownLatch(1)

    private class Sent(val method: String, val path: String, val query: String?, val body: String)

    private val writes = CopyOnWriteArrayList<Sent>()
    private val paths = CopyOnWriteArrayList<String>()

    /** GET /me/watched of each token, newest first. */
    @Volatile private var watched: Map<String, List<String>> = mapOf(
        "anna" to listOf(
            """{"id":"film","title":"Demo Film","type":"movie","year":2019,"watched_at":"2026-11-05T12:00:00Z"}""",
            // One file, two episodes: marked together, one row.
            """{"id":"ep2","title":"Second Half","type":"episode","parent_id":"show","season_number":1,"episode_number":2,"coveredBy":"ep1","watched_at":"2026-10-02T12:00:00Z"}""",
            """{"id":"ep1","title":"First Half","type":"episode","parent_id":"show","season_number":1,"episode_number":1,"episodeEnd":2,"covers":["ep2"],"watched_at":"2026-10-02T12:00:00Z"}""",
        ),
        "ben" to listOf(
            """{"id":"other","title":"Other Film","type":"movie","year":2020,"watched_at":"2026-01-05T12:00:00Z"}""",
        ),
    )

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun missing() = MockResponse().setResponseCode(404).setBody("404 page not found")

    private fun at(id: String) = if (id in marked) ""","watched_at":"2026-11-05T12:00:00Z"""" else ""

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return missing()
                val path = url.encodedPath
                val who = request.getHeader("Authorization")?.removePrefix("Bearer tok-").orEmpty()
                paths += path
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{"history_most_watched":$ranks}}""")
                    path == "/api/v1/me/stream-token" -> json("""{"stream_token":"tok","expires_at":"2099-01-01T00:00:00Z"}""")
                    path == "/api/v1/me/viewings/months" -> {
                        monthsAsked += url.query.orEmpty()
                        monthsHeld?.await(60, TimeUnit.SECONDS)
                        when (months) {
                            200 -> json("""{"months":[{"month":"2026-11","count":1}]}""")
                            404 -> missing()
                            else -> MockResponse().setResponseCode(months)
                        }
                    }
                    path == "/api/v1/me/viewings" && months == 200 -> json(
                        """{"count":1,"items":[{"id":"film","viewing_id":1,"title":"Dated Film","type":"movie","watched_at":"2026-11-05T12:00:00Z"}]}""",
                    )
                    path == "/api/v1/me/watched" -> {
                        writes += Sent("GET", path, url.query, "")
                        listHeld?.await(60, TimeUnit.SECONDS)
                        json("""{"items":[${watched[who].orEmpty().joinToString(",")}]}""")
                    }
                    path == "/api/v1/items/film" -> json("""{"id":"film","title":"Demo Film","type":"movie","year":2019${at("film")}}""")
                    path == "/api/v1/items/show" -> json("""{"id":"show","title":"Demo Show","type":"series","year":2019${at("show")}}""")
                    path == "/api/v1/series/show/episodes" -> {
                        if (writes.any { it.method != "GET" }) {
                            rereading.countDown()
                            rereadHeld?.await(60, TimeUnit.SECONDS)
                        }
                        json(
                            """{"seasons":[{"season":1,"episodes":[""" +
                                """{"id":"ep1","title":"First Episode","season_number":1,"episode_number":1${at("ep1")}},""" +
                                """{"id":"ep2","title":"Second Episode","season_number":1,"episode_number":2${at("ep2")}}]}]}""",
                        )
                    }
                    path.endsWith("/watched") -> {
                        val id = path.removeSuffix("/watched").substringAfterLast('/')
                        writes += Sent(request.method.orEmpty(), path, url.query, request.body.readUtf8())
                        if (request.method == "POST") marked += id else marked -= id
                        MockResponse().setResponseCode(204)
                    }
                    else -> missing()
                }
            }
        }
        start()
    }

    @After
    fun tearDown() {
        monthsHeld?.countDown()
        rereadHeld?.countDown()
        listHeld?.countDown()
        web.shutdown()
    }

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    private class Away : Screen {
        @Composable
        override fun Content() {
            Box {}
        }
    }

    private lateinit var nav: Navigator
    private lateinit var container: AppContainer

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "", accessToken = "tok-$id", refreshToken = null,
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    private fun page(screen: Screen) {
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
        ).also { graphs.ends(it) }
        container = c
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            c.accountStore.addOrUpdate(account("ben"))
            c.accountStore.addOrUpdate(account("anna"), setActive = true)
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalAutoCloseGuard provides remember { AutoCloseGuard() },
            ) {
                cloud.nalet.chino.mobile.ui.theme.ChinoTheme {
                    Navigator(screen) {
                        nav = it
                        CurrentScreen()
                    }
                }
            }
        }
    }

    private fun shownText(text: String) =
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun named(name: String) = compose.onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().size

    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(30_000) {
        // Reading the page runs what waits on the main thread.
        compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        condition()
    }

    /** The first control of [name] on the page: the title's own. */
    private fun press(name: String) {
        waitUntil { named(name) > 0 }
        compose.onAllNodes(hasContentDescription(name))[0].performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun sent() = writes.filter { it.method != "GET" }

    /** The page has the server's word: nothing left to ask. */
    private fun waitForTheWord() = waitUntil { container.datedViewings.kept.value != null }

    private fun showPage() {
        page(DetailScreen("show"))
        waitUntil { shownText("Season 1") }
        compose.onNode(hasText("Season 1")).performScrollTo().performClick()
        waitUntil { shownText("Second Episode") }
        waitForTheWord()
    }

    @Test
    fun issue121_theHistoryIsTheWatchedListNewestFirstOneRowAFileWithItsMonth() {
        page(WatchHistoryScreen())
        waitUntil { shownText("Demo Film") && shownText("Demo Show") }
        // as the last released app asks it
        assertEquals(listOf("limit=60"), writes.filter { it.path == "/api/v1/me/watched" }.map { it.query }, "$paths")
        assertTrue(shownText(monthName("2026-11")) && shownText(monthName("2026-10")))
        assertTrue(shownText("S01E01–02") && shownText("First Half") && !shownText("Second Half"))
        // no choice, no heading, no menu: nothing to move or delete
        assertTrue(!shownText("movies") && !shownText("(") && named(VIEWING_MENU) == 0)
        assertTrue(!shownText(HISTORY_COULDNT_LOAD))
        // the one question that told, and no page of viewings
        assertEquals(1, monthsAsked.size)
        assertTrue("/api/v1/me/viewings" !in paths, "$paths")
    }

    @Test
    fun issue121_theHistoryIsTheOtherAccountsAfterASwitch() {
        page(WatchHistoryScreen())
        waitUntil { shownText("Demo Film") }
        runBlocking { container.accountStore.setActive("ben") }
        waitUntil { shownText("Other Film") && !shownText("Demo Film") }
        assertEquals(1, monthsAsked.size)
    }

    @Test
    fun issue121_anEmptyWatchedListSaysNothingWatchedYet() {
        watched = emptyMap()
        page(WatchHistoryScreen())
        waitUntil { shownText(NOTHING_WATCHED) }
    }

    @Test
    fun issue121_aServerThatFailsIsNotTakenForAnOlderOne() {
        months = 500
        page(WatchHistoryScreen())
        waitUntil { shownText(HISTORY_COULDNT_LOAD) }
        assertTrue("/api/v1/me/watched" !in paths, "$paths")
        months = 200
        compose.onNode(hasText("try again") and hasClickAction()).performClick()
        waitUntil { shownText("Dated Film") }
        assertTrue("/api/v1/me/watched" !in paths, "$paths")
        assertEquals(1, named(VIEWING_MENU))
    }

    @Test
    fun issue121_markingAsksNoDayAndOffersNoMarkAgain() {
        page(DetailScreen("film"))
        waitForTheWord()
        press("mark as watched")
        waitUntil { sent().isNotEmpty() && named("watched") == 1 }
        assertTrue(!shownText(ASK))
        val mark = sent().single()
        assertEquals("POST", mark.method)
        assertEquals("/api/v1/me/items/film/watched", mark.path)
        assertEquals(null, mark.query)
        assertEquals("", mark.body)
        assertEquals(0, named("mark again"))
    }

    @Test
    fun issue121_aMarkedEpisodeRowOffersNoMarkAgainAndItsMarkAsksNoDay() {
        marked += "ep1"
        showPage()
        assertEquals(1, named("watched"))
        assertEquals(0, named("mark again"))
        // the second row's control: the show's, then the first row's watched
        compose.onAllNodes(hasContentDescription("mark as watched"))[1].performScrollTo().performClick()
        waitUntil { sent().isNotEmpty() }
        assertTrue(!shownText(ASK))
        assertEquals("/api/v1/me/items/ep2/watched", sent().single().path)
    }

    @Test
    fun issue121_aShowsMarkTicksNoEpisodeRow() {
        rereadHeld = CountDownLatch(1)
        showPage()
        press("mark as watched")
        waitUntil { rereading.count == 0L }
        compose.waitForIdle()
        // the mark is taken and the page not read again yet: the show alone
        assertEquals(1, named("watched"))
        assertEquals("/api/v1/me/items/show/watched", sent().single().path)
    }

    @Test
    fun issue121_takingAShowsMarkOffLeavesItsEpisodeRowsTicked() {
        marked += listOf("show", "ep1", "ep2")
        rereadHeld = CountDownLatch(1)
        showPage()
        assertEquals(3, named("watched"))
        press("watched")
        waitUntil { rereading.count == 0L }
        compose.waitForIdle()
        assertEquals(2, named("watched"))
    }

    @Test
    fun issue121_whileTheServerHasNotSaidAMarkGoesWithNoDayAndTheServerIsAskedAgain() {
        months = 500
        page(DetailScreen("film"))
        press("mark as watched")
        waitUntil { sent().size == 1 && named("watched") == 1 }
        assertTrue(!shownText(ASK))
        assertEquals("", sent().single().body)
        assertEquals(0, named("mark again"))
        // it answers now: the next mark asks the day
        months = 200
        press("watched")
        waitUntil { sent().size == 2 && named("mark as watched") == 1 }
        press("mark as watched")
        waitUntil { shownText(ASK) }
    }

    @Test
    fun issue121_aPressBeforeTheServerHasSaidWaitsForItAndAsksTheDayWhereItKeepsOne() {
        months = 200
        monthsHeld = CountDownLatch(1)
        page(DetailScreen("film"))
        press("mark as watched")
        assertTrue(!shownText(ASK) && sent().isEmpty())
        monthsHeld!!.countDown()
        waitUntil { shownText(ASK) }
        assertTrue(sent().isEmpty())
    }

    @Test
    fun issue121_twoPressesBeforeTheServerHasSaidAreOneMark() {
        monthsHeld = CountDownLatch(1)
        page(DetailScreen("film"))
        press("mark as watched")
        press("mark as watched")
        monthsHeld!!.countDown()
        waitUntil { sent().isNotEmpty() && named("watched") == 1 }
        assertEquals(1, sent().size, "${sent().map { it.method }}")
    }

    @Test
    fun issue121_aPressIsSentThoughThePageIsLeftWhileTheServerIsAsked() {
        monthsHeld = CountDownLatch(1)
        page(DetailScreen("film"))
        press("mark as watched")
        compose.runOnUiThread { nav.replaceAll(Away()) }
        compose.waitForIdle()
        monthsHeld!!.countDown()
        waitUntil { sent().isNotEmpty() }
        assertEquals("/api/v1/me/items/film/watched", sent().single().path)
    }

    @Test
    fun issue121_aPressOfAnAccountLeftWhileTheServerIsAskedIsNotSentForTheNext() {
        monthsHeld = CountDownLatch(1)
        page(DetailScreen("film"))
        press("mark as watched")
        runBlocking { container.accountStore.setActive("ben") }
        monthsHeld!!.countDown()
        waitForTheWord()
        // what a press would still send has had its time
        repeat(20) {
            compose.waitForIdle()
            Thread.sleep(50)
        }
        assertTrue(sent().isEmpty(), "${sent().map { it.path }}")
    }

    /** Lets [millis] pass for what waits on the main thread. */
    private fun pass(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun open(screen: Screen) {
        compose.runOnUiThread { nav.replaceAll(screen) }
        compose.waitForIdle()
    }

    @Test
    fun issue121_aPressOnASilentServerIsTodaysAfterTwoSeconds() {
        monthsHeld = CountDownLatch(1)
        page(DetailScreen("film"))
        press("mark as watched")
        pass(1_500)
        assertTrue(sent().isEmpty(), "sent before the two seconds")
        pass(600)
        // Sooner than the client would give up on the held question, 8 s.
        compose.waitUntil(5_000) {
            compose.onAllNodes(isRoot()).fetchSemanticsNodes()
            sent().isNotEmpty()
        }
        assertEquals("", sent().single().body)
        assertTrue(!shownText(ASK))
    }

    @Test
    fun issue121_aPressWithTheServersNoWaitsForNothing() {
        page(DetailScreen("film"))
        waitForTheWord()
        // The server says nothing from here on.
        monthsHeld = CountDownLatch(1)
        press("mark as watched")
        waitUntil { sent().isNotEmpty() }
        assertEquals("/api/v1/me/items/film/watched", sent().single().path)
        assertEquals(1, monthsAsked.size)
    }

    @Test
    fun issue121_aPressIsTodaysWhereThePageWasLeftBeforeTheServersYes() {
        months = 200
        monthsHeld = CountDownLatch(1)
        page(DetailScreen("film"))
        press("mark as watched")
        open(Away())
        monthsHeld!!.countDown()
        waitUntil { sent().isNotEmpty() }
        assertEquals("POST", sent().single().method)
        assertEquals("", sent().single().body)
    }

    @Test
    fun issue121_aSecondPressDoesNotTakeTheFirstOnesQuestion() {
        months = 200
        monthsHeld = CountDownLatch(1)
        page(DetailScreen("show"))
        waitUntil { shownText("Season 1") }
        compose.onNode(hasText("Season 1")).performScrollTo().performClick()
        waitUntil { shownText("Second Episode") }
        // The show's, then the second row's.
        press("mark as watched")
        compose.onAllNodes(hasContentDescription("mark as watched"))[2].performScrollTo().performClick()
        compose.waitForIdle()
        monthsHeld!!.countDown()
        waitUntil { shownText(ASK) }
        compose.onNode(hasText("mark as watched")).performClick()
        waitUntil { sent().isNotEmpty() && !shownText(ASK) }
        assertEquals(listOf("/api/v1/me/items/show/watched"), sent().map { it.path })
    }

    @Test
    fun issue121_theHistoryOpenedAgainAfterAnUpdateIsByMonth() {
        page(WatchHistoryScreen())
        waitUntil { shownText("Demo Film") }
        months = 200
        open(WatchHistoryScreen())
        waitUntil { shownText("Dated Film") }
        assertEquals(true, container.datedViewings.kept.value)
    }

    @Test
    fun issue121_aTitlesPageShownAgainAfterAnUpdateOffersMarkAgain() {
        marked += "film"
        page(DetailScreen("film"))
        waitForTheWord()
        waitUntil { named("watched") == 1 }
        assertEquals(0, named("mark again"))
        months = 200
        compose.runOnUiThread { nav.push(Away()) }
        compose.waitForIdle()
        compose.runOnUiThread { nav.pop() }
        waitUntil { named("mark again") == 1 }
    }

    @Test
    fun issue121_theListStandsWhereItWasLeft() {
        watched = mapOf(
            "anna" to (1..60).map {
                val n = it.toString().padStart(3, '0')
                """{"id":"m$n","title":"Demo Row $n","type":"movie","year":2019,"watched_at":"2026-11-05T12:00:00Z"}"""
            },
        )
        page(WatchHistoryScreen())
        waitUntil { shownText("Demo Row 001") }
        // After the header, the 45th row is at 45.
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(45)
        waitUntil { shownText("Demo Row 045") }
        compose.onNode(hasText("Demo Row 045", substring = true)).performClick()
        compose.waitForIdle()
        assertTrue(!shownText("Demo Row 045"), "still on the history")
        // The list is read again on the way back, and not waited for.
        listHeld = CountDownLatch(1)
        compose.runOnUiThread { nav.pop() }
        compose.waitForIdle()
        compose.onNode(hasText("Demo Row 045", substring = true)).assertIsDisplayed()
        assertTrue(!shownText("Demo Row 001"))
        waitUntil { writes.count { it.path == "/api/v1/me/watched" } == 2 }
    }

    @Test
    fun issue121_anOlderServerThatRanksOffersNoChoiceAboveItsList() {
        ranks = true
        monthsHeld = CountDownLatch(1)
        page(WatchHistoryScreen())
        waitUntil { container.serverReach.features.value?.historyMostWatched == true }
        compose.waitForIdle()
        fun noChoice() = assertTrue(!shownText("most watched") && !shownText("by date") && !shownText("movies"))
        noChoice()
        monthsHeld!!.countDown()
        waitUntil { shownText("Demo Film") }
        noChoice()
    }

    @Test
    fun issue121_theHistoryHearsTheServerThroughTheAppsOneAnswer() {
        page(WatchHistoryScreen())
        waitUntil { shownText("Demo Film") }
        assertEquals(false, container.datedViewings.kept.value)
    }

    @Test
    fun issue121_aTitlesPageHearsTheServerThroughTheAppsOneAnswer() {
        months = 200
        marked += "film"
        page(DetailScreen("film"))
        waitUntil { named("mark again") == 1 }
        assertEquals(true, container.datedViewings.kept.value)
    }
}
