package cloud.nalet.chino.mobile.ui.profile

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.currentTimeMillis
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
import cloud.nalet.chino.mobile.utcOffsetMillis
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The watch history page (change 16.C29, specification chino, sections 16.5.1,
 * 16.8 and 16.9) drawn against a chino-api stood up in the test: the years
 * and months with their counts, which of them open, a month read only once it
 * is expanded and in pages, the zone every request carries, the choice, and
 * the two states of section 16.8. The titles are invented.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class WatchHistoryDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    // The months of the test follow today, as the page does.
    private val now = currentTimeMillis()
    private val thisMonth = monthOf(now, utcOffsetMillis(now))
    private val thisYear = thisMonth.substringBefore('-').toInt()
    private val lastYear = thisYear - 1
    private val december = "$lastYear-12"
    private val march = "$lastYear-03"

    /** The month list each choice is answered with; a choice not in it has none. */
    @Volatile private var monthsOf: Map<String, List<Pair<String, Int>>> = mapOf(
        "all" to listOf(thisMonth to 2, december to 4, march to 75),
        "movies" to listOf(thisMonth to 1, december to 4),
        "shows" to emptyList(),
    )

    /** Months whose viewings are answered 503. */
    @Volatile private var failing = emptySet<String>()

    /** The first request for a page at offset 50 is held until this is released. */
    @Volatile private var held: java.util.concurrent.CountDownLatch? = null
    private val heldOnce = java.util.concurrent.atomic.AtomicBoolean(false)
    private val heldAnswered = java.util.concurrent.CountDownLatch(1)

    private val requests = CopyOnWriteArrayList<HttpUrl>()

    private fun viewingsOf(month: String, count: Int): List<String> = (1..count).map { n ->
        val day = ((n - 1) % 28 + 1).toString().padStart(2, '0')
        // 00:30 at +01:00: the 7th in UTC for the 8th of the viewer's day
        val at = if (n == 1) "$month-08T00:30:00+01:00" else "$month-${day}T12:00:00+01:00"
        """{"id":"f$month$n","title":"Film ${month.replace("-", "")} $n","kind":"movie","year":2019,"watched_at":"$at"}"""
    }

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                val path = request.path.orEmpty()
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{}}""")
                    url.encodedPath == "/api/v1/me/viewings/months" -> {
                        requests += url
                        val months = monthsOf[url.queryParameter("kind")].orEmpty()
                        json("""{"months":[${months.joinToString(",") { """{"month":"${it.first}","count":${it.second}}""" }}]}""")
                    }
                    url.encodedPath == "/api/v1/me/viewings" -> {
                        requests += url
                        val month = url.queryParameter("month").orEmpty()
                        val count = monthsOf[url.queryParameter("kind")].orEmpty().firstOrNull { it.first == month }?.second ?: 0
                        if (month in failing) {
                            MockResponse().setResponseCode(503)
                        } else {
                            val offset = url.queryParameter("offset")?.toInt() ?: 0
                            val limit = url.queryParameter("limit")?.toInt() ?: 60
                            val rows = viewingsOf(month, count).drop(offset).take(limit)
                            val wait = held
                            val answerLate = wait != null && offset == 50 && heldOnce.compareAndSet(false, true)
                            if (answerLate) wait!!.await(30, java.util.concurrent.TimeUnit.SECONDS)
                            json("""{"count":$count,"items":[${rows.joinToString(",")}]}""").also {
                                if (answerLate) heldAnswered.countDown()
                            }
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @After
    fun tearDown() {
        web.shutdown()
    }

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    private lateinit var nav: Navigator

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
                    id = "alex", displayName = "Alex Urban", email = "alex.urban@example.com", accessToken = "access", refreshToken = null,
                    expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalSignInLauncher provides NoSignIn) {
                cloud.nalet.chino.mobile.ui.theme.ChinoTheme {
                    Navigator(WatchHistoryScreen()) {
                        nav = it
                        CurrentScreen()
                    }
                }
            }
        }
    }

    private fun shown(text: String, substring: Boolean = false) =
        compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String, substring: Boolean = false) = compose.waitUntil(30_000) { shown(text, substring) }

    private fun heading(text: String) = compose.onNode(hasText(text) and hasClickAction())

    private fun stateOf(text: String) = heading(text).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun viewingRequests() = requests.filter { it.encodedPath == "/api/v1/me/viewings" }

    private fun monthRequests() = requests.filter { it.encodedPath == "/api/v1/me/viewings/months" }

    private val thisHeading get() = "$thisYear (2)"

    @Test
    fun change16C29_itCountsTheYearsAndMonthsAndOpensTheCurrentMonthOfTheCurrentYearAlone() {
        page()
        waitFor(thisHeading)
        // a year's total is its months added; the other year's heading is there, closed
        assertEquals(HEADING_EXPANDED, stateOf(thisHeading))
        assertEquals(HEADING_COLLAPSED, stateOf("$lastYear (79)"))
        // the current month is open and its viewings are on show; the old year's months aren't
        waitFor("Film ${thisMonth.replace("-", "")} 1", substring = true)
        assertTrue(!shown("(75)", substring = true) && !shown("(4)", substring = true))
        // the months are asked for once, with the choice and the zone; only the current month's viewings
        val m = monthRequests().also { assertEquals(1, it.size, "$it") }.single()
        assertEquals("all", m.queryParameter("kind"))
        assertEquals(TimeZone.getDefault().id, m.queryParameter("tz"))
        assertEquals(listOf(thisMonth), viewingRequests().map { it.queryParameter("month") }.distinct())
    }

    @Test
    fun change16C29_aMonthIsReadOnlyOnceItIsExpandedAndAYearOpensItsMonthsCollapsed() {
        page()
        waitFor(thisHeading)
        waitFor("Film ${thisMonth.replace("-", "")} 1", substring = true)
        heading("$lastYear (79)").performClick()
        compose.waitForIdle()
        // the year's months show, collapsed, and nothing of them was read
        assertEquals(HEADING_COLLAPSED, stateOf("${monthName(december)} (4)"))
        assertTrue(viewingRequests().none { it.queryParameter("month") == december })
        heading("${monthName(december)} (4)").performClick()
        waitFor("Film ${december.replace("-", "")} 1", substring = true)
        assertEquals(HEADING_EXPANDED, stateOf("${monthName(december)} (4)"))
        val asked = viewingRequests().single { it.queryParameter("month") == december }
        assertEquals(TimeZone.getDefault().id, asked.queryParameter("tz"))
        assertEquals("all", asked.queryParameter("kind"))
        // the third month was never opened, so it was never read
        assertTrue(viewingRequests().none { it.queryParameter("month") == march })
        // closing a month takes its viewings off the page
        heading("${monthName(december)} (4)").performClick()
        compose.waitForIdle()
        assertTrue(!shown("Film ${december.replace("-", "")} 1", substring = true))
        assertEquals(HEADING_COLLAPSED, stateOf("${monthName(december)} (4)"))
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h400dp-xhdpi")
    fun change16C29_aMonthOf75LoadsInPagesAndAllOfThemShow() {
        page()
        waitFor(thisHeading)
        val list = hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        // 400 dp high: each heading is scrolled to before it is pressed
        compose.onNode(list).performScrollToKey("year:$lastYear")
        compose.waitForIdle()
        heading("$lastYear (79)").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNode(list).performScrollToKey("month:$march")
        compose.waitForIdle()
        heading("${monthName(march)} (75)").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        // the oldest month is the list's last heading, so it stood at the window's
        // foot and its place of the first page was below it: scroll it to the top
        compose.onNode(list).performScrollToKey("month:$march")
        waitFor("Film ${march.replace("-", "")} 1", substring = true)
        compose.waitForIdle()
        fun offsets() = viewingRequests().filter { it.queryParameter("month") == march }.map { it.queryParameter("offset")?.toInt() }
        // the first page's 50 viewings push the place of the next page out of sight:
        // nothing asks for it before the person scrolls there
        assertEquals(listOf(0), offsets())
        compose.onNode(list).performScrollToKey("more:$march")
        waitFor("Film ${march.replace("-", "")} 51", substring = true)
        compose.onNode(list).performScrollToKey("$march:74")
        waitFor("Film ${march.replace("-", "")} 75", substring = true)
        assertEquals(listOf(0, 50), offsets())
        assertTrue(viewingRequests().filter { it.queryParameter("month") == march }.all { it.queryParameter("limit") == "50" })
    }

    @Test
    fun change16C29_aPageOfTheListBeforeAChoiceRoundTripIsNotAppliedToTheListAfterIt() {
        val release = java.util.concurrent.CountDownLatch(1)
        held = release
        page()
        waitFor(thisHeading)
        heading("$lastYear (79)").performClick()
        compose.waitForIdle()
        heading("${monthName(march)} (75)").performClick()
        waitFor("Film ${march.replace("-", "")} 1", substring = true)
        val list = hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        compose.onNode(list).performScrollToKey("more:$march")
        compose.waitUntil(30_000) { viewingRequests().any { it.queryParameter("offset") == "50" } }
        // while that second page is held: movies, and all again
        compose.onNode(list).performScrollToIndex(0)
        compose.onNode(hasText("movies") and hasClickAction()).performClick()
        waitFor("$thisYear (1)")
        compose.onNode(hasText("all") and hasClickAction()).performClick()
        waitFor(thisHeading)
        // March, opened on the new list, reads from its start although the old
        // list's page is still on its way
        heading("$lastYear (79)").performClick()
        compose.waitForIdle()
        heading("${monthName(march)} (75)").performClick()
        waitFor("Film ${march.replace("-", "")} 1", substring = true)
        // the old page comes: it is not for this list
        release.countDown()
        assertTrue(heldAnswered.await(30, java.util.concurrent.TimeUnit.SECONDS))
        compose.waitForIdle()
        compose.onNode(list).performScrollToKey("more:$march")
        waitFor("Film ${march.replace("-", "")} 51", substring = true)
        compose.onNode(list).performScrollToKey("$march:74")
        waitFor("Film ${march.replace("-", "")} 75", substring = true)
        val offsets = viewingRequests().filter { it.queryParameter("month") == march }.map { it.queryParameter("offset")?.toInt() }
        assertEquals(listOf(0, 50, 0, 50), offsets)
    }

    @Test
    fun change16C29_theChoiceChangesTheCountsAndAsksAgainWithTheChoiceAndTheZone() {
        page()
        waitFor(thisHeading)
        compose.onNode(hasText("movies") and hasClickAction()).performClick()
        waitFor("$thisYear (1)")
        assertEquals("movies", monthRequests().last().queryParameter("kind"))
        assertEquals(TimeZone.getDefault().id, monthRequests().last().queryParameter("tz"))
        // the page opens again by the rule, on the new list
        assertEquals(HEADING_EXPANDED, stateOf("$thisYear (1)"))
        waitFor("Film ${thisMonth.replace("-", "")} 1", substring = true)
        assertEquals("movies", viewingRequests().last().queryParameter("kind"))
    }

    @Test
    fun change16C29_aChoiceThatMatchesNothingStaysShownAndSaysSoNotNothingWatchedYet() {
        page()
        waitFor(thisHeading)
        compose.onNode(hasText("shows") and hasClickAction()).performClick()
        waitFor(NOTHING_MATCHES)
        assertTrue(!shown(NOTHING_WATCHED))
        // the choice is still there to change
        assertTrue(shown("all") && shown("movies") && shown("shows"))
        assertEquals(true, compose.onNode(hasText("shows") and hasClickAction()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        compose.onNode(hasText("all") and hasClickAction()).performClick()
        waitFor(thisHeading)
    }

    @Test
    fun change16C29_withNothingWatchedAtAllItSaysNothingWatchedYet() {
        monthsOf = mapOf("all" to emptyList())
        page()
        waitFor(NOTHING_WATCHED)
        assertTrue(shown(NOTHING_WATCHED_SENTENCE))
        assertTrue(!shown(NOTHING_MATCHES))
    }

    @Test
    fun change16C29_aMonthThatCouldntLoadKeepsTheOthersAndOffersTryAgainForThatMonthAlone() {
        failing = setOf(december)
        page()
        waitFor(thisHeading)
        waitFor("Film ${thisMonth.replace("-", "")} 1", substring = true)
        heading("$lastYear (79)").performClick()
        compose.waitForIdle()
        heading("${monthName(december)} (4)").performClick()
        waitFor(MONTH_COULDNT_LOAD)
        // the months already shown stay: this month's viewings and every heading
        assertTrue(shown("Film ${thisMonth.replace("-", "")} 1", substring = true))
        assertTrue(shown(thisHeading) && shown("${monthName(march)} (75)"))
        val before = viewingRequests().size
        failing = emptySet()
        compose.onNode(hasText("try again") and hasClickAction()).performClick()
        waitFor("Film ${december.replace("-", "")} 1", substring = true)
        assertTrue(!shown(MONTH_COULDNT_LOAD))
        // only that month was asked again
        assertEquals(listOf(december), viewingRequests().drop(before).map { it.queryParameter("month") })
    }

    @Test
    fun change16C29_theMonthListThatCouldntLoadSaysSoWithTryAgain() {
        monthsOf = emptyMap()
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(503)
        }
        page()
        waitFor(HISTORY_COULDNT_LOAD)
        assertTrue(shown("try again"))
    }

    @Test
    fun change16C29_aHeadingIsAFingerHighAndSaysItsStateAndTheTapTogglesIt() {
        page()
        waitFor(thisHeading)
        heading(thisHeading).assertHeightIsAtLeast(48.dp)
        val node = heading(thisHeading).fetchSemanticsNode().config
        assertTrue(SemanticsActions.Collapse in node)
        heading("$lastYear (79)").assertHeightIsAtLeast(48.dp)
        assertTrue(SemanticsActions.Expand in heading("$lastYear (79)").fetchSemanticsNode().config)
    }

    @Test
    fun change16C29_aRowShowsTheDayOfTheViewersZoneInABoxThenTheTitleWithItsYear() {
        page()
        waitFor("Film ${thisMonth.replace("-", "")} 1", substring = true)
        // watched at 00:30 on the 8th at +01:00 - the 7th in UTC
        assertTrue(shown("8"), "the 8th")
        assertTrue(!shown("7"), "not the 7th")
        assertTrue(shown("Film ${thisMonth.replace("-", "")} 1 2019"), "the title with its year")
    }

    @Test
    fun change16C29_aRowOpensTheTitlesPage() {
        var opened = 0
        compose.setContent {
            HistoryRow(
                item = cloud.nalet.chino.mobile.data.model.Item(id = "f1", title = "Harbour Lights", kind = "movie", year = 2019, watchedAt = "2026-11-08T00:30:00+01:00"),
                seriesTitle = null, baseUrl = "http://localhost", token = "t", onClick = { opened++ }
            )
        }
        compose.onNode(hasText("Harbour Lights 2019")).performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }
}
