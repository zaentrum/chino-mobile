package cloud.nalet.chino.mobile.ui.detail

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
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
import java.time.LocalDate
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Marking as watched asks for a day (change 16.C30, specification chino,
 * sections 16.7 to 16.9), drawn on a title's page and on an episode row
 * against a chino-api stood up in the test: what is asked, what is sent, what
 * the page says when chino-api refuses the day. The titles are invented.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class MarkDayDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** What chino-api answers the watched mark with. */
    @Volatile private var markAnswer = MockResponse().setResponseCode(204)

    /** The item the page reads: a movie, marked or not. */
    @Volatile private var movie = """{"id":"film","title":"Demo Film","type":"movie","year":2019}"""

    private class Sent(val method: String, val path: String, val tz: String?, val body: String)

    private val sent = CopyOnWriteArrayList<Sent>()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                val path = url.encodedPath
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{}}""")
                    path == "/api/v1/me/stream-token" -> json("""{"stream_token":"tok","expires_at":"2099-01-01T00:00:00Z"}""")
                    // A server with dated viewings.
                    path == "/api/v1/me/viewings/months" -> json("""{"months":[]}""")
                    path == "/api/v1/items/film" -> json(movie)
                    path == "/api/v1/items/show" -> json("""{"id":"show","title":"Demo Show","type":"series","year":2019}""")
                    path == "/api/v1/series/show/episodes" ->
                        json("""{"seasons":[{"season":1,"episodes":[{"id":"ep1","title":"First Episode","season_number":1,"episode_number":1}]}]}""")
                    path.endsWith("/watched") -> {
                        sent += Sent(request.method.orEmpty(), path, url.queryParameter("tz"), request.body.readUtf8())
                        if (request.method == "POST") markAnswer else MockResponse().setResponseCode(204)
                    }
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
                    id = "alex", displayName = "Alex Urban", email = "", accessToken = "access", refreshToken = null,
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
                    Navigator(DetailScreen(id)) { CurrentScreen() }
                }
            }
        }
    }

    private fun shownText(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun shownName(name: String) = compose.onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().isNotEmpty()

    private fun waitForName(name: String) = compose.waitUntil(30_000) { shownName(name) }

    private fun waitForText(text: String) = compose.waitUntil(30_000) { shownText(text) }

    /** The title's watched action. */
    private fun pressMark() {
        waitForName("mark as watched")
        compose.onNode(hasContentDescription("mark as watched")).performScrollTo().performClick()
        waitForText(ASK)
    }

    private fun pressAction() = compose.onNode(hasText("mark as watched")).performClick()

    private fun waitForMark() = compose.waitUntil(30_000) { sent.any { it.method == "POST" } }

    @Test
    fun change16C30_markingAsksForTheDayFirstAndTodaySendsTheMarkWithNoDay() {
        page("film")
        pressMark()
        // asked, and nothing sent yet; Today is first and picked
        assertTrue(sent.isEmpty(), "sent before the answer: ${sent.map { it.path }}")
        assertTrue(shownText("Today") && shownText("choose a day") && shownText("cancel"))
        pressAction()
        waitForMark()
        // as a mark has always gone: no day, no zone, no body
        val mark = sent.single { it.method == "POST" }
        assertEquals("/api/v1/me/items/film/watched", mark.path)
        assertEquals(null, mark.tz)
        assertEquals("", mark.body)
        compose.waitUntil(30_000) { !shownText(ASK) }
        waitForName("watched")
    }

    @Test
    fun change16C30_aChosenDayIsSentWithTheViewersZone() {
        page("film")
        pressMark()
        compose.onNode(hasText("choose a day")).performClick()
        compose.onNode(hasContentDescription("Earlier day")).performClick()
        compose.waitForIdle()
        val expected = LocalDate.now().minusDays(1).toString()
        compose.onNode(hasContentDescription("Chosen day: $expected")).assertExists()
        pressAction()
        waitForMark()
        val mark = sent.single { it.method == "POST" }
        assertEquals(TimeZone.getDefault().id, mark.tz)
        assertEquals("""{"watched_on":"$expected"}""", mark.body)
    }

    @Test
    fun change16C30_aDayLaterThanTodayCannotBePicked() {
        page("film")
        pressMark()
        compose.onNode(hasText("choose a day")).performClick()
        // today is the latest: the steps forward do nothing
        compose.onNode(hasContentDescription("Later day")).assertIsNotEnabled()
        compose.onNode(hasContentDescription("Later month")).assertIsNotEnabled()
        compose.onNode(hasContentDescription("Later year")).assertIsNotEnabled()
        compose.onNode(hasContentDescription("Chosen day: ${LocalDate.now()}")).assertExists()
    }

    @Test
    fun change16C30_aDayChinoApiRefusesAsLaterThanTodayIsSaidAndTheQuestionStays() {
        markAnswer = MockResponse().setResponseCode(400).setHeader("Content-Type", "application/json")
            .setBody("""{"error":"watched_on_in_future"}""")
        page("film")
        pressMark()
        compose.onNode(hasText("choose a day")).performClick()
        compose.onNode(hasContentDescription("Earlier day")).performClick()
        pressAction()
        waitForText("A day can't be later than today.")
        // still asking, and the title is not marked
        assertTrue(shownText(ASK))
        assertTrue(shownName("mark as watched"))
        compose.onNode(hasText("cancel")).performClick()
        compose.waitUntil(30_000) { !shownText(ASK) }
        assertTrue(shownName("mark as watched"))
    }

    @Test
    fun change16C30_cancelMarksNothing() {
        page("film")
        pressMark()
        compose.onNode(hasText("cancel")).performClick()
        compose.waitUntil(30_000) { !shownText(ASK) }
        assertTrue(sent.isEmpty())
        assertTrue(shownName("mark as watched"))
    }

    @Test
    fun change16C30_takingAMarkOffAsksNothing() {
        movie = """{"id":"film","title":"Demo Film","type":"movie","year":2019,"watched_at":"2026-01-05T12:00:00Z"}"""
        page("film")
        waitForName("watched")
        compose.onNode(hasContentDescription("watched")).performScrollTo().performClick()
        compose.waitUntil(30_000) { sent.any { it.method == "DELETE" } }
        assertTrue(!shownText(ASK))
        assertTrue(sent.none { it.method == "POST" })
    }

    @Test
    fun change16C30_anEpisodeRowAsksTheSameQuestionAndSendsItsDay() {
        page("show")
        compose.waitUntil(30_000) { shownText("First Episode") || shownText("Season 1") }
        if (!shownText("First Episode")) compose.onNode(hasText("Season 1", substring = true)).performScrollTo().performClick()
        compose.waitUntil(30_000) { shownText("First Episode") }
        // the show's own mark is another button: the row's is the one named for an episode
        val marks = compose.onAllNodes(hasContentDescription("mark as watched"))
        marks.fetchSemanticsNodes().size.let { assertTrue(it >= 1) }
        marks[marks.fetchSemanticsNodes().size - 1].performScrollTo().performClick()
        waitForText(ASK)
        assertTrue(sent.isEmpty())
        compose.onNode(hasText("choose a day")).performClick()
        compose.onNode(hasContentDescription("Earlier day")).performClick()
        pressAction()
        waitForMark()
        val mark = sent.single { it.method == "POST" }
        assertEquals("/api/v1/me/items/ep1/watched", mark.path)
        assertEquals("""{"watched_on":"${LocalDate.now().minusDays(1)}"}""", mark.body)
    }

    private val marked = """{"id":"film","title":"Demo Film","type":"movie","year":2019,"watched_at":"2026-01-05T12:00:00Z"}"""

    private fun pressAgain() {
        waitForName("mark again")
        compose.onNode(hasContentDescription("mark again")).performScrollTo().performClick()
        waitForText(ASK)
    }

    @Test
    fun change16C30_markAgainIsOfferedOnlyOnAMarkedTitleBesideTheWatchedControl() {
        page("film")
        waitForName("mark as watched")
        assertTrue(!shownName("mark again"), "offered on a title that is not marked")
    }

    @Test
    fun change16C30_markAgainIsShownOnAMarkedTitleAndAsksTheSameQuestion() {
        movie = marked
        page("film")
        waitForName("watched")
        pressAgain()
        assertTrue(sent.isEmpty(), "sent before the answer: ${sent.map { it.path }}")
        assertTrue(shownText("Today") && shownText("choose a day") && shownText("cancel"))
        // the watched control is still there, still only taking the mark off
        assertTrue(shownName("watched"))
    }

    @Test
    fun change16C30_markAgainWithTodaySendsThePlainCallAndTheMarkStaysOn() {
        movie = marked
        page("film")
        waitForName("watched")
        pressAgain()
        pressAction()
        waitForMark()
        val mark = sent.single { it.method == "POST" }
        assertEquals("/api/v1/me/items/film/watched", mark.path)
        assertEquals(null, mark.tz)
        assertEquals("", mark.body)
        compose.waitUntil(30_000) { !shownText(ASK) }
        assertTrue(shownName("watched") && !shownName("mark as watched"))
        assertTrue(sent.none { it.method == "DELETE" })
    }

    @Test
    fun change16C30_markAgainWithAChosenDaySendsItsDayAndZone() {
        movie = marked
        page("film")
        waitForName("watched")
        pressAgain()
        compose.onNode(hasText("choose a day")).performClick()
        compose.onNode(hasContentDescription("Earlier day")).performClick()
        pressAction()
        waitForMark()
        val mark = sent.single { it.method == "POST" }
        assertEquals(TimeZone.getDefault().id, mark.tz)
        assertEquals("""{"watched_on":"${LocalDate.now().minusDays(1)}"}""", mark.body)
    }

    @Test
    fun change16C30_markAgainCancelChangesNothingAndARefusedDayKeepsTheMark() {
        movie = marked
        page("film")
        waitForName("watched")
        pressAgain()
        compose.onNode(hasText("cancel")).performClick()
        compose.waitUntil(30_000) { !shownText(ASK) }
        assertTrue(sent.isEmpty())
        assertTrue(shownName("watched") && shownName("mark again"))
        markAnswer = MockResponse().setResponseCode(400).setHeader("Content-Type", "application/json")
            .setBody("""{"error":"watched_on_in_future"}""")
        pressAgain()
        compose.onNode(hasText("choose a day")).performClick()
        compose.onNode(hasContentDescription("Earlier day")).performClick()
        pressAction()
        waitForText("A day can't be later than today.")
        compose.onNode(hasText("cancel")).performClick()
        compose.waitUntil(30_000) { !shownText(ASK) }
        // the title was marked before and still is
        assertTrue(shownName("watched") && !shownName("mark as watched"))
    }

    @Test
    fun change16C30_markAgainOnAnEpisodeRowAsksAndSendsForThatEpisode() {
        page("show")
        compose.waitUntil(30_000) { shownText("First Episode") || shownText("Season 1") }
        if (!shownText("First Episode")) compose.onNode(hasText("Season 1", substring = true)).performScrollTo().performClick()
        compose.waitUntil(30_000) { shownText("First Episode") }
        assertTrue(!shownName("mark again"), "offered on episodes not marked")
        // mark the episode first (its row's control is the last "mark as watched")
        val marks = compose.onAllNodes(hasContentDescription("mark as watched"))
        marks[marks.fetchSemanticsNodes().size - 1].performScrollTo().performClick()
        waitForText(ASK)
        pressAction()
        waitForMark()
        compose.waitUntil(30_000) { !shownText(ASK) }
        sent.clear()
        pressAgain()
        pressAction()
        waitForMark()
        assertEquals("/api/v1/me/items/ep1/watched", sent.single { it.method == "POST" }.path)
        compose.waitUntil(30_000) { !shownText(ASK) }
        assertTrue(shownName("mark again"))
    }

    private companion object {
        const val ASK = "When did you watch it?"
    }

    @Test
    fun change16C31_theQuestionOfAFirstMarkAndOfMarkAgainStillConfirmsWithMarkAsWatched() {
        page("film")
        pressMark()
        assertTrue(compose.onAllNodes(hasText("mark as watched") and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
        assertTrue(!shownText("change day"))
        pressAction()
        waitForMark()
        compose.waitUntil(30_000) { !shownText(ASK) }
        sent.clear()
        // marked now: mark again asks the same question, the same button
        pressAgain()
        assertTrue(compose.onAllNodes(hasText("mark as watched") and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
        assertTrue(!shownText("change day"))
    }
}
