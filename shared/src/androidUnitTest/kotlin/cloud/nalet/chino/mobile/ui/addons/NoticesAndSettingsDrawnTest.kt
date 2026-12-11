package cloud.nalet.chino.mobile.ui.addons

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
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
import cloud.nalet.chino.mobile.data.addons.ADDONS
import cloud.nalet.chino.mobile.data.addons.ADDONS_SENTENCE
import cloud.nalet.chino.mobile.data.addons.LIST
import cloud.nalet.chino.mobile.data.addons.LIST_ETAG
import cloud.nalet.chino.mobile.data.addons.LIST_NONE
import cloud.nalet.chino.mobile.data.addons.TITLE_SINTEL
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
import cloud.nalet.chino.mobile.data.notices.OPEN_PAGE
import cloud.nalet.chino.mobile.ui.detail.DetailScreen
import cloud.nalet.chino.mobile.ui.notices.NoticesPolling
import cloud.nalet.chino.mobile.ui.notices.NoticesScreen
import cloud.nalet.chino.mobile.ui.player.AutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.LocalAutoCloseGuard
import cloud.nalet.chino.mobile.ui.settings.SettingsSection
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 19.C15: a notice that opens a page of its addon's (19.5.6) and settings'
 * group **addons** (19.10), drawn against a server stood up in the test that
 * answers as chino-api and portal-api do for the sample addon: the page
 * opened only where the person's list names it as a page for one thing,
 * never the notice's link in its place, and the group naming what the list
 * of the account signed in names.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp")
class NoticesAndSettingsDrawnTest {
    /**
     * The composition's coroutines on a dispatcher that runs them on the
     * test's thread. With the rule's own, one resumed by another thread runs
     * on that thread, as no phone runs it: then, about once in seven, the
     * notices and the list never saw that another account was signed in.
     */
    @get:Rule
    @OptIn(ExperimentalTestApi::class)
    val compose = createComposeRule(StandardTestDispatcher())

    private val app = RuntimeEnvironment.getApplication() as Application

    @Volatile private var list = LIST
    /** The list of a second account, Ben. */
    @Volatile private var bensList = LIST_NONE
    /** Holds Anna's list back until it is let go. */
    @Volatile private var listHeld: CountDownLatch? = null
    @Volatile private var annasNotices = notices(notice("n-page", "Sintel is kept", open = SINTEL))

    /** Every request: its method, path and bearer. */
    private val seen: MutableList<Triple<String, String, String?>> = Collections.synchronizedList(mutableListOf())

    /** The links handed to the system browser. */
    private val browsed: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val bearer = request.getHeader("Authorization")
                val ben = bearer == "Bearer tok-ben"
                seen += Triple(request.method.orEmpty(), path, bearer)
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{"extensions":true}}""")
                    path == "/api/portal/contributions/chino?schema=1" -> if (ben) {
                        json(bensList)
                    } else {
                        listHeld?.await(20, TimeUnit.SECONDS)
                        json(list).setHeader("ETag", LIST_ETAG)
                    }
                    path == "/api/v1/notices" -> json(if (ben) notices() else annasNotices)
                    path.startsWith("/api/v1/notices/") && request.method == "POST" -> json("{}")
                    path.startsWith("/api/portal/contributions/chino/sample/title?") -> json(TITLE_SINTEL)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    @After
    fun tearDown() {
        listHeld?.countDown()
        web.shutdown()
    }

    /** The phone, signed in to the test's server as Anna. */
    private fun phone(): AppContainer {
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
                    id = "anna", displayName = "Anna", email = "", accessToken = "tok-anna", refreshToken = "refresh-anna",
                    expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        return c
    }

    /** Ben signed in, in Anna's place. */
    private fun bensTurn(c: AppContainer) = runBlocking {
        c.accountStore.addOrUpdate(
            Account(
                id = "ben", displayName = "Ben", email = "", accessToken = "tok-ben", refreshToken = "refresh-ben",
                expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
            ),
            setActive = true,
        )
    }

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    private object SettingsHost : Screen {
        @Composable
        override fun Content() = SettingsSection()
    }

    /** The app over [first], as App has it: the navigator, with the
     *  notices and the list asked for beside it; the browser recorded. */
    private fun navigating(first: Screen, c: AppContainer = phone()): () -> Navigator {
        var nav: Navigator? = null
        val browser = object : UriHandler {
            override fun openUri(uri: String) {
                browsed += uri
            }
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalAutoCloseGuard provides remember { AutoCloseGuard() },
                LocalUriHandler provides browser,
            ) {
                Navigator(first) { n ->
                    nav = n
                    CurrentScreen()
                }
                NoticesPolling()
                ContributionsReading()
            }
        }
        return { nav!! }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun pressable(text: String) = compose.onAllNodes(
        hasText(text).and(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)),
        useUnmergedTree = true,
    ).fetchSemanticsNodes().isNotEmpty()

    /** Read under the list's lock: the server's thread adds to it meanwhile. */
    private fun asked(method: String, prefix: String, bearer: String? = null) = synchronized(seen) {
        seen.count { it.first == method && it.second.startsWith(prefix) && (bearer == null || it.third == bearer) }
    }

    /** The list's answer for Anna came, and what shows of it drawn. */
    private fun listAnswered() {
        compose.waitUntil(20_000) {
            compose.waitForIdle()
            asked("GET", "/api/portal/contributions/chino?schema=1") > 0
        }
        compose.waitForIdle()
    }

    @Test
    fun aNoticeThatNamesAPageForOneThingOffersItAndOpensItWithItsValues() {
        val nav = navigating(NoticesScreen())
        compose.waitUntil(20_000) { shows("Sintel is kept") && pressable(OPEN_PAGE) }
        // Its page, not a link.
        assertFalse(shows("Open Link"))
        assertFalse(shows("Open Title"))

        compose.onNode(hasText(OPEN_PAGE).and(hasClickAction()), useUnmergedTree = true).performClick()
        compose.waitUntil(20_000) {
            compose.waitForIdle()
            asked("GET", "/api/portal/contributions/chino/sample/title?id=3&kind=movie", "Bearer tok-anna") == 1
        }
        assertEquals(2, nav().size)
        assertTrue(nav().lastItem is AddonPageScreen)
        // Opening it read it.
        compose.waitUntil(10_000) { asked("POST", "/api/v1/notices/n-page/read") == 1 }
        assertTrue(browsed.isEmpty())
    }

    @Test
    fun openingTheNoticeItselfOpensItsPage() {
        val nav = navigating(NoticesScreen())
        compose.waitUntil(20_000) { pressable(OPEN_PAGE) }
        compose.onNodeWithText("Sintel is kept", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(2, nav().size)
        assertTrue(nav().lastItem is AddonPageScreen)
        compose.waitUntil(10_000) { asked("POST", "/api/v1/notices/n-page/read") == 1 }
    }

    @Test
    fun aNoticeWhosePageTheListDoesntNameOnlyReadsItAndNeverFollowsItsLink() {
        // The addon's page for one thing switched off.
        list = LIST.replace(Regex(",\\s*\\{[^}]*\"slot\": \"detail\"[^}]*\\}"), "")
        assertFalse("\"detail\"" in list)
        annasNotices = notices(notice("n-page", "Sintel is kept", open = SINTEL, link = "/i/demo-sintel"))
        val nav = navigating(NoticesScreen())
        compose.waitUntil(20_000) { shows("Sintel is kept") }
        listAnswered()
        assertFalse(shows(OPEN_PAGE))
        assertFalse(shows("Open Link"))

        compose.onNodeWithText("Sintel is kept", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { asked("POST", "/api/v1/notices/n-page/read") == 1 }
        compose.waitForIdle()
        assertEquals(1, nav().size)
        assertTrue(browsed.isEmpty())
        assertEquals(0, asked("GET", "/api/portal/contributions/chino/sample/title"))
    }

    @Test
    fun aNoticeNamingTheAddonsOwnPageOrAnotherAddonsOpensNothing() {
        annasNotices = notices(
            notice("n-own", "Something new to discover", open = """{"key":"discover","with":{}}"""),
            notice("n-other", "From another addon", open = SINTEL, addon = "other"),
        )
        navigating(NoticesScreen())
        compose.waitUntil(20_000) { shows("Something new to discover") && shows("From another addon") }
        listAnswered()
        assertFalse(shows(OPEN_PAGE))
    }

    @Test
    fun whileTheListIsAskedForNoPageIsOfferedAndOnceItAnswersItIs() {
        val held = CountDownLatch(1).also { listHeld = it }
        navigating(NoticesScreen())
        compose.waitUntil(20_000) { shows("Sintel is kept") }
        compose.waitUntil(20_000) {
            compose.waitForIdle()
            asked("GET", "/api/portal/contributions/chino?schema=1") > 0
        }
        assertFalse(shows(OPEN_PAGE))
        held.countDown()
        compose.waitUntil(20_000) { pressable(OPEN_PAGE) }
    }

    @Test
    fun aNoticeAboutATitleOpensTheTitleAndOffersThePage() {
        annasNotices = notices(notice("n-both", "Sintel is ready", open = SINTEL, itemId = "demo-sintel"))
        val nav = navigating(NoticesScreen())
        compose.waitUntil(20_000) { pressable("Open Title") && pressable(OPEN_PAGE) }
        // The notice opens its title first.
        compose.onNodeWithText("Sintel is ready", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(2, nav().size)
        assertTrue(nav().lastItem is DetailScreen)
        compose.runOnIdle { nav().pop() }
        compose.waitUntil(20_000) { pressable(OPEN_PAGE) }
        // Its page, by its own words.
        compose.onNode(hasText(OPEN_PAGE).and(hasClickAction()), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(2, nav().size)
        assertTrue(nav().lastItem is AddonPageScreen)
    }

    @Test
    fun aNoticeWithALinkAndNoPageStillOffersTheLink() {
        annasNotices = notices(notice("n-link", "Read the news", link = "/i/demo-sintel"))
        navigating(NoticesScreen())
        compose.waitUntil(20_000) { pressable("Open Link") }
        listAnswered()
        assertFalse(shows(OPEN_PAGE))
        compose.onNode(hasText("Open Link").and(hasClickAction()), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(listOf(web.url("/i/demo-sintel").toString()), browsed.toList())
    }

    @Test
    fun anotherAccountNeverOpensAPageFromTheNoticesOfTheOneBefore() {
        // Ben is offered the same page; Anna's notice still goes with her.
        bensList = LIST
        val c = phone()
        val nav = navigating(NoticesScreen(), c)
        compose.waitUntil(20_000) { pressable(OPEN_PAGE) }
        bensTurn(c)
        compose.waitUntil(20_000) {
            compose.waitForIdle()
            asked("GET", "/api/v1/notices", "Bearer tok-ben") > 0 && asked("GET", "/api/portal/contributions/chino?schema=1", "Bearer tok-ben") > 0
        }
        compose.waitForIdle()
        assertFalse(shows("Sintel is kept"))
        assertFalse(shows(OPEN_PAGE))
        assertEquals(1, nav().size)
        assertEquals(0, asked("GET", "/api/portal/contributions/chino/sample/title"))
    }

    // ─── settings ────────────────────────────────────────────────────────────

    @Test
    fun settingsNameWhatEachAddonAddsLast() {
        navigating(SettingsHost)
        compose.waitUntil(20_000) { shows(ADDONS) }
        assertTrue(shows(ADDONS_SENTENCE))
        // One row: its name, then what it adds, said as one.
        val row = compose.onNode(hasText("Sample addon").and(hasText("search · a title's page · pages")))
        row.fetchSemanticsNode()
        // Last: below the group before it, subtitles.
        val heading = compose.onNodeWithText(ADDONS, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val subtitles = compose.onAllNodes(hasText("Subtitles"), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        assertTrue(subtitles.isNotEmpty() && subtitles.all { it.bottom <= heading.top }, "subtitles $subtitles, addons $heading")
        // Nothing in it to press.
        assertEquals(0, compose.onAllNodes(hasText("Sample addon").and(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))).fetchSemanticsNodes().size)
    }

    @Test
    fun settingsHaveNoGroupWhereTheListNamesNothing() {
        list = LIST_NONE
        navigating(SettingsHost)
        compose.waitUntil(20_000) { shows("Subtitles") }
        listAnswered()
        assertFalse(shows(ADDONS))
        assertFalse(shows(ADDONS_SENTENCE))
    }

    @Test
    fun theGroupIsTheAccountsSignedIn() {
        val c = phone()
        navigating(SettingsHost, c)
        compose.waitUntil(20_000) { shows("Sample addon") }
        bensTurn(c)
        compose.waitUntil(20_000) {
            compose.waitForIdle()
            asked("GET", "/api/portal/contributions/chino?schema=1", "Bearer tok-ben") > 0
        }
        compose.waitForIdle()
        assertFalse(shows(ADDONS))
        assertFalse(shows("Sample addon"))
    }

    private companion object {
        const val SINTEL = """{"key":"title","with":{"id":"3","kind":"movie"}}"""

        /** A notice as portal-api posts it for the sample addon. */
        fun notice(
            id: String,
            title: String,
            open: String? = null,
            link: String = "",
            itemId: String = "",
            addon: String = "sample",
        ): String {
            val o = if (open == null) "" else ""","open":$open"""
            return """{"id":"$id","addon":"$addon","addonTitle":"Sample addon","addonIcon":"puzzle","title":"$title",""" +
                """"body":"","link":"$link","itemId":"$itemId"$o,"createdAt":"2026-12-10T22:56:08Z","readAt":null}"""
        }

        fun notices(vararg n: String) = """{"notices":[${n.joinToString(",")}],"unread":${n.size},"available":true}"""
    }
}
