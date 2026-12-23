package cloud.nalet.chino.mobile.ui.profile

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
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
import cloud.nalet.chino.mobile.waitUntilIdle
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
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "most watched" on the watch history's page (change 16.C32, specification
 * chino, section 16.5.1), drawn against a chino-api stood up in the test. The
 * titles are invented.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class MostWatchedHistoryDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** What /api/config says of the feature. */
    @Volatile private var offered = true

    /** /api/config is answered once this is counted down. */
    @Volatile private var configHold: CountDownLatch? = null

    /** The titles of the ranking, in the server's order. */
    @Volatile private var ranking = listOf(
        title("m1", "movie", "Paper Lantern", "3", "2026-11-05T21:00:00+01:00"),
        title("s1", "series", "Tin Harbour", "1.5", "2026-01-02T00:10:00+01:00"),
        title("m2", "movie", "Quiet Ferry", "1", "2025-12-30T20:00:00+01:00"),
    )

    /** A period with nothing in it. */
    @Volatile private var emptyPeriod: String? = null

    /** The requests for a page from this offset on fail, while set. */
    @Volatile private var failFrom: Int? = null

    private class Asked(val period: String?, val kind: String?, val tz: String?, val limit: String?, val offset: String?)

    private val asked = CopyOnWriteArrayList<Asked>()
    private val paths = CopyOnWriteArrayList<String>()

    private fun title(id: String, type: String, name: String, times: String, last: String) =
        """{"id":"$id","type":"$type","title":"$name","year":2019,"times_watched":$times,"last_watched_at":"$last"}"""

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                paths += url.encodedPath
                return when (url.encodedPath) {
                    "/api/config" -> {
                        configHold?.await(30, TimeUnit.SECONDS)
                        json("""{"product":"chino","features":{"history_most_watched":$offered}}""")
                    }
                    "/api/v1/me/viewings/months" -> json("""{"months":[]}""")
                    "/api/v1/me/viewings/most-watched" -> {
                        val q = Asked(
                            url.queryParameter("period"), url.queryParameter("kind"), url.queryParameter("tz"),
                            url.queryParameter("limit"), url.queryParameter("offset"),
                        )
                        asked += q
                        val from = q.offset!!.toInt()
                        if (failFrom.let { it != null && from >= it }) return MockResponse().setResponseCode(500)
                        val all = if (q.period == emptyPeriod) emptyList() else ranking
                        json("""{"count":${all.size},"items":[${all.drop(from).take(q.limit!!.toInt()).joinToString(",")}]}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    @After
    fun tearDown() {
        configHold?.countDown()
        web.shutdown()
    }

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
                    Navigator(WatchHistoryScreen()) { CurrentScreen() }
                }
            }
        }
    }

    private fun shown(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String) = compose.waitUntil(30_000) { shown(text) }

    private val list = hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    private fun chip(label: String) = compose.onNode(hasText(label) and hasClickAction())

    private fun press(label: String) {
        compose.onNode(list).performScrollToIndex(0)
        chip(label).performClick()
        compose.waitForIdle()
    }

    private fun mostWatched() {
        page()
        waitFor("most watched")
        press("most watched")
    }

    private fun row(vararg texts: String) =
        compose.onNode(texts.map { hasText(it, substring = true) }.reduce { a, b -> a and b } and hasClickAction())

    @Test
    fun change16C32_byDateWhenThePageOpensAndMostWatchedListsEachTitleWithItsNumberAndLastDay() {
        page()
        waitFor("most watched")
        waitFor(NOTHING_WATCHED)
        chip("by date").assertIsSelected()
        assertTrue(!shown("all time") && asked.isEmpty())
        press("most watched")
        waitFor("Quiet Ferry")
        chip("most watched").assertIsSelected()
        chip("all time").assertIsSelected()
        val q = asked.single()
        assertEquals(listOf("all_time", "all", TimeZone.getDefault().id, "60", "0"), listOf(q.period, q.kind, q.tz, q.limit, q.offset))
        row("Paper Lantern 2019", "3 times", "last 5 nov 2026").assertExists()
        row("Tin Harbour 2019", "1.5 times", "last 2 jan 2026").assertExists()
        row("Quiet Ferry 2019", "1 time", "last 30 dec 2025").assertExists()
        press("by date")
        waitFor(NOTHING_WATCHED)
        assertTrue(!shown("Paper Lantern") && !shown("all time"))
    }

    @Test
    fun change16C32_thePeriodAndTheChoiceAreAskedForAndOneWithNothingSaysSo() {
        emptyPeriod = "last_year"
        mostWatched()
        press("shows")
        press("this year")
        compose.waitUntilIdle(30_000) { asked.any { it.period == "this_year" && it.kind == "shows" } }
        press("last year")
        waitFor(NOTHING_MATCHES)
        assertTrue(asked.any { it.period == "last_year" && it.kind == "shows" })
        assertTrue(!shown("Paper Lantern") && !shown(NOTHING_WATCHED))
    }

    @Test
    fun change16C32_theListLoadsInPagesAndComingBackToAChoiceStartsItAtTheTop() {
        ranking = (0..60).map { title("m$it", "movie", "Reel $it", "1", "2026-11-05T21:00:00+01:00") }
        mostWatched()
        waitFor("Reel 0 ")
        for ((away, back) in listOf("this year" to "all time", "movies" to "all", "by date" to "most watched")) {
            compose.onNode(list).performScrollToKey("ranked:more")
            compose.waitUntil(30_000) { runCatching { compose.onNode(list).performScrollToKey("ranked:m60") }.isSuccess }
            assertEquals("60", asked.last().offset)
            val left = asked.size
            press(away)
            // The other list's request may still be on its way: it is not counted below.
            if (away != "by date") compose.waitUntilIdle(30_000) { asked.size > left }
            val before = asked.size
            press(back)
            compose.waitUntilIdle(30_000) { asked.size > before }
            waitFor("Reel 0 ")
            assertEquals(listOf("0"), asked.drop(before).map { it.offset }, "after $away and back to $back")
        }
    }

    @Test
    fun change16C32_aPageThatFailedKeepsWhatIsThereAndIsAskedAgain() {
        ranking = (0..60).map { title("m$it", "movie", "Reel $it", "1", "2026-11-05T21:00:00+01:00") }
        failFrom = 60
        mostWatched()
        waitFor("Reel 0 ")
        compose.onNode(list).performScrollToKey("ranked:more")
        compose.waitUntil(30_000) { runCatching { compose.onNode(list).performScrollToKey("ranked:failed") }.isSuccess }
        assertTrue(shown(HISTORY_COULDNT_LOAD) && shown("Reel 59 "))
        failFrom = null
        chip("try again").performClick()
        compose.waitUntil(30_000) { runCatching { compose.onNode(list).performScrollToKey("ranked:m60") }.isSuccess }
    }

    @Test
    fun change16C32_anEntryOpensItsTitlesPage() {
        mostWatched()
        waitFor("Tin Harbour")
        row("Tin Harbour").performClick()
        compose.waitUntilIdle(30_000) { "/api/v1/items/s1" in paths }
    }

    @Test
    fun change16C32_backFromATitlesPageKeepsTheViewTheChoiceAndThePeriod() {
        mostWatched()
        press("shows")
        press("this year")
        waitFor("Tin Harbour")
        row("Tin Harbour").performClick()
        compose.waitUntilIdle(30_000) { "/api/v1/items/s1" in paths }
        compose.waitUntil(30_000) { !shown("most watched") }
        val before = asked.size
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor("Tin Harbour")
        compose.onNode(list).performScrollToIndex(0)
        chip("most watched").assertIsSelected()
        chip("shows").assertIsSelected()
        chip("this year").assertIsSelected()
        compose.waitUntilIdle(30_000) { asked.size > before }
        assertEquals(listOf("this_year shows 0"), asked.drop(before).map { "${it.period} ${it.kind} ${it.offset}" })
    }

    @Test
    fun change16C32_thePageDoesNotWaitForTheConfigToShowTheHistory() {
        configHold = CountDownLatch(1)
        page()
        waitFor(NOTHING_WATCHED)
        assertTrue(!shown("most watched"))
        configHold!!.countDown()
        waitFor("most watched")
    }

    @Test
    fun change16C32_aServerWithoutTheFeatureIsOfferedNoSuchView() {
        offered = false
        page()
        waitFor(NOTHING_WATCHED)
        compose.waitUntilIdle(30_000) { "/api/config" in paths }
        compose.waitForIdle()
        assertTrue(!shown("most watched") && !shown("by date"))
    }
}
