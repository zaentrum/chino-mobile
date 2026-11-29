package cloud.nalet.chino.mobile.ui.shell

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The tabs and the search as drawn (change 9.C11 of the specification, its
 * section 9.4.1): with words in the field no tab is the current one, a tab
 * closes the search and opens its view, and × empties the field and keeps it
 * open, with the keyboard. The shell is drawn whole against a server stood up
 * in the test, which answers a search as chino-api does and nothing else. The
 * title is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class TabClosesSearchTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path.orEmpty().startsWith("/api/v1/search")) {
                    MockResponse().setHeader("Content-Type", "application/json").setBody(
                        """{"product":"chino","items":[{"id":"m1","type":"movie","title":"Lantern Field","year":2011,"match":"prefix"}],"people":[],"source":"katalog"}""",
                    )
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

    /** The phone's keyboard, as the shell asks for it and sends it away. */
    private class Keyboard : SoftwareKeyboardController {
        var shown = 0
        var hidden = 0

        override fun show() {
            shown++
        }

        override fun hide() {
            hidden++
        }
    }

    private val keyboard = Keyboard()

    private fun openTheShell() {
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino"),
            )
        }
        val container = AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
        )
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides container,
                LocalSignInLauncher provides NoSignIn,
                LocalSoftwareKeyboardController provides keyboard,
            ) { Navigator(MainShellScreen()) }
        }
    }

    private val field get() = compose.onNode(hasSetTextAction())

    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun tab(section: Section) = compose.onNode(isTab and hasContentDescription(section.label))

    private fun currentTabs() = compose.onAllNodes(isTab and isSelected()).fetchSemanticsNodes().size

    private fun shows(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun words() = field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    /** Types [words] and waits for their results. */
    private fun search(words: String) {
        field.performTextInput(words)
        compose.waitUntil(20_000) { shows("Lantern Field") }
    }

    @Test
    fun change9_C11_whileTheResultsShowNoTabIsTheCurrentOne() {
        openTheShell()
        tab(Section.Home).assertIsSelected()

        search("lantern")

        assertEquals(0, currentTabs(), "no tab is the current one")
    }

    @Test
    fun change9_C11_aTabClosesTheSearchAndOpensItsView() {
        openTheShell()
        search("lantern")
        val hiddenBefore = keyboard.hidden

        tab(Section.Settings).performClick()
        compose.waitForIdle()

        // The field is empty, the keyboard is sent away, and the tab's own
        // view stands where the results stood. Whether the field still has
        // the focus is not looked at: the screen these tests draw on is not
        // in touch mode, and outside touch mode Android hands a focus that
        // was given up to the first thing that takes one - the field.
        assertEquals("", words())
        assertTrue(keyboard.hidden > hiddenBefore, "the keyboard closes")
        assertTrue(!shows("Lantern Field"), "the results are gone")
        assertTrue(shows("Auto-play next episode"), "the tab's view is open")
        tab(Section.Settings).assertIsSelected()
        assertEquals(1, currentTabs())
    }

    @Test
    fun change9_C11_theTabThatWasOpenClosesTheSearchToo() {
        openTheShell()
        tab(Section.Settings).performClick()
        search("lantern")

        tab(Section.Settings).performClick()
        compose.waitForIdle()

        assertEquals("", words())
        assertTrue(!shows("Lantern Field"), "the results are gone")
        assertTrue(shows("Auto-play next episode"), "the tab's view is open")
        tab(Section.Settings).assertIsSelected()
    }

    @Test
    fun change9_C11_theCrossEmptiesTheFieldAndKeepsItOpenWithTheKeyboard() {
        openTheShell()
        tab(Section.Settings).performClick()
        search("lantern")
        val shownBefore = keyboard.shown

        compose.onNode(hasContentDescription("Clear")).performClick()
        compose.waitForIdle()

        // The page comes back on the tab as it was; the field keeps the
        // focus and the keyboard is asked for.
        assertEquals("", words())
        field.assertIsFocused()
        assertTrue(keyboard.shown > shownBefore, "the keyboard stays")
        assertTrue(!shows("Lantern Field"), "the results are gone")
        assertTrue(shows("Auto-play next episode"), "the page is back")
        tab(Section.Settings).assertIsSelected()
    }

    /** The phone held sideways: the tabs stand as a rail. */
    @Test
    @Config(qualifiers = "w891dp-h411dp")
    fun change9_C11_theRailsTabsCloseTheSearchToo() {
        openTheShell()
        tab(Section.Home).assertIsSelected()

        search("lantern")
        assertEquals(0, currentTabs(), "no tab is the current one")

        tab(Section.Settings).performClick()
        compose.waitForIdle()

        assertEquals("", words())
        assertTrue(!shows("Lantern Field"), "the results are gone")
        tab(Section.Settings).assertIsSelected()
        assertEquals(1, currentTabs())
    }
}
