package cloud.nalet.chino.mobile.ui.addons

import android.app.Application
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.addons.ABOUT_SINTEL
import cloud.nalet.chino.mobile.data.addons.FIND_EL
import cloud.nalet.chino.mobile.data.addons.GROUP_WITHIN_MS
import cloud.nalet.chino.mobile.data.addons.HandClock
import cloud.nalet.chino.mobile.data.addons.LIST
import cloud.nalet.chino.mobile.data.addons.LIST_ETAG
import cloud.nalet.chino.mobile.data.addons.Place
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.drawnComposeRule
import cloud.nalet.chino.mobile.ui.detail.DetailUiState
import cloud.nalet.chino.mobile.ui.detail.OfflineDetail
import cloud.nalet.chino.mobile.ui.detail.ReadyContent
import cloud.nalet.chino.mobile.ui.detail.TitleListState
import cloud.nalet.chino.mobile.ui.search.SearchResultsSection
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
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 19.C15: the groups of the server's addons in search and the sections of a
 * title's page as drawn, against a server stood up in the test that answers
 * as chino-api and portal-api do for the sample addon. The library's titles
 * are open films; the people are invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp")
class AddonPlacesDrawnTest {
    @get:Rule
    val compose = drawnComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application

    @get:Rule
    val graphs = AppGraphs()

    private val titlesAndPeople = """
        {"product":"chino","items":[
          {"id":"m1","type":"movie","title":"Big Buck Bunny","year":2008,"match":"words"},
          {"id":"m2","type":"movie","title":"Cosmos Laundromat","year":2015,"match":"words"}],
         "people":[{"id":"p1","name":"Ada Night","credits":1,"has_profile":false,"match":"words"}],
         "source":"katalog"}
    """

    private val nothing = """{"product":"chino","items":[],"people":[],"source":"katalog"}"""

    @Volatile private var search = titlesAndPeople
    @Volatile private var searchTakesMs = 0L
    @Volatile private var extensions = true
    @Volatile private var more = """{"addon":"sample","key":"more","template":"cards","items":[]}"""

    /** Every request, with its bearer: written by the server's thread
     *  while the test reads it, so each read goes over a copy, never over a
     *  list being changed under it. */
    private val seen: MutableList<Pair<String, String?>> = java.util.concurrent.CopyOnWriteArrayList()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                seen += path to request.getHeader("Authorization")
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{"extensions":$extensions}}""")
                    path.startsWith("/api/v1/search") -> json(search).setHeadersDelay(searchTakesMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                    // An addon's button for a search that found nothing.
                    path.startsWith("/api/v1/extensions?slot=search.empty") ->
                        json("""[{"key":"sample.ask","kind":"link","label":"Ask for it","url":"/portal/app/sample?q={q}","enabled":true}]""")
                    path == "/api/portal/contributions/chino?schema=1" -> json(LIST).setHeader("ETag", LIST_ETAG)
                    path.startsWith("/api/portal/contributions/chino/sample/find?") -> {
                        findHeld?.await(20, java.util.concurrent.TimeUnit.SECONDS)
                        json(FIND_EL)
                    }
                    path.startsWith("/api/portal/contributions/chino/sample/about?") -> json(ABOUT_SINTEL)
                    path.startsWith("/api/portal/contributions/chino/sample/more?") -> json(more)
                    // The posters and the pictures: none, the cards draw without them.
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    /** Holds a group's answer back until it is let go. */
    @Volatile private var findHeld: java.util.concurrent.CountDownLatch? = null

    /** The three seconds a group of search is waited for, moved by hand:
     *  the server answers in real time, and the screen's own clock runs as
     *  fast as the machine lets it - a group whose answer the clock outran
     *  would be left out. */
    private val groupClock = HandClock()

    @After
    fun tearDown() {
        findHeld?.countDown()
        web.shutdown()
    }

    /** The phone, signed in to the test's server, its list read. */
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
        graphs.ends(c)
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
            c.contributions.read()
        }
        return c
    }

    private fun searchFor(query: String) {
        val c = phone()
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalPageTimers provides groupClock) {
                SearchResultsSection(container = c, query = query, onItemSelected = {})
            }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The top of the text [text], in pixels. */
    private fun top(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top

    /** Whether a node a screen reader names [said] is drawn: a card is
     *  one, named by its title and its line. */
    private fun says(said: String) =
        compose.onAllNodes(hasContentDescription(said), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The bounds of the node a screen reader names [said]. */
    private fun boundsOf(said: String) =
        compose.onAllNodes(hasContentDescription(said), useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot

    private fun saidPolitely(): List<String> = compose.onAllNodes(
        SemanticsMatcher("is a live region") { it.config.getOrNull(SemanticsProperties.LiveRegion) != null },
        useUnmergedTree = true,
    ).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() }

    @Test
    fun aGroupStandsAfterTheLibrarysResultsItsCardsAsWideAsItsPosters() {
        searchFor("el")
        compose.waitUntil(20_000) { shows("Cosmos Laundromat") && says("Elephants Dream, 2006") }

        // The library's titles, cast & crew, then the group.
        assertTrue(top("Cosmos Laundromat") < top("Cast & crew"))
        assertTrue(top("Ada Night") < top("Sample addon · open titles"), "the group stands after cast & crew")
        assertTrue(top("Sample addon · open titles") < boundsOf("Elephants Dream, 2006").top)

        // A card as wide as a poster of the library's.
        // The library's card: the button its title is drawn in.
        val poster = compose.onNodeWithText("Big Buck Bunny", useUnmergedTree = true).fetchSemanticsNode().parent!!.boundsInRoot.width
        val card = boundsOf("Elephants Dream, 2006").width
        assertTrue(abs(poster - card) <= 2f, "a card $card px wide, a poster $poster px")

        // Asked with the words and the account's bearer, on portal-api's route.
        val asked = seen.filter { it.first.startsWith("/api/portal/contributions/chino/sample/find") }
        assertEquals(listOf("/api/portal/contributions/chino/sample/find?words=el" to "Bearer tok-anna"), asked.distinct())

        // A screen reader hears the group once the library's search is done.
        compose.waitUntil(5_000) { saidPolitely().contains("Sample addon · open titles, 3 results") }
    }

    @Test
    fun aGroupIsSaidOnlyOnceTheLibrarysSearchIsDone() {
        searchTakesMs = 3_000
        searchFor("el")
        // The group shows while the library still searches; it isn't said yet.
        compose.waitUntil(20_000) { shows("Sample addon · open titles") }
        assertTrue(shows("Searching for \"el\"…"))
        assertTrue(saidPolitely().none { it.contains("open titles") }, saidPolitely().toString())
        // The library's results: now it is said, after them.
        compose.waitUntil(20_000) { saidPolitely().contains("Sample addon · open titles, 3 results") }
    }

    /** A search whose group is asked and not answered yet: its three seconds
     *  wait on the timers given. */
    private fun groupAsked() {
        findHeld = java.util.concurrent.CountDownLatch(1)
        searchFor("el")
        compose.waitUntil(20_000) { shows("Cosmos Laundromat") && seen.any { it.first.contains("/sample/find") } }
        // The group's three seconds, and the 0.4 a page shows nothing for.
        assertEquals(2, groupClock.armed)
    }

    @Test
    fun aGroupAnsweredJustWithinThreeSecondsShows() {
        groupAsked()
        compose.runOnIdle { groupClock.advance(GROUP_WITHIN_MS - 1) }
        findHeld?.countDown()
        compose.waitUntil(20_000) { shows("Sample addon · open titles") }
    }

    @Test
    fun aGroupNotAnsweredWithinThreeSecondsIsLeftOut() {
        groupAsked()
        compose.runOnIdle { groupClock.advance(GROUP_WITHIN_MS) }
        findHeld?.countDown()
        compose.waitForIdle()
        assertTrue(!shows("Sample addon · open titles"))
    }

    @Test
    fun whereTheLibraryFoundNothingTheGroupStandsUnderNoResults() {
        search = nothing
        searchFor("el")
        compose.waitUntil(20_000) { shows("No results for \"el\"") && says("Elephants Dream, 2006") && shows("Ask for it") }
        assertTrue(top("No results for \"el\"") < top("Sample addon · open titles"))
        // The buttons of search.empty stay, after the groups (figure 19.25).
        assertTrue(boundsOf("Elephants Dream, 2006").bottom <= top("Ask for it"))
    }

    @Test
    fun oneCharacterAsksNoGroup() {
        val c = phone()
        var query by mutableStateOf("e")
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalPageTimers provides groupClock) {
                SearchResultsSection(container = c, query = query, onItemSelected = {})
            }
        }
        compose.waitUntil(20_000) { shows("2 results for \"e\"") }
        // Longer than the pause after a key, on the page's clock: no group.
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertTrue(!shows("Sample addon · open titles"))

        // A second character asks: the group's one request is for both -
        // none was asked for the first alone, before it.
        query = "el"
        compose.waitUntil(20_000) { shows("Sample addon · open titles") }
        val asked = seen.map { it.first }.filter { it.contains("/sample/find") }
        assertEquals(listOf("/api/portal/contributions/chino/sample/find?words=el"), asked.distinct(), seen.toString())
    }

    @Test
    fun wordsThatAreTheSameOnceTrimmedKeepTheGroupAndAskNothingAgain() {
        val c = phone()
        var query by mutableStateOf("el")
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalPageTimers provides groupClock) {
                SearchResultsSection(container = c, query = query, onItemSelected = {})
            }
        }
        compose.waitUntil(20_000) { shows("Sample addon · open titles") }

        // A space typed after them: the same words for the groups. The group
        // stays as it is, and its words are asked as they were, trimmed.
        compose.runOnIdle { query = "el " }
        compose.mainClock.advanceTimeBy(600)
        compose.waitUntil(20_000) { shows("Sample addon · open titles") }
        val asked = seen.map { it.first }.filter { it.contains("/sample/find") }
        assertEquals(listOf("/api/portal/contributions/chino/sample/find?words=el"), asked.distinct(), seen.toString())
        assertEquals(1, asked.size, seen.toString())
    }

    @Test
    fun aServerThatDoesntOfferThemShowsNoGroupAndIsAskedNothing() {
        extensions = false
        searchFor("el")
        compose.waitUntil(20_000) { shows("Cosmos Laundromat") }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertTrue(seen.none { it.first.startsWith("/api/portal/") }, seen.toString())
        assertTrue(!shows("Sample addon · open titles"))
    }

    @Test
    fun aTitlesSectionsAreAskedForItAndOnlyThoseWithSomethingShow() {
        val c = phone()
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c) {
                Column(Modifier.fillMaxWidth()) { TitleSections("demo-sintel") }
            }
        }
        compose.waitUntil(20_000) { shows("Sample addon · about this open title") }
        // A fact is heard as "label: value".
        assertTrue(says("year: 2010") && says("kind: film"))
        // "more open titles" answered nothing: left out with its heading.
        compose.waitUntil(5_000) { seen.any { it.first.startsWith("/api/portal/contributions/chino/sample/more?") } }
        compose.waitForIdle()
        assertTrue(!shows("Sample addon · more open titles"))
        val asked = seen.map { it.first }.filter { it.startsWith("/api/portal/contributions/chino/sample/") }.toSet()
        assertEquals(
            setOf(
                "/api/portal/contributions/chino/sample/about?title=demo-sintel",
                "/api/portal/contributions/chino/sample/more?title=demo-sintel",
            ),
            asked,
        )
    }

    @Test
    fun aTitlesPageFromThePhoneAsksForNoSectionAndTheServersPageDoes() {
        val c = phone()
        val discover = c.contributions.view.value.contributions.first { it.key == "discover" }
        var offline by mutableStateOf<OfflineDetail?>(OfflineDetail(posterUrl = null, backdropUrl = null))
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c) {
                Column(Modifier.fillMaxWidth()) {
                    ReadyContent(
                        ready = DetailUiState.Ready(
                            item = Item(id = "demo-sintel", title = "Sintel", kind = "movie"),
                            resumePositionSec = 0,
                            baseUrl = web.url("/api").toString(),
                            streamToken = "",
                            offline = offline,
                        ),
                        listState = TitleListState(inWatchlistOf = { false }, toggleWatchlist = {}),
                        liked = false,
                        watched = false,
                        episodeWatched = emptyMap(),
                        episodeResume = emptyMap(),
                        onBack = {},
                        onHome = {},
                        onPlay = {},
                        onPlayTrailer = {},
                        onToggleWatchlist = {},
                        onOpenAddToList = {},
                        onToggleLike = {},
                        onToggleWatched = {},
                        onMarkAgain = {},
                        onToggleEpisodeWatched = { _, _ -> },
                        onMarkEpisodeAgain = {},
                        cast = {},
                    )
                    // Composed after the page - which draws its content in a
                    // subcomposition, so this one is too, in the order they
                    // are measured: its read is asked after any the page's
                    // own would ask.
                    BoxWithConstraints { AddonContent(discover, Place.Page) }
                }
            }
        }
        // The page from the phone: the server can't be reached, and none of
        // its sections is asked for.
        compose.waitUntil(20_000) { seen.any { it.first.startsWith("/api/portal/contributions/chino/sample/discover") } }
        compose.waitForIdle()
        assertTrue(seen.none { it.first.contains("/sample/about") || it.first.contains("/sample/more") }, seen.toString())
        assertTrue(!shows("Sample addon · about this open title"))

        // The server's page: its sections are asked for and show.
        compose.runOnIdle { offline = null }
        compose.waitUntil(20_000) { shows("Sample addon · about this open title") }
    }

    @Test
    fun anotherTitleShownAsksItsOwnSections() {
        val c = phone()
        var title by mutableStateOf("demo-sintel")
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c) {
                Column(Modifier.fillMaxWidth()) { TitleSections(title) }
            }
        }
        compose.waitUntil(20_000) { shows("Sample addon · about this open title") }
        compose.runOnIdle { title = "demo-tears" }
        compose.waitForIdle()
        compose.waitUntil(20_000) { seen.any { it.first == "/api/portal/contributions/chino/sample/about?title=demo-tears" } }
    }

    @Test
    fun aSectionWithCardsDrawsThemAsMoreLikeThisDoes() {
        more = FIND_EL.replace("\"key\": \"find\"", "\"key\": \"more\"").replace("\"title\": \"open titles\"", "\"title\": \"more open titles\"")
        val c = phone()
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c) {
                Column(Modifier.fillMaxWidth()) { TitleSections("demo-sintel") }
            }
        }
        compose.waitUntil(20_000) { shows("Sample addon · more open titles") && says("Elephants Dream, 2006") }
        // The first card: the row scrolls the others out of sight.
        val card = boundsOf("Elephants Dream, 2006").width
        val density = app.resources.displayMetrics.density
        assertTrue(abs(card - 168.dp.value * density) <= 2f, "a card $card px wide")
    }
}
