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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.addons.LIST
import cloud.nalet.chino.mobile.data.addons.LIST_NONE
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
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
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    @Volatile private var list = LIST

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/config" -> json("""{"product":"chino","features":{"extensions":true}}""")
                "/api/portal/contributions/chino?schema=1" -> json(list)
                else -> MockResponse().setResponseCode(404)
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

    private fun account(name: String, email: String) = Account(
        id = name, displayName = name, email = email, accessToken = "access", refreshToken = null,
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    /** The shell with [accounts] on the phone, the first signed in. */
    private fun shell(vararg accounts: Account = arrayOf(account("Alex Urban", "alex.urban@example.com"))): AppContainer {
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
            accounts.reversed().forEach { c.accountStore.addOrUpdate(it, setActive = true) }
            c.contributions.accountChanged()
            c.contributions.read()
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalShellTabs provides remember { ShellTabs() },
            ) {
                ChinoTheme {
                    val input = LocalInputModeManager.current
                    LaunchedEffect(keyboard) { if (keyboard) input.requestInputMode(InputMode.Keyboard) }
                    Navigator(MainShellScreen()) {
                        nav = it
                        CurrentScreen()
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
        assertEquals(listOf("account", "settings", "discover · Sample addon", "kept · Sample addon", "sign out"), items())
        // Who is signed in, heard as one, above them all.
        val who = compose.onNode(inMenu and hasText("Alex Urban") and hasText("alex.urban@example.com")).fetchSemanticsNode().boundsInRoot
        val all = compose.onAllNodes(inMenu and hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
        assertTrue(who.bottom <= all.first().top, "$who over $all")
        // Each a finger high, and a rule with its room between the groups:
        // over account, over the pages, over sign out.
        all.forEach { assertTrue(it.height >= 48 * 2, "an item $it") }
        val gaps = all.zipWithNext { above, below -> below.top - above.bottom }
        assertEquals(listOf(0f, 9 * 2f, 0f, 9 * 2f), gaps)
    }

    @Test
    fun change2_C1_withoutAPageOfAnAddonItsGroupIsntThere() {
        list = LIST_NONE
        shell()
        open()
        assertEquals(listOf("account", "settings", "sign out"), items())
        val all = compose.onAllNodes(inMenu and hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
        // One rule between settings and sign out.
        assertEquals(9 * 2f, all[2].top - all[1].bottom)
    }

    @Test
    fun change2_C1_accountOpensTheAccountPageAndSettingsTheSettings() {
        shell()
        open()
        item("account").performClick()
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
        item("settings").performClick()
        compose.waitForIdle()
        assertEquals(1, nav.size)
        assertTrue(!isOpen())
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasContentDescription(Section.Settings.label)).assertIsSelected()
    }

    @Test
    fun change2_C1_anAddonsPageOpensOverTheShell() {
        shell()
        open()
        item("kept · Sample addon").performClick()
        compose.waitForIdle()
        assertIs<AddonPageScreen>(nav.lastItem)
        assertEquals(2, nav.size)
        compose.onNode(hasContentDescription("Sample addon · kept") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading), useUnmergedTree = true).assertExists()
    }

    @Test
    fun change2_C1_signOutGoesToWhosWatchingWhereAnotherAccountIsLeft() {
        val c = shell(account("Alex Urban", "alex.urban@example.com"), account("Anna", "anna@example.com"))
        open()
        item("sign out").performClick()
        compose.waitUntil(10_000) { nav.lastItem is AccountPickerScreen }
        assertEquals(listOf("Anna"), c.accountStore.snapshotBlocking().accounts.map { it.displayName })
    }

    @Test
    fun change2_C1_signOutOfTheOnlyAccountGoesToSignIn() {
        val c = shell()
        open()
        item("sign out").performClick()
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
        item("sign out").performClick()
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
        item("sign out").performClick()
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
        for (next in listOf("settings", "discover · Sample addon", "kept · Sample addon", "sign out", "account")) {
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
    fun change2_C9_aScreenReaderHearsWhoseMenuItIsAndWhetherItIsOpen() {
        screenReaderOn(compose.activity)
        shell()
        val closed = checkNotNull(AccessibilityNodes(compose.activity).of(compose.onNode(avatar).fetchSemanticsNode()))
        assertEquals("Alex Urban, user menu", closed.contentDescription)
        assertEquals("android.widget.Button", closed.className)
        assertEquals(0, closed.childCount, "nothing of its own under it")
        assertTrue(closed.offers(AccessibilityNodeInfo.ACTION_EXPAND) && !closed.offers(AccessibilityNodeInfo.ACTION_COLLAPSE))

        compose.onNode(avatar).performSemantics(SemanticsActions.Expand)
        compose.waitForIdle()
        assertTrue(isOpen(), "a screen reader opens it")
        val opened = checkNotNull(AccessibilityNodes(compose.activity).of(compose.onNode(avatar).fetchSemanticsNode()))
        assertTrue(opened.offers(AccessibilityNodeInfo.ACTION_COLLAPSE) && !opened.offers(AccessibilityNodeInfo.ACTION_EXPAND))
        // The menu by the same name.
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Alex Urban, user menu")).assertExists()

        compose.onNode(avatar).performSemantics(SemanticsActions.Collapse)
        compose.waitForIdle()
        assertTrue(!isOpen(), "and closes it")
    }

    /** Where the menu stands on the screen, in pixels. */
    private fun onScreen(): Rect {
        val view = window()
        val at = view.layoutParams as WindowManager.LayoutParams
        return Rect(at.x.toFloat(), at.y.toFloat(), (at.x + view.width).toFloat(), (at.y + view.height).toFloat())
    }

    private fun underTheAvatarAndWhole(screen: Rect, fontScale: Float = 1f) {
        open()
        val button = compose.onNode(avatar).fetchSemanticsNode().boundsInWindow
        val menu = onScreen()
        assertEquals(button.right, menu.right, 1f, "its right edge on the avatar's")
        // The bar ends 14 dp under the 36 dp avatar in its 63 dp row, and a
        // 1 dp rule under that.
        assertEquals(button.bottom + (14 + 4) * 2, menu.top, 2f, "4 dp under the bar")
        // It takes the focus from the window under it: Back and Esc reach
        // it, and a tap outside it doesn't press what is there.
        assertEquals(0, (window().layoutParams as WindowManager.LayoutParams).flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertTrue(menu.left >= 8 * 2 && menu.bottom <= screen.bottom, "$menu within $screen")
        // Everything in it can be reached, each word whole.
        for (word in listOf("account", "settings", "discover · Sample addon", "kept · Sample addon", "sign out")) item(word).performScrollTo()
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
