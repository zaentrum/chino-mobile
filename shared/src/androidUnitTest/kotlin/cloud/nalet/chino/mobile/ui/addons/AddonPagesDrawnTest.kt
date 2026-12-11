package cloud.nalet.chino.mobile.ui.addons

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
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
import cloud.nalet.chino.mobile.data.addons.AddonRoute
import cloud.nalet.chino.mobile.data.addons.COULDNT_LOAD_PAGE
import cloud.nalet.chino.mobile.data.addons.Contribution
import cloud.nalet.chino.mobile.data.addons.DISCOVER
import cloud.nalet.chino.mobile.data.addons.FIND_EL
import cloud.nalet.chino.mobile.data.addons.HandClock
import cloud.nalet.chino.mobile.data.addons.KEPT
import cloud.nalet.chino.mobile.data.addons.LIST
import cloud.nalet.chino.mobile.data.addons.LIST_ETAG
import cloud.nalet.chino.mobile.data.addons.LIST_NONE
import cloud.nalet.chino.mobile.data.addons.Leads
import cloud.nalet.chino.mobile.data.addons.TITLE_SINTEL
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
import cloud.nalet.chino.mobile.ui.detail.DetailScreen
import cloud.nalet.chino.mobile.ui.profile.ProfileScreen
import cloud.nalet.chino.mobile.ui.search.SearchResultsSection
import cloud.nalet.chino.mobile.ui.player.AutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.LocalAutoCloseGuard
import cloud.nalet.chino.mobile.ui.shell.MainShellScreen
import cloud.nalet.chino.mobile.ui.shell.Section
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 19.C15: an addon's pages on a phone (19.5.3 to 19.5.5) as drawn, against a
 * server stood up in the test that answers as portal-api does for the sample
 * addon: the page in the frame under its name, what its cards open, a page
 * that waits, one that is gone, and the pages where the avatar leads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp")
class AddonPagesDrawnTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application

    @Volatile private var list = LIST
    /** The list of a second account, Ben. */
    @Volatile private var bensList = LIST_NONE
    /** The list answered 503, as a busy server. */
    @Volatile private var listFails = false
    @Volatile private var discover = MockResponse().setHeader("Content-Type", "application/json").setBody(DISCOVER)
    /** Holds the discover page's answer back until it is let go. */
    @Volatile private var discoverHeld: CountDownLatch? = null
    /** Discover's answers let go of. */
    private val discoverLetGo = AtomicInteger()
    /** Discover leaves the list as its read is answered. */
    @Volatile private var discoverLeavesTheList = false

    /** Every request, with its bearer. */
    private val seen: MutableList<Pair<String, String?>> = Collections.synchronizedList(mutableListOf())

    /** A title's section of cards, as the sample addon answers it for Sintel. */
    private val more = """{"addon":"sample","key":"more","template":"cards","title":"more open titles","items":[
        {"line": "2008", "open": {"item": "demo-big-buck-bunny"}, "title": "Big Buck Bunny"}]}"""

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                seen += path to request.getHeader("Authorization")
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{"extensions":true}}""")
                    path == "/api/portal/contributions/chino?schema=1" -> when {
                        listFails -> MockResponse().setResponseCode(503)
                        request.getHeader("Authorization") == "Bearer tok-ben" -> json(bensList)
                        else -> json(list).setHeader("ETag", LIST_ETAG)
                    }
                    path.startsWith("/api/portal/contributions/chino/sample/discover") -> {
                        discoverHeld?.await(20, TimeUnit.SECONDS)
                        if (discoverLeavesTheList) list = LIST.replace(Regex(",\\s*\\{[^}]*\"key\": \"discover\"[^}]*\\}"), "")
                        discover.also { discoverLetGo.incrementAndGet() }
                    }
                    path.startsWith("/api/portal/contributions/chino/sample/kept") -> json(KEPT)
                    path.startsWith("/api/portal/contributions/chino/sample/find?") -> json(FIND_EL)
                    path.startsWith("/api/portal/contributions/chino/sample/more?") -> json(more)
                    path.startsWith("/api/portal/contributions/chino/sample/title?") -> json(TITLE_SINTEL)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    @After
    fun tearDown() {
        web.shutdown()
    }

    /** The phone, signed in to the test's server; its list read where [read]. */
    private fun phone(read: Boolean = true): AppContainer {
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
            c.contributions.accountChanged()
            if (read) c.contributions.read()
        }
        return c
    }

    /** Where the page's cards led, its steps back, and the tabs pressed. */
    private val went: MutableList<Leads> = Collections.synchronizedList(mutableListOf())
    private var backs = 0
    private val tabs = mutableListOf<Section>()

    private var showing by mutableStateOf(true)

    private fun open(route: AddonRoute, c: AppContainer = phone()) {
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalAddonGo provides AddonGo { went += it }) {
                if (showing) AddonPage(route, onBack = { backs++ }, onTab = { tabs += it })
            }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun says(said: String) =
        compose.onAllNodes(hasContentDescription(said), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun isHeading(said: String) = compose.onAllNodes(
        hasContentDescription(said).and(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)),
        useUnmergedTree = true,
    ).fetchSemanticsNodes().isNotEmpty()

    private fun opens(said: String) = compose.onAllNodes(
        hasContentDescription(said).and(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)),
        useUnmergedTree = true,
    ).fetchSemanticsNodes().isNotEmpty()

    private fun asked(prefix: String) = seen.count { it.first.startsWith(prefix) }

    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    @Test
    fun aPageShowsItsRowsUnderItsNameInPlaceOfTheBarAndTheTabsStay() {
        open(AddonRoute("sample", "discover"))
        compose.waitUntil(20_000) { shows("new open films") && says("Spring, 2019") }

        // The bar: the back arrow, and the addon's name and the page's title
        // as one heading.
        assertTrue(isHeading("Sample addon · discover"))
        assertTrue(says("Back"))
        // A row with nothing in it is left out with its title.
        assertFalse(shows("a row with nothing in it"))
        // Its cards as wide as a title page's rows'.
        val card = compose.onNodeWithContentDescription("Spring, 2019", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(168f, with(compose.density) { card.width.toDp().value }, 0.5f)

        // A card opens the addon's page for one thing the list names.
        compose.onNodeWithContentDescription("Spring, 2019", useUnmergedTree = true).performClick()
        assertEquals(listOf<Leads>(Leads.Page(AddonRoute("sample", "title", mapOf("id" to "7", "kind" to "movie")))), went.toList())

        // The tabs stay, and a tab goes back to the shell.
        compose.onNodeWithContentDescription("Movies", useUnmergedTree = true).performClick()
        assertEquals(listOf(Section.Movies), tabs)
        compose.onNodeWithContentDescription("Back", useUnmergedTree = true).performClick()
        assertEquals(1, backs)

        // Asked of portal-api with the account's bearer; its pictures go
        // without it.
        val ofTheAddon = seen.filter { it.first.startsWith("/api/portal/contributions/chino/sample/") }.distinct()
        assertEquals(listOf("/api/portal/contributions/chino/sample/discover" to "Bearer tok-anna"), ofTheAddon.filter { "/pictures/" !in it.first })
        assertTrue(ofTheAddon.filter { "/pictures/" in it.first }.all { it.second == null })
    }

    @Test
    fun aListPageShowsItsRowsWithTheirMenus() {
        open(AddonRoute("sample", "kept"))
        compose.waitUntil(20_000) { shows("Pioneer One") }
        assertTrue(isHeading("Sample addon · kept"))
        assertTrue(says("actions for Pioneer One"))
    }

    @Test
    fun aPageForOneThingIsAskedWithItsValuesAndNamedByItsAddon() {
        open(AddonRoute("sample", "title", mapOf("kind" to "movie", "id" to "3")))
        compose.waitUntil(20_000) { shows("Big Buck Bunny") }
        // Named by the addon alone, as no heading: the page is named by what
        // it shows.
        assertTrue(says("Sample addon"))
        assertFalse(isHeading("Sample addon"))
        assertEquals(1, asked("/api/portal/contributions/chino/sample/title?id=3&kind=movie"))
        // A card of the section opens the addon's page for it.
        assertTrue(opens("Big Buck Bunny, 2008"))
    }

    @Test
    fun aPageWhoseListIsStillAskedShowsNothingForFourTenthsThenBlocks() {
        val clock = HandClock()
        val c = phone(read = false)
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalPageTimers provides clock) {
                if (showing) AddonPage(AddonRoute("sample", "discover"), onBack = { backs++ }, onTab = {})
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { clock.advance(399) }
        assertFalse(says(LOADING_NAME))
        compose.runOnIdle { clock.advance(1) }
        compose.waitUntil(2_000) { says(LOADING_NAME) }
        assertEquals(0, backs)
    }

    @Test
    fun aPageGoneBeforeItsBlocksStopsTheirTimer() {
        val clock = HandClock()
        val c = phone(read = false)
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalPageTimers provides clock) {
                if (showing) AddonPage(AddonRoute("sample", "discover"), onBack = { backs++ }, onTab = {})
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { clock.advance(399) }
        assertEquals(1, compose.runOnIdle { clock.armed })
        // Gone before its time: the timer stops with it.
        showing = false
        compose.waitForIdle()
        assertEquals(0, compose.runOnIdle { clock.armed })
    }

    @Test
    fun aPageTheListNoLongerNamesGoesBackOnceAndTheListIsAskedAgain() {
        val c = phone()
        val before = asked("/api/portal/contributions/chino?schema=1")
        open(AddonRoute("sample", "gone"), c)
        compose.waitUntil(10_000) { backs > 0 && asked("/api/portal/contributions/chino?schema=1") > before }
        compose.waitForIdle()
        assertEquals(1, backs)
    }

    @Test
    fun aPageWhoseReadAnswersGoneGoesBackOnce() {
        discover = MockResponse().setResponseCode(404)
        open(AddonRoute("sample", "discover"))
        compose.waitUntil(10_000) { backs > 0 }
        compose.waitForIdle()
        assertEquals(1, backs)
    }

    @Test
    fun aPageGoneTwiceGoesBackOnce() {
        // Its read answers that it is gone, and the list asked again no
        // longer names it: two reasons to go, one step back.
        discover = MockResponse().setResponseCode(404)
        discoverLeavesTheList = true
        val c = phone()
        open(AddonRoute("sample", "discover"), c)
        compose.waitUntil(10_000) { backs > 0 }
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            c.contributions.view.value.contributions.none { it.key == "discover" }
        }
        compose.waitForIdle()
        assertEquals(1, backs)
    }

    @Test
    fun aPageThatWentBeforeItsAnswerSettlesNothing() {
        // Its read answers that it is gone, but only once the page went.
        discover = MockResponse().setResponseCode(404)
        val held = CountDownLatch(1).also { discoverHeld = it }
        open(AddonRoute("sample", "discover"))
        compose.waitUntil(10_000) { asked("/api/portal/contributions/chino/sample/discover") > 0 }
        showing = false
        compose.waitForIdle()
        held.countDown()
        compose.waitUntil(10_000) { discoverLetGo.get() > 0 }
        // A second for the answer to arrive: the page doesn't go back for it.
        assertFalse(runCatching { compose.waitUntil(1_000) { backs > 0 } }.isSuccess)
        assertEquals(0, backs)
    }

    /** Anna, then Ben signed in: the list Ben's is, as the app reads it. */
    private fun bensTurn(c: AppContainer) = runBlocking {
        c.accountStore.addOrUpdate(
            Account(
                id = "ben", displayName = "Ben", email = "", accessToken = "tok-ben", refreshToken = "refresh-ben",
                expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
            ),
            setActive = true,
        )
        c.contributions.accountChanged()
        c.contributions.read()
    }

    @Test
    fun anotherAccountWithoutThePageGoesBackOnce() {
        val c = phone()
        open(AddonRoute("sample", "discover"), c)
        compose.waitUntil(20_000) { shows("new open films") }
        bensTurn(c)
        compose.waitUntil(10_000) { backs > 0 }
        compose.waitForIdle()
        assertEquals(1, backs)
        // Nothing of Anna's page was asked with Ben's bearer.
        assertTrue(seen.none { it.first.startsWith("/api/portal/contributions/chino/sample/") && it.second == "Bearer tok-ben" })
    }

    @Test
    fun anotherAccountWithThePageReadsItAgainAsItself() {
        bensList = LIST
        val c = phone()
        open(AddonRoute("sample", "discover"), c)
        compose.waitUntil(20_000) { shows("new open films") }
        bensTurn(c)
        compose.waitUntil(10_000) { seen.any { it.first.startsWith("/api/portal/contributions/chino/sample/discover") && it.second == "Bearer tok-ben" } }
        compose.waitUntil(10_000) { shows("new open films") }
        assertEquals(0, backs)
    }

    @Test
    fun aListThatCouldntBeReadSaysSoAndTriesAgain() {
        listFails = true
        open(AddonRoute("sample", "discover"))
        compose.waitUntil(10_000) { shows(COULDNT_LOAD_PAGE) }
        // The busy server's sentence of chapter 17, and no page asked.
        assertTrue(shows("The server is busy."))
        assertEquals(0, asked("/api/portal/contributions/chino/sample/"))
        val before = asked("/api/portal/contributions/chino?schema=1")
        listFails = false
        compose.onNode(hasText(TRY_AGAIN).and(hasClickAction())).performClick()
        compose.waitUntil(20_000) { shows("new open films") }
        assertEquals(before + 1, asked("/api/portal/contributions/chino?schema=1"))
        assertEquals(0, backs)
    }

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    /** The app's navigator over [first], with where a card or a row leads as
     *  the app has it. */
    private fun navigating(first: Screen, c: AppContainer = phone()): () -> Navigator {
        var nav: Navigator? = null
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalAutoCloseGuard provides remember { AutoCloseGuard() },
            ) {
                Navigator(first) { n ->
                    nav = n
                    val go = remember(n) { NavigatorGo(n) }
                    CompositionLocalProvider(LocalAddonGo provides go) { CurrentScreen() }
                }
            }
        }
        return { nav!! }
    }

    @Test
    fun aTabOnAPageGoesBackToTheShellAndOpensThere() {
        val nav = navigating(MainShellScreen())
        compose.waitForIdle()
        // The page opened from a title's page, over the shell.
        compose.runOnIdle {
            nav().push(DetailScreen("demo-sintel"))
            nav().push(AddonPageScreen("sample", "discover"))
        }
        compose.waitUntil(20_000) { isHeading("Sample addon · discover") }
        // No tab is the current one while the page shows.
        assertEquals(0, compose.onAllNodes(isTab.and(isSelected())).fetchSemanticsNodes().size)

        compose.onNode(isTab.and(hasContentDescription(Section.Settings.label))).performClick()
        compose.waitForIdle()

        assertEquals(1, nav().size)
        assertTrue(nav().lastItem is MainShellScreen)
        compose.onNode(isTab.and(hasContentDescription(Section.Settings.label))).assertIsSelected()

        // Asked once: the shell drawn again later stays on the tab pressed then.
        compose.onNode(isTab.and(hasContentDescription(Section.Home.label))).performClick()
        compose.runOnIdle { nav().push(DetailScreen("demo-sintel")) }
        compose.waitForIdle()
        compose.runOnIdle { nav().pop() }
        compose.waitForIdle()
        compose.onNode(isTab.and(hasContentDescription(Section.Home.label))).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp")
    fun sidewaysThePageStandsBesideTheRail() {
        open(AddonRoute("sample", "discover"))
        compose.waitUntil(20_000) { shows("new open films") }
        val tab = compose.onNode(isTab.and(hasContentDescription(Section.Home.label))).fetchSemanticsNode().boundsInRoot
        val heading = compose.onAllNodes(hasContentDescription("Sample addon · discover"), useUnmergedTree = true)
            .fetchSemanticsNodes().first().boundsInRoot
        assertTrue(tab.right <= heading.left, "the rail $tab beside the bar $heading")
    }

    @Test
    fun theAccountScreenOffersThePagesAndOpensOne() {
        val nav = navigating(ProfileScreen())
        compose.waitUntil(20_000) { says("kept · Sample addon") }
        compose.onNodeWithContentDescription("kept · Sample addon", useUnmergedTree = true).performClick()
        compose.waitUntil(20_000) { isHeading("Sample addon · kept") }
        assertEquals(2, nav().size)
        assertTrue(nav().lastItem is AddonPageScreen)
    }

    @Test
    fun onTheAccountScreenSignOutIsTheLastEntrySetApart() {
        navigating(ProfileScreen())
        compose.waitUntil(20_000) { says("kept · Sample addon") && shows("Watch history") }
        // What can be pressed above the watch history, top to bottom, as the
        // avatar's menu has it on a computer (19.5.5): the pages under the
        // account, and sign out last.
        val history = compose.onNodeWithText("Watch history").fetchSemanticsNode().boundsInRoot.top
        val entries = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
            .fetchSemanticsNodes()
            .filter { it.boundsInRoot.top < history }
            .sortedBy { it.boundsInRoot.top }
        val named = entries.map { n ->
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString()
        }
        assertEquals(listOf("Back", "discover · Sample addon", "kept · Sample addon", "Sign out"), named)
        // The account above them all, sign out under it.
        val account = compose.onNodeWithText("Anna").fetchSemanticsNode().boundsInRoot
        assertTrue(account.bottom <= entries[1].boundsInRoot.top)
        // Set apart: a gap of 16 dp under the group.
        val gap = entries.last().boundsInRoot.top - entries[entries.size - 2].boundsInRoot.bottom
        val sixteen = with(compose.density) { 16.dp.toPx() }
        assertTrue(gap >= sixteen - 1f, "sign out $gap px under the group")
    }

    @Test
    fun aCardInSearchOrOnATitlesPageOpensWhereItLeads() {
        val c = phone()
        var onTitle by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalAddonGo provides AddonGo { went += it }) {
                if (onTitle) TitleSections("demo-sintel") else SearchResultsSection(container = c, query = "el", onItemSelected = {})
            }
        }
        compose.waitUntil(20_000) { says("Sintel, 2010") }
        compose.onNodeWithContentDescription("Sintel, 2010", useUnmergedTree = true).performClick()
        assertEquals(listOf<Leads>(Leads.Page(AddonRoute("sample", "title", mapOf("id" to "3", "kind" to "movie")))), went.toList())

        onTitle = true
        compose.waitForIdle()
        compose.waitUntil(20_000) { says("Big Buck Bunny, 2008") }
        compose.onNodeWithContentDescription("Big Buck Bunny, 2008", useUnmergedTree = true).performClick()
        assertEquals(Leads.Title("demo-big-buck-bunny"), went.last())
    }

    @Test
    fun aCardWhosePageTheListDoesntNameOpensNothing() {
        list = LIST.replace(
            Regex(",\\s*\\{[^}]*\"slot\": \"detail\"[^}]*\\}"),
            "",
        )
        assertFalse("\"detail\"" in list)
        val c = phone()
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalAddonGo provides AddonGo { went += it }) {
                SearchResultsSection(container = c, query = "el", onItemSelected = {})
            }
        }
        compose.waitUntil(20_000) { says("Sintel, 2010") }
        assertFalse(opens("Sintel, 2010"))
    }

    @Test
    fun aCardLeadsWhereTheListAsItStandsWhenPressedSays() {
        val c = phone()
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalAddonGo provides AddonGo { went += it }) {
                SearchResultsSection(container = c, query = "el", onItemSelected = {})
            }
        }
        compose.waitUntil(20_000) { opens("Sintel, 2010") }
        // The page for one thing switched off since the card was drawn.
        list = LIST.replace(Regex(",\\s*\\{[^}]*\"slot\": \"detail\"[^}]*\\}"), "")
        runBlocking { c.contributions.read() }
        compose.waitUntil(10_000) { c.contributions.view.value.contributions.none { it.key == "title" } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Sintel, 2010", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertTrue(went.isEmpty(), "went to $went")
    }

    @Test
    fun aRowOfALibraryTitleOpensTheAppsTitlePage() {
        val nav = navigating(AddonPageScreen("sample", "kept"))
        compose.waitUntil(20_000) { shows("Pioneer One") }
        compose.onNode(hasContentDescription("Pioneer One, 2010", substring = true).and(hasClickAction()), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(2, nav().size)
        assertTrue(nav().lastItem is DetailScreen)
    }

    @Test
    fun aCardOfAPageForOneThingOpensThatPageWithItsValues() {
        val nav = navigating(AddonPageScreen("sample", "discover"))
        compose.waitUntil(20_000) { says("Spring, 2019") }
        compose.onNodeWithContentDescription("Spring, 2019", useUnmergedTree = true).performClick()
        compose.waitUntil(20_000) { asked("/api/portal/contributions/chino/sample/title?id=7&kind=movie") == 1 }
        assertEquals(2, nav().size)
        assertTrue(nav().lastItem is AddonPageScreen)
        compose.waitUntil(20_000) { says("Sample addon") && !isHeading("Sample addon · discover") }
    }

    @Test
    fun theAvatarsScreenOffersThePagesAndOpensOne() {
        val c = phone()
        val opened = mutableListOf<Contribution>()
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c) {
                AddonPagesGroup(onOpen = { opened += it })
            }
        }
        compose.waitUntil(5_000) { says("discover · Sample addon") }
        assertTrue(says("kept · Sample addon"))
        // The pages alone: not the group, the sections or the page for one thing.
        assertEquals(2, compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription("kept · Sample addon", useUnmergedTree = true).performClick()
        assertEquals(listOf("kept"), opened.map { it.key })
    }

    @Test
    fun aServerWithoutPagesOffersNone() {
        list = LIST_NONE
        val c = phone()
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c) {
                Column {
                    AddonPagesGroup(onOpen = {}, modifier = Modifier.padding(top = 16.dp))
                    Text("after the group")
                }
            }
        }
        compose.waitForIdle()
        assertFalse(says("discover · Sample addon"))
        // Nothing takes room where the group would be.
        assertEquals(0f, compose.onNodeWithText("after the group").fetchSemanticsNode().boundsInRoot.top)
        assertEquals(0, compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
