package cloud.nalet.chino.mobile.ui.shell

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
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
import cloud.nalet.chino.mobile.data.downloads.Reach
import cloud.nalet.chino.mobile.ui.components.platformHasSystemBack
import cloud.nalet.chino.mobile.ui.home.ZAP_ENTRY
import cloud.nalet.chino.mobile.ui.player.AutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.LocalAutoCloseGuard
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import cloud.nalet.chino.mobile.ui.zap.ZapScreen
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
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Zap from home on a phone (the specification, chino, figure 4.6 and section
 * 10.4; changes 4.C16 and 10.C1): its entry under home's hero where the tabs
 * are, none among the tabs, zap a screen of its own over the bar and the tabs
 * or the rail, and back where it was opened; zap in the rail where the rail
 * is; and no zap while the server can't be reached (10.C21).
 *
 * The shell is drawn whole against a server stood up in the test, which
 * answers home's rows with one invented film and nothing else.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ZapFromHomeDrawnTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** The film has a trailer, so home has a hero. */
    @Volatile private var trailer = true

    private val film = """{"id":"m1","title":"Harbour Lights","type":"movie","year":2012}"""

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{}}""")
                    path.startsWith("/api/v1/items?") -> json("""{"items":[$film]}""")
                    path == "/api/v1/items/m1" -> json(
                        if (trailer) film.dropLast(1) + ""","trailers":[{"url":"https://www.youtube.com/watch?v=aaaaaaaaaaa","site":"YouTube"}]}""" else film,
                    )
                    path == "/api/v1/me/continue-watching" -> json("""{"items":[]}""")
                    path == "/api/v1/me/stream-token" -> json("""{"stream_token":"t"}""")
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

    private fun shell(): AppContainer {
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
                Account(id = "anna", displayName = "Anna", email = "anna@example.com", accessToken = "access", refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0),
                setActive = true,
            )
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalShellTabs provides remember { ShellTabs() },
                LocalAutoCloseGuard provides remember { AutoCloseGuard() },
            ) {
                ChinoTheme {
                    Navigator(MainShellScreen()) {
                        nav = it
                        CurrentScreen()
                    }
                }
            }
        }
        // Home's rows are in.
        compose.waitUntil(20_000) { shows("Recently added — Movies") }
        return c
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun tabs(): List<String> = compose.onAllNodes(isTab).fetchSemanticsNodes()
        .sortedBy { it.boundsInRoot.left + it.boundsInRoot.top }
        .map { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: "?" }

    private val entry = hasText(ZAP_ENTRY) and hasClickAction()

    private fun entries() = compose.onAllNodes(entry).fetchSemanticsNodes()

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun change10_C1_theTabsHaveNoZap() {
        shell()
        assertTrue("Zap" !in tabs(), "the tabs ${tabs()}")
        assertEquals(listOf("Home", "Movies", "Shows", "Watchlist"), tabs().take(4))
    }

    @Test
    fun change4_C16_theEntryStandsUnderTheHero() {
        shell()
        compose.waitUntil(20_000) { shows("see details") && entries().isNotEmpty() }
        val hero = compose.onNode(hasText("see details") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val zap = entries().single().boundsInRoot
        val row = compose.onNode(hasText("Recently added — Movies")).fetchSemanticsNode().boundsInRoot
        assertTrue(hero.bottom <= zap.top && zap.bottom <= row.top, "the hero $hero, zap $zap, the row $row")
        // Across the page between its 16 dp gutters, and a finger high.
        val page = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(16 * 2f, zap.left - page.left, 1f)
        assertEquals(16 * 2f, page.right - zap.right, 1f)
        assertTrue(zap.height >= 48 * 2, "zap $zap")
    }

    @Test
    fun change4_C16_withoutAHeroTheEntryComesFirst() {
        trailer = false
        shell()
        compose.waitUntil(20_000) { entries().isNotEmpty() }
        assertTrue(!shows("see details"), "no hero")
        val zap = entries().single().boundsInRoot
        val row = compose.onNode(hasText("Recently added — Movies")).fetchSemanticsNode().boundsInRoot
        assertTrue(zap.bottom <= row.top, "zap $zap before the row $row")
    }

    @Test
    fun change10_C1_zapCoversTheBarAndTheTabsAndBackReturnsHome() {
        shell()
        compose.waitUntil(20_000) { entries().isNotEmpty() }
        compose.onNode(entry).performClick()
        compose.waitForIdle()
        assertIs<ZapScreen>(nav.lastItem)
        // Nothing of the frame: no tab, no avatar, no search field.
        compose.onAllNodes(isTab).assertCountEquals(0)
        compose.onAllNodes(hasContentDescription(", user menu", substring = true)).assertCountEquals(0)
        compose.onAllNodes(hasText("Search movies, shows…")).assertCountEquals(0)
        // Android has its own Back: zap draws none.
        compose.onAllNodes(hasContentDescription("back")).assertCountEquals(0)

        back()
        assertIs<MainShellScreen>(nav.lastItem)
        compose.onNode(isTab and hasContentDescription(Section.Home.label)).assertIsSelected()
        compose.waitUntil(20_000) { entries().isNotEmpty() }
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi")
    fun change10_C1_sidewaysTheRailOpensZapAndHomeHasNoEntry() {
        shell()
        assertTrue(entries().isEmpty(), "no entry beside the rail")
        compose.onNode(isTab and hasContentDescription(Section.Movies.label)).performScrollTo().performClick()
        // The rail scrolls where the phone is too low for all its items.
        compose.onNode(isTab and hasContentDescription(Section.Zap.label)).performScrollTo().performClick()
        compose.waitForIdle()
        assertIs<ZapScreen>(nav.lastItem)
        compose.onAllNodes(isTab).assertCountEquals(0)
        back()
        compose.onNode(isTab and hasContentDescription(Section.Movies.label)).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun change10_C1_onATabletTooZapIsInTheRailAndCoversIt() {
        shell()
        assertTrue(entries().isEmpty(), "no entry beside the rail")
        compose.onNode(isTab and hasContentDescription(Section.Zap.label)).performClick()
        compose.waitForIdle()
        assertIs<ZapScreen>(nav.lastItem)
        compose.onAllNodes(isTab).assertCountEquals(0)
    }

    @Test
    fun change10_C21_withoutTheServerHomeHasNoEntry() {
        val c = shell()
        compose.waitUntil(20_000) { entries().isNotEmpty() }
        c.serverReach.report(answered = false)
        compose.waitUntil(10_000) { c.serverReach.state.value == Reach.Unreachable }
        compose.waitUntil(10_000) { entries().isEmpty() }
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi")
    fun change10_C21_withoutTheServerTheRailHasNoZap() {
        val c = shell()
        assertTrue("Zap" in tabs(), "the rail ${tabs()}")
        c.serverReach.report(answered = false)
        compose.waitUntil(10_000) { "Zap" !in tabs() }
    }

    @Test
    fun change10_C1_whereThePhoneHasNoBackZapDrawsItsOwn() {
        assertTrue(platformHasSystemBack, "Android has a Back of its own")
        shell()
        compose.runOnIdle { nav.push(ZapScreen(drawsBack = true)) }
        compose.waitForIdle()
        val arrow = compose.onNode(hasContentDescription("back") and hasClickAction())
        val at = arrow.fetchSemanticsNode()
        assertEquals(Role.Button, at.config[SemanticsProperties.Role])
        // 48 dp to touch, at the top left, clear of the status bar.
        assertEquals(48 * 2f, at.boundsInRoot.width, 1f)
        assertEquals(48 * 2f, at.boundsInRoot.height, 1f)
        assertTrue(at.boundsInRoot.left <= 8 * 2 && at.boundsInRoot.top <= 8 * 2 + 24 * 2, "${at.boundsInRoot}")
        arrow.performClick()
        compose.waitForIdle()
        assertIs<MainShellScreen>(nav.lastItem)
    }
}
