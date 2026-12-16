package cloud.nalet.chino.mobile.ui.settings

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import cafe.adriel.voyager.core.screen.Screen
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
import cloud.nalet.chino.mobile.drawnComposeRule
import cloud.nalet.chino.mobile.ui.home.HomeRow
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
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Settings' home group (change 16.C28): after watchlist, a switch for each
 * row of home, named as the row is, with "Shows this row on home.", all on
 * at first and kept by the account as `home_rows_hidden` through
 * /api/v1/me/settings. Settings drawn whole against a server stood up in the
 * test, signed in as one account.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp")
class HomeRowsSettingTest {
    @get:Rule
    val compose = drawnComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application

    private class Seen(val method: String, val body: String, val authorization: String?)

    private val seen: MutableList<Seen> = Collections.synchronizedList(mutableListOf())

    @Volatile private var readAnswer = json("""{"watchlist_by_kind":true,"home_rows_hidden":["next-up"]}""")

    @Volatile private var saveAnswer = json("""{"watchlist_by_kind":true,"home_rows_hidden":["next-up","top-rated"]}""")

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Volatile private var features = """{"watchlist_kinds":true,"home_rows":true}"""

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/config" -> json("""{"product":"chino","features":$features}""")
                request.path == "/api/v1/me/settings" -> {
                    seen += Seen(request.method.orEmpty(), request.body.readUtf8(), request.getHeader("Authorization"))
                    if (request.method == "GET") readAnswer else saveAnswer
                }
                else -> MockResponse().setResponseCode(404)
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

    private object SettingsHost : Screen {
        @Composable
        override fun Content() = SettingsSection()
    }

    private fun openSettings() {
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
            c.accountStore.addOrUpdate(
                Account(id = "anna", displayName = "Anna", email = "", accessToken = "tok-anna", refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0),
                setActive = true,
            )
        }
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalSignInLauncher provides NoSignIn) { Navigator(SettingsHost) }
        }
    }

    private fun row(name: String) = hasText(name) and hasClickAction()

    private fun waitFor(what: () -> Boolean) = compose.waitUntil(20_000) { what() }

    private fun patches() = seen.filter { it.method == "PATCH" }

    /** Pressed once settings have read the account's choice. */
    private fun press(name: String) {
        // The read settings make as they open has gone out, and is answered.
        waitFor { seen.any { it.method == "GET" } }
        waitFor { runCatching { compose.onNode(row(name)).assertIsEnabled() }.isSuccess }
        compose.onNode(row(name)).performScrollTo().performClick()
    }

    @Test
    fun change16_C28_theHomeGroupHasASwitchForEachRowWithItsLineAfterWatchlist() {
        openSettings()
        waitFor { compose.onAllNodes(hasText(SEPARATE_MOVIES_AND_SHOWS)).fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText(HOME_GROUP).performScrollTo().assertIsDisplayed()
        val tops = HomeRow.entries.map { compose.onNode(row(it.rowName)).performScrollTo().getBoundsInRoot().top }
        assertEquals(tops.sorted(), tops)
        assertEquals(listOf("continue watching", "next up", "recently added movies", "recently added shows", "top rated"), HomeRow.entries.map { it.rowName })
        // One line under the heading for the whole group, none for a switch.
        val line = "Choose which rows home shows. Your choice goes with your account, to every device you sign in on."
        assertEquals(line, HOME_GROUP_LINE)
        assertEquals(1, compose.onAllNodes(hasText(line), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodes(hasText("Shows this row on home."), useUnmergedTree = true).fetchSemanticsNodes().size)
        val watchlist = compose.onNode(row(SEPARATE_MOVIES_AND_SHOWS)).getBoundsInRoot()
        val heading = compose.onNodeWithText(HOME_GROUP).getBoundsInRoot()
        val lineBounds = compose.onNodeWithText(line, useUnmergedTree = true).getBoundsInRoot()
        assertTrue(watchlist.bottom <= heading.top)
        assertTrue(heading.bottom <= lineBounds.top)
        assertTrue(lineBounds.bottom <= tops.first())
    }

    @Test
    fun change16_C28_aSwitchSavesTheRowsSwitchedOffForTheAccount() {
        // The account has next up off already: top rated off too is both.
        openSettings()
        press("top rated")
        waitFor { patches().isNotEmpty() }
        val patch = patches().single()
        assertEquals("""{"home_rows_hidden":{"add":["top-rated"],"remove":[]}}""", patch.body)
        assertEquals("Bearer tok-anna", patch.authorization)

        // Next up is off in what the server answered: its switch puts it back.
        saveAnswer = json("""{"watchlist_by_kind":true,"home_rows_hidden":["top-rated"]}""")
        press("next up")
        waitFor { patches().size == 2 }
        assertEquals("""{"home_rows_hidden":{"add":[],"remove":["next-up"]}}""", patches().last().body)
    }

    @Test
    fun change16_C28_aSaveRefusedSaysSoUnderTheGroup() {
        saveAnswer = MockResponse().setResponseCode(503)
        openSettings()
        press("top rated")
        waitFor { compose.onAllNodes(hasText("Couldn't save the setting.", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        // Under the home group's last switch, not under Separate movies and shows.
        val banner = compose.onNodeWithText("Couldn't save the setting.", substring = true, useUnmergedTree = true).getBoundsInRoot()
        assertTrue(compose.onNode(row("top rated")).getBoundsInRoot().bottom <= banner.top)
        assertEquals(1, compose.onAllNodes(hasText("Couldn't save the setting.", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        // The switch went back to what was saved: pressed again, it asks for
        // the same change, not for the one that failed undone.
        saveAnswer = json("""{"watchlist_by_kind":true,"home_rows_hidden":["next-up","top-rated"]}""")
        press("top rated")
        waitFor { patches().size == 2 }
        assertEquals("""{"home_rows_hidden":{"add":["top-rated"],"remove":[]}}""", patches().last().body)
    }

    @Test
    fun change16_C28_theGroupIsLeftOutWhereTheServerDoesntSayItKeepsTheRows() {
        features = """{"watchlist_kinds":true}"""
        openSettings()
        waitFor { compose.onAllNodes(hasText(SEPARATE_MOVIES_AND_SHOWS)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()

        compose.onNodeWithText("Auto-play next episode").assertIsDisplayed()
        assertEquals(0, compose.onAllNodes(hasText(HOME_GROUP)).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodes(hasText(HOME_GROUP_LINE), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun change16_C28_theGroupShowsWhereOnlyHomeRowsIsSaid() {
        features = """{"home_rows":true}"""
        openSettings()
        waitFor { compose.onAllNodes(hasText(HOME_GROUP)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, compose.onAllNodes(hasText(SEPARATE_MOVIES_AND_SHOWS)).fetchSemanticsNodes().size)
        // The choice is read all the same.
        waitFor { seen.any { it.method == "GET" } }
    }
}
