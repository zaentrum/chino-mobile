package cloud.nalet.chino.mobile.ui.shell

import android.app.Application
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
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
import cloud.nalet.chino.mobile.downloads.AndroidDownloadsPlatform
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.ui.player.AutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.LocalAutoCloseGuard
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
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
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The phone's tabs held upright (the specification, chino, figure 2.8 and
 * section 2.4.1; change 2.C3): home, movies, shows, watchlist and zap, as the
 * web has them on a phone, each its icon alone and named in lowercase for a
 * screen reader, the current one blue with a blue bar on its top edge.
 * Settings and the downloads have left them: the avatar's menu opens them,
 * the downloads under account where the phone keeps them, each with a back
 * arrow and its name in place of the bar, the tabs staying with none of them
 * current, and the back arrow, the phone's Back or a tab leave them. Where
 * the rail is, settings is its gear, as before, and the rail has the same
 * five views.
 *
 * The shell is drawn whole against a server stood up in the test, which
 * answers what the server offers and nothing else. The account is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneTabsDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** What the server says it offers. */
    @Volatile private var features = "{}"

    /** The server can't be reached: every request cut off, unanswered. */
    @Volatile private var down = false

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (down) {
                    MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
                } else if (request.path == "/api/config") {
                    MockResponse().setHeader("Content-Type", "application/json").setBody("""{"product":"chino","features":$features}""")
                } else {
                    MockResponse().setResponseCode(404)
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

    private lateinit var nav: Navigator

    /** The room the shell has, where a test turns the phone; the window's
     *  where null. */
    private var room by mutableStateOf<DpSize?>(null)

    /** The shell, on a phone that keeps downloads where [downloads], opened
     *  on [start]; drawn by [restoration] where a test makes the activity
     *  again. */
    private fun shell(downloads: Boolean = false, start: Section = Section.Home, restoration: StateRestorationTester? = null): AppContainer {
        // A phone that keeps downloads asks the system whether it has a
        // connection before it asks the server: it has one.
        if (downloads) connected()
        val c = phone(downloads)
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalShellTabs provides remember { ShellTabs() },
                LocalAutoCloseGuard provides remember { AutoCloseGuard() },
            ) {
                ChinoTheme {
                    Box(Modifier.then(room?.let { Modifier.requiredSize(it) } ?: Modifier)) {
                        Navigator(MainShellScreen(startSection = start)) {
                            nav = it
                            CurrentScreen()
                        }
                    }
                }
            }
        }
        if (restoration != null) restoration.setContent(content) else compose.setContent(content)
        compose.waitUntil(10_000) { compose.onAllNodes(avatar).fetchSemanticsNodes().isNotEmpty() || shows(DOWNLOADS_TITLE) }
        return c
    }

    /** The phone, with the server and Anna's account open on it; keeping
     *  downloads where [downloads]. */
    private fun phone(downloads: Boolean = true): AppContainer {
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
            downloadsPlatform = if (downloads) AndroidDownloadsPlatform(app) else null,
        )
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            c.accountStore.addOrUpdate(
                Account(id = "anna", displayName = "Anna", email = "anna@example.com", accessToken = "access", refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0),
                setActive = true,
            )
        }
        return c
    }

    /** How many texts on the screen are [name], whatever their case: the
     *  bar's name and a heading over the page alike. */
    private fun named(name: String): Int =
        compose.onAllNodes(hasText(name, ignoreCase = true), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun connected() {
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        org.robolectric.Shadows.shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        org.robolectric.Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun tab(name: String) = compose.onNode(isTab and hasContentDescription(name))

    /** The tabs, left to right, as a screen reader names them. */
    private fun tabs(): List<String> = compose.onAllNodes(isTab).fetchSemanticsNodes()
        .sortedBy { it.boundsInRoot.left + it.boundsInRoot.top }
        .map { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: "?" }

    private fun currentTabs() = compose.onAllNodes(isTab and isSelected()).fetchSemanticsNodes().size

    private val avatar = hasContentDescription(", user menu", substring = true) and hasClickAction()

    private val inMenu = hasAnyAncestor(isPopup())

    private fun shows(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Settings' bar: its name as a heading, and the back arrow. */
    private val settingsName = hasText(SETTINGS_TITLE) and isHeading()

    private val backArrow = hasContentDescription("back") and hasClickAction()

    /** The menu's own window, placed under the bar. */
    private fun menuPlaced(): Boolean {
        val popup = compose.onAllNodes(isPopup()).fetchSemanticsNodes().singleOrNull() ?: return false
        val view: View = (popup.root as ViewRootForTest).view.rootView
        val at = view.layoutParams as? WindowManager.LayoutParams ?: return false
        val avatarFoot = compose.onNode(avatar).fetchSemanticsNode().boundsInWindow.bottom
        return view.isLaidOut && view.width > 0 && at.y >= avatarFoot
    }

    /**
     * Opens settings as a finger does: a tap on the avatar, and once the menu
     * has its place under the bar, a tap on settings in it.
     */
    private fun settingsFromTheMenu() = fromTheMenu("settings")

    /** Opens the menu, and once it has its place, its item [item]. */
    private fun fromTheMenu(item: String) {
        openTheMenu()
        compose.onNode(inMenu and hasText(item) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun openTheMenu() {
        compose.onNode(avatar).performClick()
        compose.waitUntil(5_000) { menuPlaced() }
    }

    /** The menu's items, top to bottom, as a screen reader names them. */
    private fun menuItems(): List<String> = compose.onAllNodes(inMenu and hasClickAction()).fetchSemanticsNodes()
        .sortedBy { it.boundsInRoot.top }
        .map { n -> (n.config.getOrNull(SemanticsProperties.ContentDescription) ?: n.config[SemanticsProperties.Text].map { it.text }).joinToString() }

    /** The downloads' bar: the back arrow, and their name beside it. */
    private fun downloadsBar(): Boolean {
        val arrow = compose.onAllNodes(backArrow).fetchSemanticsNodes().singleOrNull() ?: return false
        return compose.onAllNodes(hasText(DOWNLOADS_TITLE) and isHeading()).fetchSemanticsNodes()
            .any { abs(it.boundsInRoot.center.y - arrow.boundsInRoot.center.y) < 2f && it.boundsInRoot.left >= arrow.boundsInRoot.right }
    }

    /** The activity's window, drawn into a picture. */
    private fun drawn(): android.graphics.Bitmap {
        compose.waitForIdle()
        val root = compose.activity.window.decorView
        val picture = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(android.graphics.Canvas(picture)) }
        return picture
    }

    /** A part of [picture], from [left], [top] in the window. */
    private class Pixels(private val picture: android.graphics.Bitmap, private val left: Int, private val top: Int, val width: Int, val height: Int) {
        operator fun get(x: Int, y: Int): Int = picture.getPixel(left + x, top + y)
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun change2_C3_fiveTabsEachItsIconAloneNamedInLowercase() {
        shell(downloads = true)
        assertEquals(listOf("home", "movies", "shows", "watchlist", "zap"), tabs())
        // Icons alone: no word drawn in any tab.
        compose.onAllNodes(hasAnyAncestor(isTab) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .assertCountEquals(0)
        // Each an equal share of the width.
        val widths = compose.onAllNodes(isTab).fetchSemanticsNodes().map { it.boundsInRoot.width }
        assertTrue(widths.all { abs(it - 72 * 2f) <= 1f }, "$widths")
    }

    @Test
    fun change2_C3_theSameFiveTabsWhereThePhoneKeepsNoDownloads() {
        shell(downloads = false)
        assertEquals(listOf("home", "movies", "shows", "watchlist", "zap"), tabs())
    }

    @Test
    fun change2_C3_theCurrentTabIsBlueWithABlueBarOnItsTopEdge() {
        shell()
        tab("movies").performClick()
        compose.waitForIdle()
        tab("movies").assertIsSelected()
        assertEquals(1, currentTabs())

        // The window as drawn: the tabs' pixels are read from it.
        val window = drawn()
        val blue = 0xFF58A6FF.toInt()
        fun isBlue(argb: Int) = listOf(16, 8, 0).all { abs(((argb shr it) and 0xFF) - ((blue shr it) and 0xFF)) <= 8 }
        for (name in listOf("home", "movies", "shows", "watchlist", "zap")) {
            val at = tab(name).fetchSemanticsNode().boundsInWindow
            val image = Pixels(window, at.left.toInt(), at.top.toInt(), at.width.toInt(), at.height.toInt())
            val current = name == "movies"
            // The top edge, 2 dp: blue across the whole tab where it is the
            // current one, nowhere else.
            for (y in 0 until 2 * 2) {
                val row = (0 until image.width).count { isBlue(image[it, y]) }
                if (current) assertEquals(image.width, row, "$name's top edge, row $y") else assertEquals(0, row, "$name's top edge, row $y")
            }
            // Under it, the icon: blue where it is the current one.
            var iconBlue = 0
            for (y in 3 * 2 until image.height) for (x in 0 until image.width) if (isBlue(image[x, y])) iconBlue++
            if (current) assertTrue(iconBlue > 20, "$name's icon is blue") else assertEquals(0, iconBlue, "$name's icon is not blue")
        }
    }

    @Test
    fun change2_C3_settingsAndTheDownloadsHaveLeftTheTabs() {
        shell(downloads = true)
        compose.onAllNodes(isTab and hasContentDescription("settings", ignoreCase = true)).assertCountEquals(0)
        compose.onAllNodes(isTab and hasContentDescription("downloads", ignoreCase = true)).assertCountEquals(0)
    }

    @Test
    fun change2_C3_theMenusSettingsOpensWithABackArrowAndItsNameAndNoTabIsCurrent() {
        shell()
        tab("movies").performClick()
        compose.waitForIdle()

        settingsFromTheMenu()

        // Settings, in place of the bar: its name and the back arrow; no
        // search field, bell or avatar.
        compose.onNode(settingsName).assertExists()
        compose.onAllNodes(avatar).assertCountEquals(0)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        val arrow = compose.onNode(backArrow).fetchSemanticsNode()
        assertEquals(Role.Button, arrow.config[SemanticsProperties.Role])
        assertTrue(arrow.boundsInRoot.width >= 48 * 2 - 1 && arrow.boundsInRoot.height >= 48 * 2 - 1, "the arrow ${arrow.boundsInRoot}")
        val name = compose.onNode(settingsName).fetchSemanticsNode().boundsInRoot
        assertTrue(arrow.boundsInRoot.right <= name.left, "the arrow ${arrow.boundsInRoot} before the name $name")
        // Settings' page, and the tabs stay, none of them current.
        assertTrue(shows("Auto-play next episode"), "settings' page")
        assertEquals(listOf("home", "movies", "shows", "watchlist", "zap"), tabs())
        assertEquals(0, currentTabs(), "no tab is current")
        assertEquals(1, nav.size, "in the frame")

        // The back arrow, tapped: movies again, and the bar.
        compose.onNode(backArrow).performClick()
        compose.waitForIdle()
        tab("movies").assertIsSelected()
        compose.onAllNodes(settingsName).assertCountEquals(0)
        compose.onAllNodes(avatar).assertCountEquals(1)
        assertTrue(!shows("Auto-play next episode"), "settings has gone")
    }

    @Test
    fun change2_C3_thePhonesBackLeavesSettingsForWhereItWasOpened() {
        shell()
        tab("watchlist").performClick()
        compose.waitForIdle()
        settingsFromTheMenu()
        compose.onNode(settingsName).assertExists()

        back()

        assertEquals(1, nav.size)
        assertTrue(!compose.activity.isFinishing, "the app stays")
        tab("watchlist").assertIsSelected()
        compose.onAllNodes(settingsName).assertCountEquals(0)
    }

    @Test
    fun change2_C3_aTabLeavesSettingsAndOpensItsView() {
        shell()
        settingsFromTheMenu()
        compose.onNode(settingsName).assertExists()

        tab("shows").performClick()
        compose.waitForIdle()

        tab("shows").assertIsSelected()
        compose.onAllNodes(settingsName).assertCountEquals(0)
        compose.onAllNodes(avatar).assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "w780dp-h780dp-xhdpi")
    fun change2_C3_turnedWithSettingsOpenItStaysOpen() {
        room = DpSize(360.dp, 780.dp)
        shell()
        tab("movies").performClick()
        compose.waitForIdle()
        settingsFromTheMenu()
        compose.onNode(settingsName).assertExists()

        // Sideways: the rail, its gear current, and the back arrow and the
        // name kept, in the slimmer bar (2.4.2, 2.4.3).
        room = DpSize(780.dp, 360.dp)
        compose.waitForIdle()
        compose.onNode(isTab and hasContentDescription(Section.Settings.label)).assertIsSelected()
        compose.onNode(settingsName).assertExists()
        compose.onNode(backArrow).assertExists()
        assertTrue(shows("Auto-play next episode"), "settings' page")

        // Upright again: settings as it was, and back to movies.
        room = DpSize(360.dp, 780.dp)
        compose.waitForIdle()
        compose.onNode(settingsName).assertExists()
        assertEquals(0, currentTabs())
        compose.onNode(backArrow).performClick()
        compose.waitForIdle()
        tab("movies").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun change2_C3_whereTheRailIsTheMenusSettingsIsItsGear() {
        shell()
        settingsFromTheMenu()
        compose.onNode(isTab and hasContentDescription(Section.Settings.label)).assertIsSelected()
        // No back bar here: the page's own heading is its name, once.
        compose.onAllNodes(backArrow).assertCountEquals(0)
        compose.onAllNodes(settingsName).assertCountEquals(1)
        compose.onAllNodes(avatar).assertCountEquals(1)
        // The rail as before: its names, zap and the gear in it.
        assertEquals(listOf("Home", "Movies", "Shows", "Watchlist", "Zap", "Settings"), tabs())
        assertTrue(compose.onRoot().fetchSemanticsNode().boundsInRoot.width > 600 * 2)
    }

    @Test
    fun change2_C3_theMenuHasTheDownloadsUnderAccount() {
        shell(downloads = true)
        openTheMenu()
        assertEquals(listOf("account", "downloads", "watch history", "settings", "sign out"), menuItems())
    }

    @Test
    fun change2_C3_noDownloadsInTheMenuWhereThePhoneKeepsNone() {
        shell(downloads = false)
        openTheMenu()
        assertEquals(listOf("account", "watch history", "settings", "sign out"), menuItems())
    }

    @Test
    fun change2_C3_noDownloadsInTheMenuWhereTheServerOffersNoneAndNothingIsOnThePhone() {
        features = """{"downloads":false}"""
        val c = shell(downloads = true)
        compose.waitUntil(10_000) { c.serverReach.features.value != null }
        openTheMenu()
        assertEquals(listOf("account", "watch history", "settings", "sign out"), menuItems())
    }

    @Test
    fun change2_C3_theMenusDownloadsOpenWithABackArrowAndTheirNameAndNoTabIsCurrent() {
        shell(downloads = true)
        tab("shows").performClick()
        compose.waitForIdle()

        fromTheMenu("downloads")

        // The downloads, in place of the bar: their name and the back arrow;
        // no search field, bell or avatar.
        compose.waitUntil(5_000) { downloadsBar() }
        compose.onAllNodes(avatar).assertCountEquals(0)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        assertTrue(shows(cloud.nalet.chino.mobile.data.downloads.EMPTY_SENTENCE), "the downloads' page")
        assertEquals(listOf("home", "movies", "shows", "watchlist", "zap"), tabs())
        assertEquals(0, currentTabs(), "no tab is current")
        assertEquals(1, nav.size, "in the frame")

        // The back arrow: shows again, and the bar.
        compose.onNode(backArrow).performClick()
        compose.waitForIdle()
        tab("shows").assertIsSelected()
        compose.onAllNodes(avatar).assertCountEquals(1)
        assertTrue(!shows(cloud.nalet.chino.mobile.data.downloads.EMPTY_SENTENCE), "the downloads have gone")
    }

    @Test
    fun change2_C3_thePhonesBackLeavesTheDownloadsForWhereTheyWereOpened() {
        shell(downloads = true)
        tab("zap").performClick()
        compose.waitForIdle()
        fromTheMenu("downloads")
        compose.waitUntil(5_000) { downloadsBar() }

        back()

        assertTrue(!compose.activity.isFinishing, "the app stays")
        tab("zap").assertIsSelected()
        compose.onAllNodes(avatar).assertCountEquals(1)
    }

    @Test
    fun change2_C3_aTabLeavesTheDownloads() {
        shell(downloads = true)
        fromTheMenu("downloads")
        compose.waitUntil(5_000) { downloadsBar() }

        tab("movies").performClick()
        compose.waitForIdle()

        tab("movies").assertIsSelected()
        assertTrue(!downloadsBar(), "the downloads' bar has gone")
        compose.onAllNodes(avatar).assertCountEquals(1)
    }

    @Test
    fun change2_C3_startedWithoutTheServerTheAppIsOnTheDownloadsAndOffersNoZap() {
        // The server can't be reached: the start opens on the downloads, as
        // the app does without it (StartScreen.Downloads).
        down = true
        val c = shell(downloads = true, start = Section.Downloads)
        c.serverReach.report(answered = false)
        compose.waitUntil(10_000) { downloadsBar() && "zap" !in tabs() }

        assertEquals(listOf("home", "movies", "shows", "watchlist"), tabs())
        assertEquals(0, currentTabs(), "no tab is current")
        assertTrue(shows(cloud.nalet.chino.mobile.data.downloads.EMPTY_SENTENCE), "the downloads' page")

        // Back: home, still without zap.
        back()
        tab("home").assertIsSelected()
        assertTrue("zap" !in tabs(), "the tabs ${tabs()}")
    }

    @Test
    fun change13_C3_theDownloadsUnderTheBackBarHaveTheirNameOnceInTheBar() {
        shell(downloads = true)
        fromTheMenu("downloads")
        compose.waitUntil(5_000) { downloadsBar() }
        assertEquals(1, named(DOWNLOADS_TITLE), "the name once, in the bar")
    }

    @Test
    fun change2_C3_settingsUnderTheBackBarHasItsNameOnceInTheBar() {
        shell()
        settingsFromTheMenu()
        compose.onNode(settingsName).assertExists()
        assertEquals(1, named(SETTINGS_TITLE), "the name once, in the bar")
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi")
    fun change13_C3_sidewaysTheMenusDownloadsHaveTheBackArrowAndTheirNameAndBackGoesWhereTheyWereOpened() {
        shell(downloads = true)
        tab(Section.Movies.label).performScrollTo().performClick()
        compose.waitForIdle()
        fromTheMenu("downloads")

        // The slimmer bar beside the rail, with the back arrow and the name
        // once; the rail stays, none of it current (13.4.2, figure 13.6).
        compose.waitUntil(5_000) { downloadsBar() }
        assertEquals(1, named(DOWNLOADS_TITLE))
        assertEquals(setOf("Home", "Movies", "Shows", "Watchlist", "Zap", "Settings"), tabs().toSet())
        assertEquals(0, currentTabs())
        val bar = compose.onNode(backArrow).fetchSemanticsNode().boundsInRoot
        assertTrue(bar.height <= 48 * 2 + 1, "the slimmer bar ${bar.height}")

        back()

        assertTrue(!compose.activity.isFinishing, "the app stays")
        tab(Section.Movies.label).assertIsSelected()
        compose.onAllNodes(backArrow).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi")
    fun change13_C3_sidewaysSettingsBackGoesWhereItWasOpened() {
        shell()
        tab(Section.Watchlist.label).performScrollTo().performClick()
        compose.waitForIdle()
        tab(Section.Watchlist.label).assertIsSelected()
        settingsFromTheMenu()
        compose.onNode(settingsName).assertExists()

        back()

        assertTrue(!compose.activity.isFinishing, "the app stays")
        tab(Section.Watchlist.label).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi")
    fun change13_C3_startedSidewaysWithoutTheServerTheBackArrowLeadsHome() {
        down = true
        val c = shell(downloads = true, start = Section.Downloads)
        c.serverReach.report(answered = false)
        compose.waitUntil(10_000) { downloadsBar() && "Zap" !in tabs() }

        compose.onNode(backArrow).performClick()
        compose.waitForIdle()

        tab(Section.Home.label).assertIsSelected()
        assertTrue("Zap" !in tabs(), "the rail ${tabs()}")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun change2_C3_onATabletTheMenusDownloadsKeepTheBarAndBackGoesWhereTheyWereOpened() {
        shell(downloads = true)
        assertEquals(listOf("Home", "Movies", "Shows", "Watchlist", "Zap", "Settings"), tabs())
        tab(Section.Series.label).performClick()
        compose.waitForIdle()

        fromTheMenu("downloads")
        compose.waitUntil(5_000) { shows(cloud.nalet.chino.mobile.data.downloads.EMPTY_SENTENCE) }
        // The computer's frame: the bar stays over them, no back arrow, no
        // item of the rail current, and their name once, over the list.
        compose.onAllNodes(avatar).assertCountEquals(1)
        compose.onAllNodes(backArrow).assertCountEquals(0)
        assertEquals(0, currentTabs(), "no item is current")
        assertEquals(1, named(DOWNLOADS_TITLE))

        back()

        assertTrue(!compose.activity.isFinishing, "the app stays")
        tab(Section.Series.label).assertIsSelected()
        assertTrue(!shows(cloud.nalet.chino.mobile.data.downloads.EMPTY_SENTENCE), "the downloads have gone")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun change2_C3_settingsOpenedFromTheDownloadsGoesBackToThemAndTheyToTheView() {
        val restoration = StateRestorationTester(compose)
        shell(downloads = true, restoration = restoration)
        tab(Section.Movies.label).performClick()
        compose.waitForIdle()
        fromTheMenu("downloads")
        compose.waitUntil(5_000) { shows(cloud.nalet.chino.mobile.data.downloads.EMPTY_SENTENCE) }
        fromTheMenu("settings")
        compose.waitUntil(5_000) { shows("Auto-play next episode") }

        // Kept as the activity is made again, after the process was ended.
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(5_000) { shows("Auto-play next episode") }

        back()
        compose.waitUntil(5_000) { shows(cloud.nalet.chino.mobile.data.downloads.EMPTY_SENTENCE) }
        assertTrue(!shows("Auto-play next episode"), "settings has gone")

        back()
        tab(Section.Movies.label).assertIsSelected()
        assertTrue(!compose.activity.isFinishing, "the app stays")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun change2_C3_theDownloadsOpenedFromSettingsGoBackToSettingsAndSettingsToTheView() {
        shell(downloads = true)
        tab(Section.Watchlist.label).performClick()
        compose.waitForIdle()
        fromTheMenu("settings")
        compose.waitUntil(5_000) { shows("Auto-play next episode") }
        fromTheMenu("downloads")
        compose.waitUntil(5_000) { shows(cloud.nalet.chino.mobile.data.downloads.EMPTY_SENTENCE) }

        back()
        compose.waitUntil(5_000) { shows("Auto-play next episode") }
        compose.onNode(isTab and hasContentDescription(Section.Settings.label)).assertIsSelected()

        back()
        tab(Section.Watchlist.label).assertIsSelected()
        assertTrue(!compose.activity.isFinishing, "the app stays")
    }

    @Test
    @Config(qualifiers = "w780dp-h780dp-xhdpi")
    fun change2_C3_settingsOverTheDownloadsTurnedBothWaysStillGoesBackThroughThem() {
        // Upright, the downloads from the menu; sideways, settings from the
        // rail's gear over them; upright again, back twice.
        room = DpSize(360.dp, 780.dp)
        shell(downloads = true)
        tab("movies").performClick()
        compose.waitForIdle()
        fromTheMenu("downloads")
        compose.waitUntil(5_000) { downloadsBar() }
        room = DpSize(780.dp, 360.dp)
        compose.waitForIdle()
        compose.onNode(isTab and hasContentDescription(Section.Settings.label)).performClick()
        compose.waitForIdle()
        compose.onNode(settingsName).assertExists()
        room = DpSize(360.dp, 780.dp)
        compose.waitForIdle()

        back()
        compose.waitUntil(5_000) { downloadsBar() }
        back()
        tab("movies").assertIsSelected()
        assertTrue(!compose.activity.isFinishing, "the app stays")
    }

    @Test
    fun change13_C3_theAppStartedWithoutTheServerOpensOnTheDownloadsWithoutZap() {
        // Through the app's own start: one account on the phone, which
        // keeps downloads, and a server that doesn't answer.
        coil3.SingletonImageLoader.reset()
        down = true
        connected()
        val c = phone()
        try {
            compose.setContent { cloud.nalet.chino.mobile.App(container = c, signInLauncher = NoSignIn) }
            // The start waits for the server's answer first; the bar can only be
            // drawn once the app knows it is unreachable.
            compose.waitUntil(10_000) { c.serverReach.state.value == cloud.nalet.chino.mobile.data.downloads.Reach.Unreachable }
            compose.waitUntil(10_000) { downloadsBar() }
            assertEquals(listOf("home", "movies", "shows", "watchlist"), tabs())
            assertTrue(shows(cloud.nalet.chino.mobile.data.downloads.UNREACHABLE_BANNER_NOTHING), "the banner")
            assertEquals(1, named(DOWNLOADS_TITLE))

            compose.onNode(backArrow).performClick()
            compose.waitForIdle()
            tab("home").assertIsSelected()
            assertTrue("zap" !in tabs(), "the tabs ${tabs()}")
        } finally {
            c.close()
        }
    }
}
