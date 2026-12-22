package cloud.nalet.chino.mobile.ui.onboarding

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.CurrentScreen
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
import cloud.nalet.chino.mobile.drawnComposeRule
import cloud.nalet.chino.mobile.ui.auth.AuthScreen
import cloud.nalet.chino.mobile.ui.auth.breakableHost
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Before sign-in, as drawn on a phone held upright, with the platform's own
 * text layout: connect to a server in
 * the words and parts of figure 3.2 (3.C1), and sign in in those of figure
 * 3.5 (3.C6).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StartWordsDrawnTest {
    @get:Rule
    val compose = drawnComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** Holds the server's answers back until it is let go. */
    private val held = CountDownLatch(1)
    @Volatile private var holding = false

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (holding) held.await(20, TimeUnit.SECONDS)
                // Something answers, but no chino server: the check ends there.
                return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"product":"other"}""")
            }
        }
        start()
    }

    private val made = mutableListOf<AppContainer>()

    @After
    fun tearDown() {
        held.countDown()
        made.forEach { it.close() }
        web.shutdown()
    }

    /** The sign-in page: it answers [result], and counts how often it was
     *  opened. */
    private class Page : SignInLauncher {
        @Volatile var result: SignInResult = SignInResult.Cancelled
        @Volatile var opened = 0
        override suspend fun signIn(): SignInResult {
            opened++
            return result
        }
    }

    private val page = Page()

    private lateinit var nav: Navigator

    /** The phone with no account, [server] stored as the one connected
     *  (none: a newly installed app), on [first]. */
    private fun phone(first: Screen, server: String?) {
        runBlocking {
            val store = PlatformServerConfigStoreFactory(app).create()
            store.clear()
            if (server != null) store.save(ServerConfig(baseUrl = server, issuer = "$server/auth", clientId = "chino"))
        }
        val c = AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
        ).also { made += it }
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalSignInLauncher provides page) {
                Navigator(first) { n ->
                    nav = n
                    CurrentScreen()
                }
            }
        }
        compose.waitForIdle()
    }

    private fun count(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().size

    private val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
    private val busy = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "busy")

    private fun density() = app.resources.displayMetrics.density

    private fun width(matcher: SemanticsMatcher) = compose.onNode(matcher).fetchSemanticsNode().boundsInRoot.width

    /** The text layout of the one node [matcher] finds. */
    private fun layoutOf(matcher: SemanticsMatcher): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(matcher, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single()
    }

    /** The sign-in heading's lines as drawn, without the marks that only
     *  say where a line may end. */
    private fun headingLines(): List<String> {
        val l = layoutOf(isHeading() and hasText("sign in", substring = true))
        val text = l.layoutInput.text.text
        return (0 until l.lineCount).map { i ->
            text.substring(l.getLineStart(i), l.getLineEnd(i)).filter { it != '\u200B' && it != '\u2060' && it != '\n' }.trim()
        }
    }

    /** A server that isn't there: sign in is offered at once. */
    private fun goneServer(path: String = "/api"): String {
        val gone = MockWebServer().apply { start() }
        return gone.url(path).toString().also { gone.shutdown() }
    }

    @Test
    fun change3_C1_connectToAServerHasTheWordsAndPartsOfFigure3_2() {
        // A server connected to before on this phone, so recent is listed.
        runBlocking { PlatformServerConfigStoreFactory(app).create().addRecent("https://media.example.org") }
        phone(AddServerScreen(), server = null)
        assertEquals(1, count(hasText("connect to a server") and isHeading()))
        assertEquals(START_HEADING_SIZE, layoutOf(hasText("connect to a server") and isHeading()).layoutInput.style.fontSize)
        // No sentence under the heading.
        assertEquals(0, count(hasText("Enter the address of your Chino server.")))
        // The design system's field, labelled, with its hint, focused as the
        // screen opens.
        assertEquals(1, count(hasText("Server address")))
        assertEquals(1, count(hasText("The app adds https:// when you leave it out.")))
        val field = hasSetTextAction() and hasContentDescription("Server address")
        assertEquals(1, count(field and isFocused()))
        // connect, the primary button, across the width as the field is.
        assertEquals(1, count(hasText("connect") and button))
        // The column is the screen's width less 24 dp each side.
        val column = compose.onRoot().fetchSemanticsNode().boundsInRoot.width - 2 * 24 * density()
        assertTrue(abs(width(hasText("connect") and button) - column) < 1f, "connect across the width")
        // recent, headed in lowercase, a standard button a server.
        assertEquals(1, count(hasText("recent") and isHeading()))
        assertEquals(1, count(hasText(breakableHost("media.example.org")) and button))
        // Not from settings: no cancel.
        assertEquals(0, count(hasText("cancel")))
        for (old in listOf("Connect to your server", "Connect", "Recent", "Cancel")) assertEquals(0, count(hasText(old)), old)
    }

    /** A recent server's button, whose host does not fit on a line at the
     *  largest text size: broken only after a dot, as sign in's heading
     *  (issue 67). */
    @Test
    @Config(fontScale = 2f)
    fun change3_C1_aRecentServersHostBreaksOnlyAfterADotAtTheLargestText() {
        val host = "films.media.example.org"
        runBlocking { PlatformServerConfigStoreFactory(app).create().addRecent("https://$host") }
        phone(AddServerScreen(), server = null)
        val l = layoutOf(hasText("films", substring = true) and hasParent(button))
        val text = l.layoutInput.text.text
        val lines = (0 until l.lineCount).map { i ->
            text.substring(l.getLineStart(i), l.getLineEnd(i)).filter { it != '\u200B' && it != '\u2060' }
        }
        assertEquals(host, lines.joinToString(""), "$lines")
        assertTrue(lines.size >= 2, "the host is broken at 360 dp: $lines")
        lines.dropLast(1).forEach { assertTrue(it.endsWith("."), "a line ends after a dot: $lines") }
    }

    @Test
    fun change3_C1_fromSettingsItIsHeadedChangeServerWithCancelAQuietButton() {
        phone(AddServerScreen(changeServer = true), server = web.url("/api").toString())
        assertEquals(1, count(hasText("change server") and isHeading()))
        assertEquals(1, count(hasText("cancel") and button))
        assertEquals(0, count(hasText("Change server")))
    }

    @Test
    fun change3_C6_signInHasTheWordsAndPartsOfFigure3_5() {
        val base = goneServer()
        phone(AuthScreen(), server = base)
        val host = base.substringAfter("://").substringBefore("/")
        compose.waitUntil(10_000) { count(hasText("sign in") and button) == 1 && count(busy) == 0 }
        assertEquals(listOf("sign in to", host), headingLines())
        assertEquals(1, count(hasText("The server's sign-in page opens in your browser.")))
        // change server, the quiet button, opens connect to a server.
        assertEquals(1, count(hasText("change server") and button))
        for (old in listOf("Chino", "Sign in", "Change server")) assertEquals(0, count(hasText(old)), old)
        assertEquals(0, count(hasText("Movies and series", substring = true)))
        compose.onNode(hasText("change server") and button).performClick()
        compose.waitForIdle()
        assertIs<AddServerScreen>(nav.lastItem)
    }

    @Test
    fun change3_C6_signInIsBusyWhileTheServerIsAskedAgainNeverASpinnerInItsPlace() {
        holding = true
        phone(AuthScreen(), server = web.url("/api").toString())
        // While the server is asked: sign in is there, busy.
        compose.waitUntil(10_000) { count(hasText("sign in") and button and busy) == 1 }
        assertEquals(1, count(hasText("change server") and button))
        // Its answer in: sign in no longer busy.
        held.countDown()
        compose.waitUntil(10_000) { count(hasText("sign in") and button) == 1 && count(busy) == 0 }
    }

    /** A host of four labels, 29 characters, one of them with a hyphen. */
    private val longHost = "films.home-server.example.org"

    /** The sign-in heading: "sign in to", then the host, broken only after
     *  a dot, every label whole, in the connect heading's size. */
    private fun theHostBreaksOnlyAfterADot() {
        phone(AuthScreen(), server = "https://$longHost/api")
        val lines = headingLines()
        assertEquals("sign in to", lines.first(), "$lines")
        assertEquals(longHost, lines.drop(1).joinToString(""), "$lines")
        assertTrue(lines.size >= 3, "the host is broken at 360 dp: $lines")
        lines.drop(1).dropLast(1).forEach { assertTrue(it.endsWith("."), "a line ends after a dot: $lines") }
        assertEquals(START_HEADING_SIZE, layoutOf(isHeading() and hasText("sign in", substring = true)).layoutInput.style.fontSize)
    }

    @Test
    fun change3_C6_aLongHostBreaksOnlyAfterADot() = theHostBreaksOnlyAfterADot()

    /** At the heading's 22 sp a line of a 360 dp phone holds 23 characters. */
    @Test
    fun change3_C6_aHostOf23CharactersStandsWholeOnItsOwnLine() {
        val host = "films.media.example.org"
        phone(AuthScreen(), server = "https://$host/api")
        assertEquals(listOf("sign in to", host), headingLines())
    }

    @Test
    @Config(fontScale = 2f)
    fun change3_C6_aLongHostBreaksOnlyAfterADotAtTheLargestText() = theHostBreaksOnlyAfterADot()

    /** The mark above the heading: one line, inside its box, whatever the
     *  text size. */
    private fun theMarkStaysWhole(box: Float = 56f) {
        val l = layoutOf(hasText(">c"))
        assertEquals(1, l.lineCount)
        assertTrue(!l.hasVisualOverflow, "the mark is drawn whole")
        val size = compose.onNode(hasText(">c"), useUnmergedTree = true).fetchSemanticsNode().size
        val boxPx = box * density()
        assertTrue(size.width <= boxPx && size.height <= boxPx, "the mark inside its $box dp: $size")
    }

    @Test
    @Config(fontScale = 2f)
    fun change3_C1_theMarkDoesntGrowOrWrapAtTheLargestText() {
        phone(AddServerScreen(), server = null)
        theMarkStaysWhole()
    }

    @Test
    @Config(fontScale = 2f)
    fun change3_C1_thePlaceholderIsNeverCutInsideAWordAtTheLargestText() {
        phone(AddServerScreen(), server = null)
        val l = layoutOf(hasText("media.example.com"))
        assertEquals(1, l.lineCount)
        // Whole, or ending in the ellipsis.
        assertTrue(!l.hasVisualOverflow || l.isLineEllipsized(0), "the placeholder whole or with an ellipsis")
    }

    @Test
    @Config(fontScale = 2f)
    fun change3_C6_theMarkDoesntGrowOrWrapAtTheLargestText() {
        phone(AuthScreen(), server = goneServer())
        theMarkStaysWhole()
    }

    @Test
    fun change3_C6_backFromThePageWithoutSigningInTheScreenIsAsItWas() {
        page.result = SignInResult.Cancelled
        phone(AuthScreen(), server = goneServer())
        compose.waitUntil(10_000) { count(hasText("sign in") and button) == 1 && count(busy) == 0 }
        compose.onNode(hasText("sign in") and button).performClick()
        compose.waitUntil(10_000) { page.opened == 1 && count(busy) == 0 }
        // As it was: sign in and change server, no sentence, no try again.
        assertEquals(1, count(hasText("sign in") and button))
        assertEquals(1, count(hasText("change server") and button))
        assertEquals(0, count(hasText("try again")))
        assertEquals(0, count(hasText("User cancelled flow")))
    }

    @Test
    fun change3_C6_aPageThatFailedSaysWhyWithTryAgain() {
        page.result = SignInResult.Error("Network error")
        phone(AuthScreen(), server = goneServer())
        compose.waitUntil(10_000) { count(hasText("sign in") and button) == 1 && count(busy) == 0 }
        compose.onNode(hasText("sign in") and button).performClick()
        compose.waitUntil(10_000) { count(hasText("Network error")) == 1 }
        assertEquals(1, count(hasText("try again") and button))
        assertEquals(1, count(hasText("change server") and button))
    }
}
