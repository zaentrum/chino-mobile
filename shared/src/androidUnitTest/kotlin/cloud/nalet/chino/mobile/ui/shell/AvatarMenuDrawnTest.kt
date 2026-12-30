package cloud.nalet.chino.mobile.ui.shell

import android.app.Application
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.addons.KEPT
import cloud.nalet.chino.mobile.data.addons.LIST
import cloud.nalet.chino.mobile.data.addons.LIST_NONE
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.whileTheScreensGoOn
import cloud.nalet.chino.mobile.ui.AccessibilityNodes
import cloud.nalet.chino.mobile.ui.addons.AddonPageScreen
import cloud.nalet.chino.mobile.ui.auth.AccountPickerScreen
import cloud.nalet.chino.mobile.ui.auth.AuthScreen
import cloud.nalet.chino.mobile.ui.offers
import cloud.nalet.chino.mobile.ui.profile.ProfileScreen
import cloud.nalet.chino.mobile.ui.screenReaderOn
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
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The avatar's menu as drawn in the shell (the specification, chino, figure
 * 2.7 and section 2.4.1; change 2.C1): who is signed in, account and
 * settings, the pages of the server's addons (19.5.5) and sign out; where
 * each leads, how the menu closes, the keyboard in it, and its place under
 * the bar. And the avatar's name for a screen reader (change 2.C9).
 *
 * The shell is drawn whole against a server stood up in the test, which
 * answers the list of contributions and nothing else. The accounts are
 * invented.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AvatarMenuDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    @get:Rule
    val graphs = AppGraphs()

    @Volatile private var list = LIST

    /** The list answered 503, as a busy server. */
    @Volatile private var listFails = false

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{"extensions":true}}""")
                    path == "/api/portal/contributions/chino?schema=1" -> if (listFails) MockResponse().setResponseCode(503) else json(list)
                    // The page the menu opens: answered, so it stays.
                    path.startsWith("/api/portal/contributions/chino/sample/kept") -> json(KEPT)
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

    /** The room the shell has, where a test turns the phone; the window's
     *  where null. */
    private var room by mutableStateOf<DpSize?>(null)

    private fun account(name: String, email: String) = Account(
        id = name, displayName = name, email = email, accessToken = "access", refreshToken = null,
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    /** The shell with [accounts] on the phone, the first signed in; the list
     *  of what the addons add read first where [read]. */
    private fun shell(vararg accounts: Account = arrayOf(account("Alex Urban", "alex.urban@example.com")), read: Boolean = true): AppContainer {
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
        graphs.ends(c)
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            accounts.reversed().forEach { c.accountStore.addOrUpdate(it, setActive = true) }
            c.contributions.accountChanged()
            if (read) c.contributions.read()
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalShellTabs provides remember { ShellTabs() },
            ) {
                ChinoTheme {
                  Box(Modifier.then(room?.let { Modifier.requiredSize(it) } ?: Modifier)) {
                    val input = LocalInputModeManager.current
                    LaunchedEffect(keyboard) { if (keyboard) input.requestInputMode(InputMode.Keyboard) }
                    Navigator(MainShellScreen()) {
                        nav = it
                        CurrentScreen()
                    }
                  }
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodes(avatar).fetchSemanticsNodes().isNotEmpty() }
        return c
    }

    private val avatar = hasContentDescription(", user menu", substring = true) and hasClickAction()

    private val inMenu = hasAnyAncestor(isPopup())

    private fun item(word: String) = compose.onNode(inMenu and hasClickAction() and (hasText(word) or hasContentDescription(word)))

    private fun open() {
        compose.onNode(avatar).performClick()
        compose.waitForIdle()
        assertTrue(isOpen(), "the menu is open")
    }

    private fun isOpen() = compose.onAllNodes(isPopup()).fetchSemanticsNodes().isNotEmpty()

    /** Presses the menu's item [word] as a screen reader would: by its
     *  action, not at a place, so a menu still taking its place on a busy
     *  machine is pressed all the same. */
    private fun press(word: String) {
        compose.waitUntil(5_000) { compose.onAllNodes(inMenu and hasClickAction() and (hasText(word) or hasContentDescription(word))).fetchSemanticsNodes().isNotEmpty() }
        item(word).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** The menu's items, top to bottom, as a screen reader names them. */
    private fun items(): List<String> = compose.onAllNodes(inMenu and hasClickAction()).fetchSemanticsNodes()
        .sortedBy { it.boundsInRoot.top }
        .map { n ->
            (n.config.getOrNull(SemanticsProperties.ContentDescription) ?: n.config[SemanticsProperties.Text].map { it.text }).joinToString()
        }

    /** The menu's own window. */
    private fun window(): View = (compose.onNode(isPopup()).fetchSemanticsNode().root as ViewRootForTest).view.rootView

    @Test
    fun change2_C1_itHoldsWhoIsSignedInThenAccountSettingsTheAddonsPagesAndSignOut() {
        shell()
        open()
        assertEquals(listOf("account", "watch history", "settings", "discover · Sample addon", "kept · Sample addon", "sign out"), items())
        // Who is signed in, heard as one, above them all.
        val who = compose.onNode(inMenu and hasText("Alex Urban") and hasText("alex.urban@example.com")).fetchSemanticsNode().boundsInRoot
        val all = compose.onAllNodes(inMenu and hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
        assertTrue(who.bottom <= all.first().top, "$who over $all")
        // Each a finger high, and a rule with its room between the groups:
        // over account, over the pages, over sign out.
        all.forEach { assertTrue(it.height >= 48 * 2, "an item $it") }
        val gaps = all.zipWithNext { above, below -> below.top - above.bottom }
        assertEquals(listOf(0f, 0f, 9 * 2f, 0f, 9 * 2f), gaps)
    }

    @Test
    fun change2_C1_withoutAPageOfAnAddonItsGroupIsntThere() {
        list = LIST_NONE
        shell()
        open()
        assertEquals(listOf("account", "watch history", "settings", "sign out"), items())
        val all = compose.onAllNodes(inMenu and hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
        // One rule between settings and sign out.
        assertEquals(9 * 2f, all[3].top - all[2].bottom)
    }

    @Test
    fun change16C29_theMenuShowsWatchHistoryUnderAccountAndAboveSettingsInTheAppsOwnItems() {
        shell()
        open()
        val words = items()
        assertTrue("watch history" in words, "$words")
        assertEquals(words.indexOf("account") + 1, words.indexOf("watch history"))
        assertEquals(words.indexOf("watch history") + 1, words.indexOf("settings"))
    }

    @Test
    fun change16C29_watchHistoryEntryInTheMenuOpensTheWatchHistoryScreenOverTheShell() {
        shell()
        open()
        press("watch history")
        compose.waitForIdle()
        assertIs<cloud.nalet.chino.mobile.ui.profile.WatchHistoryScreen>(nav.lastItem)
        assertEquals(2, nav.size)
        compose.onAllNodes(isPopup()).assertCountEquals(0)
    }

    @Test
    fun change2_C1_accountOpensTheAccountPageAndSettingsTheSettings() {
        shell()
        open()
        press("account")
        compose.waitForIdle()
        assertIs<ProfileScreen>(nav.lastItem)
        compose.onAllNodes(isPopup()).assertCountEquals(0)
        // The account page has no addon's page of its own any more: they are
        // in the menu.
        compose.onAllNodes(hasContentDescription("discover · Sample addon")).assertCountEquals(0)

        compose.runOnIdle { nav.pop() }
        compose.waitForIdle()
        assertTrue(!isOpen(), "back from the account page the menu is closed")
        open()
        press("settings")
        compose.waitForIdle()
        assertEquals(1, nav.size)
        assertTrue(!isOpen())
        // Upright, settings in the frame with its name in place of the bar,
        // and no tab current (2.C3).
        compose.onNode(hasText(SETTINGS_TITLE) and androidx.compose.ui.test.isHeading()).assertExists()
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and androidx.compose.ui.test.isSelected()).assertCountEquals(0)
    }

    @Test
    fun change2_C1_anAddonsPageOpensOverTheShell() {
        shell()
        open()
        press("kept · Sample addon")
        compose.waitForIdle()
        assertIs<AddonPageScreen>(nav.lastItem)
        assertEquals(2, nav.size)
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription("Sample addon · kept") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun change2_C1_signOutGoesToWhosWatchingWhereAnotherAccountIsLeft() {
        val c = shell(account("Alex Urban", "alex.urban@example.com"), account("Anna", "anna@example.com"))
        open()
        press("sign out")
        compose.waitUntil(10_000) { nav.lastItem is AccountPickerScreen }
        compose.waitUntil(10_000) { runCatching { c.accountStore.snapshotBlocking().accounts.map { it.displayName } == listOf("Anna") }.getOrDefault(false) }
    }

    @Test
    fun change2_C1_signOutOfTheOnlyAccountGoesToSignIn() {
        val c = shell()
        open()
        press("sign out")
        compose.waitUntil(10_000) { nav.lastItem is AuthScreen }
        assertTrue(c.accountStore.snapshotBlocking().accounts.isEmpty())
    }

    @Test
    fun change2_C1_signOutAsksFirstWhereACastStops() {
        val c = shell(account("Alex Urban", "alex.urban@example.com"), account("Anna", "anna@example.com"))
        c.castingDeviceOf = { id -> "Living Room TV".takeIf { id == "Alex Urban" } }
        var left = 0
        c.leaveCasting = { _, _ -> left++; "Living Room TV" }

        open()
        press("sign out")
        compose.waitForIdle()
        // The menu is gone, the question stands, and nobody is signed out.
        compose.onAllNodes(isPopup()).assertCountEquals(0)
        compose.onNode(hasText("Casting on Living Room TV stops.")).assertExists()
        assertEquals(0, left)
        compose.onNode(hasText("cancel") and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.onAllNodes(hasText("Casting on Living Room TV stops.")).assertCountEquals(0)
        assertEquals("Alex Urban", c.accountStore.snapshotBlocking().activeAccount?.displayName)

        open()
        press("sign out")
        compose.onNode(hasText("sign out") and hasClickAction()).performClick()
        compose.waitUntil(10_000) { nav.lastItem is AccountPickerScreen }
        assertEquals(1, left)
        assertEquals(listOf("Anna"), c.accountStore.snapshotBlocking().accounts.map { it.displayName })
    }

    @Test
    fun change2_C1_itClosesWithBackATapOutsideItAndATapOnTheAvatar() {
        shell()
        open()
        val back = window()
        compose.runOnUiThread {
            back.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            back.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
        compose.waitForIdle()
        assertTrue(!isOpen(), "Back closes it")
        assertEquals(1, nav.size)

        open()
        val outside = window()
        compose.runOnUiThread {
            outside.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_OUTSIDE, -10f, -10f, 0))
        }
        compose.waitForIdle()
        assertTrue(!isOpen(), "a tap outside closes it")

        open()
        compose.onNode(avatar).performClick()
        compose.waitForIdle()
        assertTrue(!isOpen(), "a tap on the avatar closes it")
    }

    /** A keyboard in use: no finger since the window opened. */
    private fun keyboardInUse() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        keyboard = true
    }

    private var keyboard = false

    @Test
    fun change2_C1_withAKeyboardTheArrowsMoveAndEscGivesTheFocusBackToTheAvatar() {
        keyboardInUse()
        shell()
        compose.onNode(avatar).performSemantics(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onNode(avatar).assertIsFocused()
        compose.onNode(avatar).performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertTrue(isOpen(), "Enter opens it")

        item("account").assertIsFocused()
        for (next in listOf("watch history", "settings", "discover · Sample addon", "kept · Sample addon", "sign out", "account")) {
            compose.onNode(isPopup()).performKeyInput { pressKey(Key.DirectionDown) }
            item(next).assertIsFocused()
        }
        compose.onNode(isPopup()).performKeyInput { pressKey(Key.DirectionUp) }
        item("sign out").assertIsFocused()

        compose.onNode(isPopup()).performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        assertTrue(!isOpen(), "Esc closes it")
        compose.onNode(avatar).assertIsFocused()
    }

    @Test
    fun change2_C1_theAddonsPagesThatArriveWhileItIsOpenJoinIt() {
        val c = shell(read = false)
        open()
        assertEquals(listOf("account", "watch history", "settings", "sign out"), items())
        compose.whileTheScreensGoOn { c.contributions.read() }
        compose.waitUntil(10_000) { items().size == 6 }
        assertEquals(listOf("account", "watch history", "settings", "discover · Sample addon", "kept · Sample addon", "sign out"), items())
    }

    @Test
    fun change2_C1_aListThatFailsLeavesTheMenuItsOwnItems() {
        listFails = true
        val c = shell(read = false)
        compose.whileTheScreensGoOn { runCatching { c.contributions.read() } }
        open()
        assertEquals(listOf("account", "watch history", "settings", "sign out"), items())
        // Nothing else stands in it: no word of the failure.
        compose.onAllNodes(inMenu and hasText("couldn't", substring = true)).assertCountEquals(0)
    }

    @Test
    fun change2_C1_aPageSwitchedOffWhileItIsOpenLeavesIt() {
        val c = shell()
        open()
        assertEquals(listOf("account", "watch history", "settings", "discover · Sample addon", "kept · Sample addon", "sign out"), items())
        list = LIST.replace(Regex(",\\s*\\{[^}]*\"key\": \"kept\"[^}]*\\}"), "")
        assertTrue("\"kept\"" !in list)
        compose.whileTheScreensGoOn { c.contributions.read() }
        compose.waitUntil(10_000) { items().size == 5 }
        assertEquals(listOf("account", "watch history", "settings", "discover · Sample addon", "sign out"), items())
        assertTrue(isOpen(), "it stays open")
    }

    @Test
    @Config(qualifiers = "w780dp-h780dp-xhdpi")
    fun change2_C1_turnedSidewaysItStaysOpen() {
        // The phone upright: the tabs at the foot.
        room = DpSize(360.dp, 780.dp)
        shell()
        open()
        val foot = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasContentDescription(Section.Home.said)).fetchSemanticsNode().boundsInRoot
        assertTrue(foot.top > 600 * 2, "the tabs at the foot, $foot")
        // Turned: the app keeps its activity through a turn (it takes the
        // turn itself), and the frame gets the room of a phone on its side,
        // and the rail.
        room = DpSize(780.dp, 360.dp)
        compose.waitForIdle()
        val tab = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes().first().boundsInRoot
        assertTrue(tab.left < 80 * 2 && tab.top > 0, "the rail at the left, $tab")
        assertTrue(isOpen(), "the menu stays open as the phone turns")
        // In reading order: sideways the menu scrolls, and what is out of
        // view has no place on the screen to sort by.
        val said = compose.onAllNodes(inMenu and hasClickAction()).fetchSemanticsNodes().map { n ->
            (n.config.getOrNull(SemanticsProperties.ContentDescription) ?: n.config[SemanticsProperties.Text].map { it.text }).joinToString()
        }
        assertEquals(listOf("account", "watch history", "settings", "discover · Sample addon", "kept · Sample addon", "sign out"), said)
    }

    @Test
    fun change2_C9_aScreenReaderHearsWhoseMenuItIsAndWhetherItIsOpen() {
        screenReaderOn(compose.activity)
        shell()
        val closed = checkNotNull(AccessibilityNodes(compose.activity).of(compose.onNode(avatar).fetchSemanticsNode()))
        assertEquals("Alex Urban, user menu", closed.contentDescription)
        assertEquals("android.widget.Button", closed.className)
        assertEquals(0, closed.childCount, "nothing of its own under it")
        assertTrue(closed.offers(AccessibilityNodeInfo.ACTION_EXPAND) && !closed.offers(AccessibilityNodeInfo.ACTION_COLLAPSE))
        // Its state, said: not only the action it offers.
        assertEquals("collapsed", closed.stateDescription?.toString())

        compose.onNode(avatar).performSemantics(SemanticsActions.Expand)
        compose.waitForIdle()
        assertTrue(isOpen(), "a screen reader opens it")
        val opened = checkNotNull(AccessibilityNodes(compose.activity).of(compose.onNode(avatar).fetchSemanticsNode()))
        assertTrue(opened.offers(AccessibilityNodeInfo.ACTION_COLLAPSE) && !opened.offers(AccessibilityNodeInfo.ACTION_EXPAND))
        assertEquals("expanded", opened.stateDescription?.toString())
        // The menu by the same name.
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Alex Urban, user menu")).assertExists()

        compose.onNode(avatar).performSemantics(SemanticsActions.Collapse)
        compose.waitForIdle()
        assertTrue(!isOpen(), "and closes it")
        val again = checkNotNull(AccessibilityNodes(compose.activity).of(compose.onNode(avatar).fetchSemanticsNode()))
        assertEquals("collapsed", again.stateDescription?.toString())
    }

    /** Where the menu stands on the screen, in pixels. */
    private fun onScreen(): Rect {
        val view = window()
        val at = view.layoutParams as WindowManager.LayoutParams
        return Rect(at.x.toFloat(), at.y.toFloat(), (at.x + view.width).toFloat(), (at.y + view.height).toFloat())
    }

    /** Where the bar ends under [button], in the window: under its 1 dp
     *  rule, read from the drawn window. */
    private fun barFoot(button: Rect): Float {
        compose.waitForIdle()
        val root = compose.activity.window.decorView
        val picture = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(android.graphics.Canvas(picture)) }
        val rule = 0xFF1F2633.toInt()
        fun near(a: Int) = listOf(16, 8, 0).all { kotlin.math.abs(((a shr it) and 0xFF) - ((rule shr it) and 0xFF)) <= 6 }
        val x = (button.left - 4).toInt()
        return ((button.bottom.toInt() until picture.height).first { near(picture.getPixel(x, it)) } + 1 * 2).toFloat()
    }

    private fun underTheAvatarAndWhole(screen: Rect, fontScale: Float = 1f) {
        open()
        val button = compose.onNode(avatar).fetchSemanticsNode().boundsInWindow
        val menu = onScreen()
        // Upright the avatar is drawn 28 dp in its 48 dp to touch (2.C3): its
        // right edge 10 dp inside.
        val upright = screen.width < 600 * 2
        assertEquals(if (upright) button.right - 10 * 2 else button.right, menu.right, 1f, "its right edge on the avatar's")
        assertEquals(barFoot(button) + 4 * 2, menu.top, 2f, "4 dp under the bar")
        // It takes the focus from the window under it: Back and Esc reach
        // it, and a tap outside it doesn't press what is there.
        assertEquals(0, (window().layoutParams as WindowManager.LayoutParams).flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertTrue(menu.left >= 8 * 2 && menu.bottom <= screen.bottom, "$menu within $screen")
        // Everything in it can be reached, each word whole.
        for (word in listOf("account", "watch history", "settings", "discover · Sample addon", "kept · Sample addon", "sign out")) item(word).performScrollTo()
        compose.onAllNodes(inMenu and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes().forEach { n ->
                val results = mutableListOf<TextLayoutResult>()
                n.config[SemanticsActions.GetTextLayoutResult].action!!(results)
                val text = results.single()
                val px = with(text.layoutInput) { with(density) { style.fontSize.toPx() } }
                assertTrue(px >= 12 * 2 * fontScale - 0.5f, "\"${text.layoutInput.text}\" at $px px, at the phone's font size")
                assertEquals(text.layoutInput.text.length, text.getLineEnd(text.lineCount - 1), "\"${text.layoutInput.text}\" whole")
                assertTrue(!text.didOverflowHeight, "\"${text.layoutInput.text}\" whole")
                for (line in 0 until text.lineCount) {
                    assertTrue(text.getLineRight(line) - text.getLineLeft(line) <= text.size.width + 1, "\"${text.layoutInput.text}\" whole")
                }
            }
    }

    @Test
    fun change2_C1_uprightItOpensUnderTheAvatarWithinTheScreen() {
        shell()
        underTheAvatarAndWhole(Rect(0f, 0f, 720f, 1560f))
        assertEquals(248 * 2f, onScreen().width, 1f, "as wide as the figure draws it")
    }

    @Test
    @Config(fontScale = 2f)
    fun change2_C1_atTwiceTheFontSizeEveryWordIsWhole() {
        shell(account("Alexandra Maria Urban-Lindqvist", "alexandra.maria.urban.lindqvist@mail.example.com"))
        underTheAvatarAndWhole(Rect(0f, 0f, 720f, 1560f), fontScale = 2f)
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi", fontScale = 1.3f)
    fun change2_C1_sidewaysItScrollsWithinTheScreensHeight() {
        shell()
        underTheAvatarAndWhole(Rect(0f, 0f, 1560f, 720f), fontScale = 1.3f)
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi")
    fun change2_C1_sidewaysItKeepsClearOfTheSystemsBars() {
        shell()
        // The gesture bar along the foot, 24 dp, and the camera's cutout at
        // the left, 32 dp.
        val bars = androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, 24 * 2))
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout(), androidx.core.graphics.Insets.of(32 * 2, 0, 0, 0))
            .build()
        compose.runOnUiThread {
            val view = (compose.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
            androidx.core.view.ViewCompat.dispatchApplyWindowInsets(view, bars)
        }
        compose.waitForIdle()
        open()
        val menu = onScreen()
        assertTrue(menu.bottom <= (360 - 24 - 8) * 2 + 1, "the menu $menu ends 8 dp over the gesture bar")
        // Everything in it can still be reached.
        item("sign out").performScrollTo()
        val signOut = compose.onNode(inMenu and hasText("sign out")).fetchSemanticsNode().boundsInRoot
        assertTrue(signOut.height >= 48 * 2 - 1, "sign out whole, $signOut")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun change2_C1_onATabletItOpensUnderTheAvatarToo() {
        shell()
        underTheAvatarAndWhole(Rect(0f, 0f, 2560f, 1600f))
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performSemantics(
        key: androidx.compose.ui.semantics.SemanticsPropertyKey<androidx.compose.ui.semantics.AccessibilityAction<() -> Boolean>>,
    ) {
        val node = fetchSemanticsNode()
        compose.runOnUiThread { node.config[key].action!!() }
    }
}
