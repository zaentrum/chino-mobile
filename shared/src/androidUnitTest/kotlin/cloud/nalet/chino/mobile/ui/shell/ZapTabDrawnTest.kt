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
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isSelected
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
import cloud.nalet.chino.mobile.data.devices.CAST_ROW
import cloud.nalet.chino.mobile.data.devices.CastHere
import cloud.nalet.chino.mobile.data.devices.PlayState
import cloud.nalet.chino.mobile.data.devices.shownBy
import cloud.nalet.chino.mobile.data.downloads.Reach
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.sinceBootMillis
import cloud.nalet.chino.mobile.ui.player.AutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.LocalAutoCloseGuard
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import cloud.nalet.chino.mobile.waitUntilIdle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Zap, the fifth tab on a phone and the rail's fifth item (the specification,
 * chino, sections 2.4.1 and 10.4; changes 2.C3 and 10.C1), as the web has it
 * on a phone: current while it shows, under the bar and over the tabs, and
 * back from it as from the other tabs. Home has no entry for it (10.C1,
 * figure 4.6). While the server can't be reached zap isn't offered
 * (10.C21), nor offered again by back from settings.
 *
 * The shell is drawn whole against a server stood up in the test, which
 * answers home's rows with one invented film and nothing else.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ZapTabDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** The film has a trailer, so home has a hero. */
    @Volatile private var trailer = true

    private val film = """{"id":"m1","title":"Harbour Lights","type":"movie","year":2012}"""

    /** The server can't be reached: every request cut off, unanswered. */
    @Volatile private var down = false

    /** How many answers with a 2xx the server sent. A request cut off is
     *  none: its response carries a 200 it never sends. */
    private val answeredOk = java.util.concurrent.atomic.AtomicInteger()

    /** How many requests the server is answering now: each is counted as
     *  it comes in, before the server looks whether it is [down], so that
     *  one let through just before the cut is seen ([cutOff]). */
    private val answering = java.util.concurrent.atomic.AtomicInteger()

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                answering.incrementAndGet()
                try {
                    if (down) return MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    val path = request.path.orEmpty()
                    return answer(path).also { if (it.status.split(' ').getOrNull(1)?.startsWith("2") == true) answeredOk.incrementAndGet() }
                } finally {
                    answering.decrementAndGet()
                }
            }

            private fun answer(path: String): MockResponse {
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
        compose.waitUntil(20_000) { shows("recently added movies") }
        return c
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun tabs(): List<String> = compose.onAllNodes(isTab).fetchSemanticsNodes()
        .sortedBy { it.boundsInRoot.left + it.boundsInRoot.top }
        .map { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: "?" }

    private fun tab(name: String) = compose.onNode(isTab and hasContentDescription(name))

    private val avatar = hasContentDescription(", user menu", substring = true) and hasClickAction()

    /** Zap's page: its card's words, as it tunes in or finds nothing. */
    private fun zapShows() = shows("Tuning in…") || shows("Nothing to zap right now")

    private fun zapPage() = compose.onAllNodes(hasText("Tuning in…") or hasText("Nothing to zap right now"), useUnmergedTree = true)
        .fetchSemanticsNodes().single().boundsInRoot
    /** Opens the avatar's menu and, once it has its place under the bar,
     *  its item [item]. */
    private fun fromTheMenu(item: String) {
        compose.onNode(avatar).performClick()
        compose.waitUntil(5_000) {
            val popup = compose.onAllNodes(isPopup()).fetchSemanticsNodes().singleOrNull() ?: return@waitUntil false
            val view = (popup.root as androidx.compose.ui.platform.ViewRootForTest).view.rootView
            val at = view.layoutParams as? android.view.WindowManager.LayoutParams ?: return@waitUntil false
            view.isLaidOut && view.width > 0 && at.y >= compose.onNode(avatar).fetchSemanticsNode().boundsInWindow.bottom
        }
        compose.onNode(hasAnyAncestor(isPopup()) and hasText(item) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    /** The server cut off, and the app told so once every answer it sent
     *  before was had: none still on its way says the server is there. A
     *  request the server was answering as it was cut off is waited for
     *  too: its answer, had after the app was told, would say the server
     *  is there again. */
    private fun cutOff(c: AppContainer) {
        down = true
        compose.waitUntil(10_000) { answering.get() == 0 && c.serverReach.answers.value >= answeredOk.get() }
        c.serverReach.report(answered = false)
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun change10_C1_zapIsTheFifthTab() {
        shell()
        assertEquals(listOf("home", "movies", "shows", "watchlist", "zap"), tabs())
    }

    @Test
    fun change10_C1_homeHasNoZapEntry() {
        shell()
        compose.waitUntil(20_000) { shows("see details") }
        compose.onAllNodes(hasText("zap") and hasClickAction()).assertCountEquals(0)
    }

    /** The ways in from outside the app's pages open the cast's controls
     *  wherever the app stands (14.C21); over zap, which plays here, they are
     *  closed at once. */
    @Test
    fun change14_C21_theCastsControlsAreNotOpenOverZap() {
        val c = shell()
        val now = sinceBootMillis()
        val here = CastHere("Bedroom", "s-cast", "item-cast", "Big Buck Bunny", PlayState.Playing, 60_000, 600_000, now, now)
        compose.runOnUiThread {
            c.castPlays.value = shownBy(here)
            c.castHere.value = here
        }
        val opened = CopyOnWriteArrayList<String>()
        val watch = CoroutineScope(Dispatchers.Unconfined).launch {
            c.deviceBar.controls.map { it?.key }.distinctUntilChanged().collect { key -> key?.let { opened += it } }
        }
        fun open() = compose.runOnUiThread { c.deviceBar.openCastControls() }
        open()
        compose.waitUntilIdle(10_000) { opened.size == 1 }
        assertEquals(CAST_ROW, c.deviceBar.controls.value?.key)
        // They close as zap opens.
        tab("zap").performClick()
        compose.waitUntilIdle(10_000) { zapShows() && c.deviceBar.controls.value == null }
        // And those asked for while it shows: opened, and closed again.
        open()
        compose.waitUntilIdle(10_000) { opened.size == 2 && c.deviceBar.controls.value == null }
        watch.cancel()
    }

    @Test
    fun change10_C1_zapShowsUnderTheBarAndOverTheTabsAndIsTheCurrentTab() {
        shell()
        tab("zap").performClick()
        compose.waitUntil(10_000) { zapShows() }

        // In the frame: the shell's one screen, the bar and the tabs stay.
        assertEquals(1, nav.size)
        assertIs<MainShellScreen>(nav.lastItem)
        tab("zap").assertIsSelected()
        compose.onAllNodes(isTab and isSelected()).assertCountEquals(1)
        val bar = compose.onNode(avatar).fetchSemanticsNode().boundsInRoot
        val tabs = compose.onNode(isTab and hasContentDescription("zap")).fetchSemanticsNode().boundsInRoot
        val page = zapPage()
        assertTrue(bar.bottom <= page.top && page.bottom <= tabs.top, "the bar $bar, zap $page, the tabs $tabs")

        // Another tab: zap goes, as any tab's view does.
        tab("movies").performClick()
        compose.waitForIdle()
        tab("movies").assertIsSelected()
        assertTrue(!zapShows(), "zap has gone")
    }

    @Test
    fun change10_C1_backFromZapIsAsBackFromAnotherTab() {
        shell()
        tab("zap").performClick()
        compose.waitUntil(10_000) { zapShows() }
        back()
        // The shell's own screen is the last: Back leaves the app from zap,
        // as from movies (the next test).
        assertEquals(1, nav.size)
        assertTrue(compose.activity.isFinishing, "the app goes, as from a tab")
    }

    @Test
    fun change10_C1_backFromAnotherTabLeavesTheAppToo() {
        shell()
        tab("movies").performClick()
        compose.waitForIdle()
        back()
        assertEquals(1, nav.size)
        assertTrue(compose.activity.isFinishing, "the app goes from a tab")
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi")
    fun change10_C1_sidewaysZapIsInTheRailAndShowsBesideIt() {
        shell()
        compose.onNode(isTab and hasContentDescription(Section.Zap.label)).performScrollTo().performClick()
        compose.waitUntil(10_000) { zapShows() }
        assertEquals(1, nav.size)
        compose.onNode(isTab and hasContentDescription(Section.Zap.label)).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun change10_C1_onATabletZapIsInTheRailAndShowsBesideIt() {
        shell()
        assertEquals(listOf("Home", "Movies", "Shows", "Watchlist", "Zap", "Settings"), tabs())
        compose.onNode(isTab and hasContentDescription(Section.Zap.label)).performClick()
        compose.waitUntil(10_000) { zapShows() }
        assertEquals(1, nav.size)
        compose.onNode(isTab and hasContentDescription(Section.Zap.label)).assertIsSelected()
    }

    @Test
    fun change10_C21_withoutTheServerTheTabsHaveNoZap() {
        val c = shell()
        cutOff(c)
        compose.waitUntil(10_000) { "zap" !in tabs() }
        assertEquals(listOf("home", "movies", "shows", "watchlist"), tabs())
        // Back, the server answers: zap again.
        down = false
        compose.runOnIdle { kotlinx.coroutines.runBlocking { c.serverReach.check() } }
        compose.waitUntil(10_000) { "zap" in tabs() }
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi")
    fun change10_C21_withoutTheServerTheRailHasNoZap() {
        val c = shell()
        assertTrue("Zap" in tabs(), "the rail ${tabs()}")
        cutOff(c)
        compose.waitUntil(10_000) { "Zap" !in tabs() }
    }

    @Test
    fun change10_C21_theServerGoneWhileZapShowsZapStaysUntilAnotherTabOpens() {
        val c = shell()
        tab("zap").performClick()
        compose.waitUntil(10_000) { zapShows() }
        cutOff(c)
        // Not taken from under the person: zap stays, and its tab with it.
        tab("zap").assertIsSelected()
        tab("home").performClick()
        compose.waitUntil(10_000) { "zap" !in tabs() }
    }

    @Test
    fun change10_C21_backFromSettingsDoesNotOfferZapAgainWithoutTheServer() {
        val c = shell()
        tab("zap").performClick()
        compose.waitUntil(10_000) { zapShows() }
        cutOff(c)

        fromTheMenu("settings")
        compose.waitUntil(5_000) { shows("Auto-play next episode") }
        back()

        // Home, not zap again: zap isn't offered without the server.
        assertTrue(!compose.activity.isFinishing, "the app stays")
        tab("home").assertIsSelected()
        assertTrue("zap" !in tabs(), "the tabs ${tabs()}")
        assertTrue(!zapShows(), "zap isn't open")
    }
}
