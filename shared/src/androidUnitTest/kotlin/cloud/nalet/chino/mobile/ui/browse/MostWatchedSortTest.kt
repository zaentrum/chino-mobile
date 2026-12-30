package cloud.nalet.chino.mobile.ui.browse

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.drawnComposeRule
import cloud.nalet.chino.mobile.whileTheScreensGoOn
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 5.C23: the sorts "most watched by me" and "most watched here" on Movies,
 * against a server stood up in the test. They are offered where /api/config
 * says features.most_watched; a card says its number only while one is
 * chosen; a kept one on a server without them is "title". The titles are
 * invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class MostWatchedSortTest {
    @get:Rule(order = 0)
    val graphs = AppGraphs()

    @get:Rule(order = 1)
    val compose = drawnComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application

    @Volatile
    private var offers = true

    @Volatile
    private var kind = "movie"

    /** The sort of every list asked for, "" for none. */
    private val sorts: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val body = when (url.encodedPath) {
                    "/api/config" -> """{"product":"chino","features":{"most_watched":$offers}}"""
                    "/api/v1/genres" -> """{"genres":[]}"""
                    "/api/v1/items" -> {
                        val sort = url.queryParameter("sort").orEmpty()
                        sorts += sort
                        val times = when (sort.takeIf { offers }) {
                            "watched_by_me" -> listOf("3", "1", "0")
                            "watched_here" -> listOf("12", if (kind == "series") "1.5" else "2", "0")
                            else -> null
                        }
                        val names = listOf("Lantern Field", "Paper Tide", "Copper Hill")
                        names.mapIndexed { i, name ->
                            val n = times?.let { ""","times_watched":${it[i]}""" }.orEmpty()
                            """{"id":"m$i","title":"$name","type":"$kind"$n}"""
                        }.joinToString(",", """{"items":[""", "]}")
                    }
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            }
        }
        start()
    }

    @Before
    fun forget() = KnownBrowse.clear()

    @After
    fun tearDown() = web.shutdown()

    private fun container(): AppContainer {
        runBlocking {
            PlatformServerConfigStoreFactory(app).create()
                .save(ServerConfig(baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino"))
        }
        val c = AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
        )
        graphs.ends(c)
        runBlocking {
            c.accountStore.addOrUpdate(
                Account(
                    id = "viewer", displayName = "Viewer", email = "", accessToken = "access", refreshToken = null,
                    expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        return c
    }

    private fun movies(c: AppContainer) {
        val host = object : Screen {
            override val key = "movies"

            @Composable
            override fun Content() = BrowseSection(c, this, "movie", "Movies", onItemSelected = {})
        }
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c) { Navigator(host) }
        }
        waitFor { shown("Lantern Field") }
    }

    private fun waitFor(what: () -> Boolean) = compose.waitUntil(20_000) { what() }

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun choose(chip: String) = compose.onNodeWithText(chip).performScrollTo().performClick()

    private fun saysNoNumber() = listOf("0 times", "1 time", "2 times", "3 times", "12 times").forEach {
        compose.onNodeWithText(it).assertDoesNotExist()
    }

    @Test
    fun theCardsSayTheNumberOnlyWhileSuchASortIsChosen_5C23() {
        movies(container())
        waitFor { shown("most watched by me") }
        saysNoNumber()

        choose("most watched by me")
        waitFor { shown("3 times") }
        compose.onNodeWithText("1 time").assertExists()
        compose.onNodeWithText("0 times").assertExists()
        assertEquals("watched_by_me", sorts.last())

        choose("most watched here")
        waitFor { shown("12 times") }
        compose.onNodeWithText("2 times").assertExists()
        assertEquals("watched_here", sorts.last())

        choose("Title")
        waitFor { sorts.last() == "title" && shown("Lantern Field") }
        saysNoNumber()
    }

    @Test
    fun aShowSaysItsAverageToOneDecimal_5C23() {
        kind = "series"
        movies(container())
        waitFor { shown("most watched here") }
        choose("most watched here")
        waitFor { shown("12.0 times") }
        compose.onNodeWithText("1.5 times").assertExists()
        compose.onNodeWithText("0.0 times").assertExists()
    }

    @Test
    fun aServerWithoutThemOffersNeither_5C23() {
        // Offered, then not: the same test would pass on a grid without the
        // two at all, so the offered grid is looked at first.
        val c = container()
        movies(c)
        waitFor { shown("most watched here") }
        offers = false
        compose.whileTheScreensGoOn { c.serverReach.check() }
        waitFor { !shown("most watched here") }
        compose.onNodeWithText("most watched by me").assertDoesNotExist()
    }

    @Test
    fun aKeptSortShowsAsChosenBeforeTheServerHasSaid_5C23() {
        val c = container()
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c) {
                BrowseContent(
                    state = BrowseUiState(filter = BrowseQuery(sort = "watched_here"), loading = false),
                    pageTitle = "Movies", banner = null, gridState = rememberLazyGridState(),
                    onFilter = {}, onRetry = {}, onRetryLoadMore = {}, onItemSelected = {}, onToggleWatched = {}, onPlay = null,
                )
            }
        }
        compose.onNodeWithText("most watched here").assertExists()
    }

    @Test
    fun aKeptSortOnAServerWithoutItFallsBackToTitle_5C23() {
        offers = false
        val c = container()
        val model = BrowseScreenModel(c, "movie", initialFilter = BrowseQuery(sort = "watched_here"))
        val end = System.nanoTime() + 20_000_000_000
        while (model.state.value.let { it.filter.sort != "title" || it.loading } && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals("title", model.state.value.filter.sort)
        // The first ask, cancelled, may reach the server after this one.
        assertTrue("title" in sorts)
    }
}
