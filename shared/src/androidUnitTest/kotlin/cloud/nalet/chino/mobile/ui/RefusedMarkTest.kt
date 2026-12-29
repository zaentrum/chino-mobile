package cloud.nalet.chino.mobile.ui

import android.app.Application
import android.os.Looper
import cafe.adriel.voyager.core.annotation.InternalVoyagerApi
import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.ScreenModelStore
import cafe.adriel.voyager.core.model.screenModelScope
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.ui.browse.BrowseQuery
import cloud.nalet.chino.mobile.ui.browse.BrowseScreenModel
import cloud.nalet.chino.mobile.ui.browse.KnownBrowse
import cloud.nalet.chino.mobile.ui.detail.DetailScreenModel
import cloud.nalet.chino.mobile.ui.detail.DetailUiState
import cloud.nalet.chino.mobile.ui.home.HomeSectionModel
import cloud.nalet.chino.mobile.ui.home.HomeUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * #108: watched marks pressed again while the first write is still out. Once
 * the writes are answered, the title, the row or the card shows what the
 * server has. The titles are invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
// For [own] and [leave]: a model held and disposed of as a screen's is.
@OptIn(InternalVoyagerApi::class)
class RefusedMarkTest {
    @get:Rule
    val graphs = AppGraphs()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** What the server has marked. */
    private val marked: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /** The writes refused, "POST film", or the second such one alone, "POST
     *  film 2"; nothing of them is written. */
    private var refused = emptySet<String>()

    /** A write is answered once its gate, by the same name, is open. */
    private val gates = java.util.concurrent.ConcurrentHashMap<String, CountDownLatch>()

    /** The writes asked, with the token they came with. */
    private val writes: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** The writes taken, in the order the server took them. */
    private val applied: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** The next [reads] answers of a path wait for [open] - as the server
     *  had it when it was asked. */
    private class Hold(val reads: Int) {
        val held = AtomicInteger()
        val open = CountDownLatch(1)
    }

    private val holds = java.util.concurrent.ConcurrentHashMap<String, Hold>()

    /** While set, a list asked for unwatched titles leaves marked ones out. */
    @Volatile
    private var hidesWatched = false

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun at(id: String) = if (id in marked) ""","watched_at":"2026-11-05T12:00:00Z"""" else ""

    /** The renewals the sign-in service was asked for. */
    private val renewals = AtomicInteger()

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                if (path == "/token") {
                    renewals.incrementAndGet()
                    gates["token"]?.await(3 * WAIT_MS, TimeUnit.MILLISECONDS)
                    return json("""{"access_token":"tok-anna","refresh_token":"refresh-anna","expires_in":300}""")
                }
                if (path.endsWith("/watched")) {
                    val id = path.removeSuffix("/watched").substringAfterLast('/')
                    val name = "${request.method} $id"
                    writes += "$name ${request.getHeader("Authorization")?.removePrefix("Bearer ")}"
                    // Longer than a test waits: a held write never answers by itself.
                    val nth = synchronized(writes) { writes.count { it.startsWith("$name ") } }
                    gates[name]?.await(3 * WAIT_MS, TimeUnit.MILLISECONDS)
                    if (name in refused || "$name $nth" in refused) return MockResponse().setResponseCode(502)
                    val ids = if (id == "show") listOf("show", "ep1", "ep2") else listOf(id)
                    if (request.method == "POST") marked += ids else marked -= ids.toSet()
                    applied += name
                    return MockResponse().setResponseCode(204)
                }
                val answer = when (path) {
                    "/api/config" -> json("""{"product":"chino","features":{}}""")
                    "/api/v1/me/stream-token" -> json("""{"stream_token":"tok","expires_at":"2099-01-01T00:00:00Z"}""")
                    "/api/v1/me/continue-watching" -> json("""{"items":[]}""")
                    "/api/v1/genres" -> json("""{"genres":[]}""")
                    // A server with dated viewings.
                    "/api/v1/me/viewings/months" -> json("""{"months":[]}""")
                    "/api/v1/items" -> {
                        val film = """{"id":"film","title":"Paper Tide","type":"movie"${at("film")}}"""
                        val url = request.requestUrl!!
                        // Pages of one: another title before the film.
                        val rows = if (url.queryParameter("type") == "series") {
                            listOf("""{"id":"show","title":"Copper Hill","type":"series"${at("show")}}""")
                        } else if (url.queryParameter("limit") == "1") {
                            listOf("""{"id":"reel","title":"Glass Reel","type":"movie"}""", film)
                                .drop(url.queryParameter("offset")?.toInt() ?: 0).take(1)
                        } else {
                            listOf(film).filterNot { hidesWatched && url.queryParameter("unwatched") == "true" && "film" in marked }
                        }
                        json(rows.joinToString(",", """{"items":[""", "]}"))
                    }
                    "/api/v1/items/film" -> json("""{"id":"film","title":"Paper Tide","type":"movie"${at("film")}}""")
                    "/api/v1/items/show" -> json("""{"id":"show","title":"Copper Hill","type":"series"${at("show")}}""")
                    "/api/v1/series/show/episodes" -> json(
                        """{"seasons":[{"season":1,"episodes":[""" +
                            """{"id":"ep1","title":"One","season_number":1,"episode_number":1${at("ep1")}},""" +
                            """{"id":"ep2","title":"Two","season_number":1,"episode_number":2${at("ep2")}}]}]}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
                holds[path]?.let { hold ->
                    if (hold.held.incrementAndGet() <= hold.reads) hold.open.await(3 * WAIT_MS, TimeUnit.MILLISECONDS)
                }
                return answer
            }
        }
        start()
    }

    @Before
    fun forget() = KnownBrowse.clear()

    @After
    fun tearDown() {
        holders.keys.toList().forEach { it.leave() }
        gates.values.forEach { it.countDown() }
        holds.values.forEach { it.open.countDown() }
        web.shutdown()
    }

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "", accessToken = "tok-$id", refreshToken = null,
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    private val c: AppContainer by lazy {
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(
                    baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino",
                    tokenEndpoint = web.url("/token").toString(), userinfoEndpoint = web.url("/userinfo").toString(),
                ),
            )
            val kept = PlatformAccountStoreFactory(app).create()
            kept.snapshotBlocking().accounts.forEach { kept.remove(it.id) }
            kept.addOrUpdate(account("ben"))
            kept.addOrUpdate(account("anna"), setActive = true)
        }
        AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
        ).also { graphs.ends(it) }
    }

    private fun waitFor(what: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS)
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (what()) return
            check(System.nanoTime() < until) { "never got there; writes: $writes" }
            Thread.sleep(10)
        }
    }

    /** The holders of the models this test made ([own]), by model. */
    private val holders = mutableMapOf<ScreenModel, String>()

    /**
     * A model held as a screen holds one, with a scope of its own. Voyager
     * gives a model made by hand the scope of whichever model it held last,
     * so what another test left running there would count as this one's work.
     */
    private inline fun <reified T : ScreenModel> own(noinline make: () -> T): T {
        val holder = "RefusedMarkTest-${UUID.randomUUID()}"
        return ScreenModelStore.getOrPut(holder, null, make).also { holders[it] = holder }
    }

    /** The model's coroutines still at work. */
    private fun ScreenModel.working() = screenModelScope.coroutineContext.job.children.count(Job::isActive)

    /** As when its screen is left: voyager disposes of what it held. */
    private fun ScreenModel.leave() {
        holders.remove(this)?.let(ScreenModelStore::onDisposeNavigator)
    }

    private fun hold(vararg names: String) = names.forEach { gates[it] = CountDownLatch(1) }

    /** Answers the held write [name], and waits until it is through. */
    private fun answer(name: String) {
        val before = c.markOrder.pending
        gates.getValue(name).countDown()
        waitFor { c.markOrder.pending == before - 1 }
    }

    private fun title(id: String): DetailScreenModel {
        val model = own { DetailScreenModel(c, id) }
        // The server's yes is waited for by itself: what a model starts as it
        // is made runs in another scope than [working] reads, and a press
        // before the yes asks its day only once the yes is there.
        waitFor { model.state.value is DetailUiState.Ready && model.working() == 0 && c.datedViewings.kept.value == true }
        return model
    }

    private val DetailScreenModel.ready get() = state.value as DetailUiState.Ready
    private fun DetailScreenModel.titleMarked() = watchedOverride.value ?: (ready.item.watchedAt != null)
    private fun DetailScreenModel.rowMarked(id: String) =
        episodeWatched.value[id] ?: (ready.seasons.flatMap { it.episodes }.first { it.id == id }.watchedAt != null)

    private fun DetailScreenModel.pressTitle() {
        val was = titleMarked()
        toggleWatched(was)
        if (!was) markWatched(null)
    }

    private fun DetailScreenModel.pressRow(id: String) {
        val was = rowMarked(id)
        toggleEpisodeWatched(id, was)
        if (!was) markWatched(null)
    }

    private fun grid(): BrowseScreenModel {
        val model = own { BrowseScreenModel(c, "movie") }
        waitFor { !model.state.value.loading && model.state.value.items.isNotEmpty() && model.working() <= 1 }
        return model
    }

    private fun BrowseScreenModel.cardMarked() = state.value.items.single().watchedAt != null

    private fun keptMarked() =
        KnownBrowse.list("${c.config.apiBaseUrl}|anna", "movie", BrowseQuery())!!.items.single().watchedAt != null

    @Test
    fun issue108_aTitlePressedTwiceAndRefusedBothTimesStaysMarked() {
        marked += "film"
        refused = setOf("DELETE film", "POST film")
        hold("DELETE film", "POST film")
        val model = title("film")
        model.pressTitle()
        model.pressTitle()
        answer("DELETE film")
        answer("POST film")
        assertEquals(true, model.titleMarked())
    }

    @Test
    fun issue108_aRowPressedTwiceAndRefusedBothTimesStaysMarked() {
        marked += "ep1"
        refused = setOf("DELETE ep1", "POST ep1")
        hold("DELETE ep1", "POST ep1")
        val model = title("show")
        model.pressRow("ep1")
        model.pressRow("ep1")
        answer("DELETE ep1")
        answer("POST ep1")
        assertEquals(true, model.rowMarked("ep1"))
    }

    @Test
    fun issue108_aMarkAndAnUnmarkBothRefusedLeaveTheTitleUnmarked() {
        refused = setOf("POST film", "DELETE film")
        hold("POST film", "DELETE film")
        val model = title("film")
        model.pressTitle()
        model.pressTitle()
        answer("POST film")
        answer("DELETE film")
        assertEquals(false, model.titleMarked())
    }

    @Test
    fun issue108_aCardPressedTwiceAndRefusedBothTimesStaysUnmarked() {
        refused = setOf("POST film", "DELETE film")
        hold("POST film", "DELETE film")
        val model = grid()
        model.toggleWatched("film")
        model.toggleWatched("film")
        answer("POST film")
        answer("DELETE film")
        assertEquals(false, model.cardMarked())
        assertEquals(false, keptMarked())
    }

    @Test
    fun issue108_aRefusedSecondPressLeavesTheTitleAsTheFirstWroteIt() {
        refused = setOf("DELETE film")
        hold("POST film", "DELETE film")
        val model = title("film")
        model.pressTitle()
        model.pressTitle()
        answer("POST film")
        answer("DELETE film")
        assertEquals(true, model.titleMarked())
    }

    @Test
    fun issue108_aRefusedSecondPressLeavesTheRowAsTheFirstWroteIt() {
        refused = setOf("DELETE ep1")
        hold("POST ep1", "DELETE ep1")
        val model = title("show")
        model.pressRow("ep1")
        model.pressRow("ep1")
        answer("POST ep1")
        answer("DELETE ep1")
        assertEquals(true, model.rowMarked("ep1"))
    }

    @Test
    fun issue108_aRefusedSecondPressLeavesTheCardAsTheFirstWroteIt() {
        refused = setOf("DELETE film")
        hold("POST film", "DELETE film")
        val model = grid()
        model.toggleWatched("film")
        model.toggleWatched("film")
        answer("POST film")
        answer("DELETE film")
        assertEquals(true, model.cardMarked())
        assertEquals(true, keptMarked())
    }

    @Test
    fun issue108_aRowRefusedWhileTheShowsMarkIsOutGoesBackToTheShows() {
        marked += "ep1"
        refused = setOf("DELETE ep1")
        hold("POST show", "DELETE ep1")
        val model = title("show")
        model.pressTitle()
        model.pressRow("ep1")
        gates.getValue("POST show").countDown()
        waitFor { model.rowMarked("ep2") }
        gates.getValue("DELETE ep1").countDown()
        waitFor { model.working() == 0 }
        assertEquals(true, model.rowMarked("ep1"))
        assertEquals(true, model.titleMarked())
    }

    @Test
    fun issue108_aPageReadWhileARefusedWriteIsOutShowsWhatWasRead() {
        refused = setOf("POST film")
        hold("POST film")
        val model = title("film")
        model.pressTitle()
        // Marked from another device meanwhile.
        marked += "film"
        model.refresh()
        waitFor { model.ready.item.watchedAt != null && model.working() == 1 }
        answer("POST film")
        assertEquals(true, model.titleMarked())
    }

    @Test
    fun issue108_aPressWaitingItsTurnIsStillSentOnceTheScreenIsLeft() {
        marked += "film"
        hold("DELETE film")
        val model = title("film")
        model.pressTitle()
        model.pressTitle()
        waitFor { writes.size >= 1 }
        model.leave()
        gates.getValue("DELETE film").countDown()
        waitFor { writes.size == 2 && "film" in marked }
    }

    @Test
    fun issue108_aPressWaitingItsTurnGoesForTheAccountThatPressed() {
        hold("POST film")
        val model = grid()
        model.toggleWatched("film")
        model.toggleWatched("film")
        waitFor { writes.size >= 1 }
        runBlocking { c.accountStore.setActive("ben") }
        gates.getValue("POST film").countDown()
        waitFor { writes.size == 2 }
        assertEquals(listOf("POST film tok-anna", "DELETE film tok-anna"), writes.toList())
    }

    @Test
    fun issue108_aPressOnTheNextScreenFollowsTheOneStillWaiting() {
        marked += "film"
        hold("DELETE film")
        val page = title("film")
        page.pressTitle()
        page.pressTitle()
        page.leave()
        val model = grid()
        model.toggleWatched("film")
        gates.getValue("DELETE film").countDown()
        waitFor { writes.size == 3 && c.markOrder.pending == 0 }
        assertEquals(listOf("DELETE", "POST", "DELETE"), writes.map { it.substringBefore(' ') })
        assertEquals(false, "film" in marked)
    }

    @Test
    fun issue108_aMarkDoesNotWaitForAnotherRowsWrite() {
        marked += "ep1"
        hold("DELETE ep1")
        val model = title("show")
        model.pressRow("ep1")
        model.pressRow("ep2")
        waitFor { "ep2" in marked && model.markAsk.value == null }
        // The first row's write is still out: it shows its press.
        assertEquals(false, model.rowMarked("ep1"))
    }

    @Test
    fun issue108_aPageReadAfterAWriteWasTakenCountsForTheNextRefused() {
        marked += "film"
        refused = setOf("POST film")
        hold("DELETE film", "POST film")
        val model = title("film")
        model.pressTitle()
        model.pressTitle()
        answer("DELETE film")
        // Marked again from another device.
        marked += "film"
        model.refresh()
        waitFor { model.working() == 2 }
        answer("POST film")
        assertEquals(true, model.titleMarked())
    }

    @Test
    fun issue108_aGridReadAfterAWriteWasTakenCountsForTheNextRefused() {
        marked += "film"
        refused = setOf("POST film")
        hold("DELETE film", "POST film")
        val model = grid()
        model.toggleWatched("film")
        model.toggleWatched("film")
        answer("DELETE film")
        marked += "film"
        model.refresh()
        waitFor { !model.state.value.loading }
        answer("POST film")
        assertEquals(true, model.cardMarked())
        assertEquals(true, keptMarked())
    }

    @Test
    fun issue108_nothingGoesOnForAScreenThatWasLeft() {
        hold("POST film")
        val model = title("film")
        model.pressTitle()
        waitFor { writes.size == 1 }
        // Kept from before: a model that was left has no scope to ask for.
        val scope = model.screenModelScope.coroutineContext.job
        model.leave()
        gates.getValue("POST film").countDown()
        waitFor { scope.children.none() }
        // Answered, the question would have been put away.
        assertEquals(true, model.markAsk.value?.busy)
    }

    private fun home(): HomeSectionModel {
        val model = own { HomeSectionModel(c) }
        waitFor { model.state.value is HomeUiState.Ready && model.working() == 0 }
        return model
    }

    /** The film's page: its mark taken off and held, then the page left. */
    private fun unmarkOnThePageAndLeave() {
        val page = title("film")
        page.pressTitle()
        waitFor { writes.size == 1 }
        page.leave()
    }

    @Test
    fun issue108_aCardOnTheNextScreenGoesBackToWhatTheServerHas() {
        marked += "film"
        refused = setOf("DELETE film 2")
        hold("DELETE film")
        unmarkOnThePageAndLeave()
        val model = grid()
        // Not answered yet, so the grid still reads the film as marked.
        assertEquals(true, model.cardMarked())
        model.toggleWatched("film")
        gates.getValue("DELETE film").countDown()
        waitFor { writes.size == 2 && c.markOrder.pending == 0 }
        assertEquals(false, model.cardMarked())
        assertEquals(false, keptMarked())
    }

    @Test
    fun issue108_aPressOnHomeFollowsTheOneStillWaiting() {
        marked += "film"
        hold("DELETE film")
        val page = title("film")
        page.pressTitle()
        page.pressTitle()
        page.leave()
        val model = home()
        model.toggleWatched("film")
        gates.getValue("DELETE film").countDown()
        waitFor { writes.size == 3 && c.markOrder.pending == 0 }
        assertEquals(listOf("DELETE", "POST", "DELETE"), writes.map { it.substringBefore(' ') })
        assertEquals(false, "film" in marked)
    }

    @Test
    fun issue108_aRemovalFromContinueWatchingFollowsTheWriteStillOut() {
        marked += "film"
        hold("DELETE film")
        unmarkOnThePageAndLeave()
        val model = home()
        // Without a duration the removal is a watched mark.
        model.removeFromContinueWatching("film")
        gates.getValue("DELETE film").countDown()
        waitFor { writes.size == 2 && c.markOrder.pending == 0 }
        assertEquals(true, "film" in marked)
    }

    @Test
    fun issue108_thePlayersMarkFollowsTheWriteStillOut() {
        marked += "film"
        hold("DELETE film")
        unmarkOnThePageAndLeave()
        c.progressSync.markWatched("film")
        // Its turn is taken once it is on its way.
        waitFor { c.markOrder.pending == 2 }
        gates.getValue("DELETE film").countDown()
        waitFor { applied.size == 2 }
        assertEquals(listOf("DELETE film", "POST film"), applied.toList())
    }

    @Test
    fun issue114_anUnmarkOfTheShowFollowsThePlayersMarkStillOut() {
        marked += listOf("show", "ep2")
        hold("POST ep1")
        val page = title("show")
        c.progressSync.markWatched("ep1", showId = "show")
        waitFor { writes.size == 1 }
        page.pressTitle()
        assertEquals(1, c.markOrder.waiting)
        gates.getValue("POST ep1").countDown()
        waitFor { applied.size == 2 && c.markOrder.pending == 0 }
        assertEquals(listOf("POST ep1", "DELETE show"), applied.toList())
        assertEquals(false, "ep1" in marked)
    }

    @Test
    fun issue114_thePlayersMarkFollowsAnUnmarkOfTheShowStillOut() {
        marked += listOf("show", "ep1", "ep2")
        hold("DELETE show")
        title("show").pressTitle()
        waitFor { writes.size == 1 }
        c.progressSync.markWatched("ep1", showId = "show")
        waitFor { c.markOrder.pending == 2 }
        assertEquals(1, c.markOrder.waiting)
        gates.getValue("DELETE show").countDown()
        waitFor { applied.size == 2 && c.markOrder.pending == 0 }
        assertEquals(listOf("DELETE show", "POST ep1"), applied.toList())
        assertEquals(true, "ep1" in marked)
    }

    @Test
    fun issue114_aShowsUnmarkWaitingForThePlayersMarkGoesForItsAccount() {
        marked += "show"
        hold("POST ep1")
        val page = title("show")
        c.progressSync.markWatched("ep1", showId = "show")
        waitFor { writes.size == 1 }
        page.pressTitle()
        assertEquals(1, c.markOrder.waiting)
        runBlocking { c.accountStore.setActive("ben") }
        gates.getValue("POST ep1").countDown()
        waitFor { applied.size == 2 && c.markOrder.pending == 0 }
        assertEquals(listOf("POST ep1 tok-anna", "DELETE show tok-anna"), writes.toList())
        assertEquals(listOf("POST ep1", "DELETE show"), applied.toList())
    }

    @Test
    fun issue114_anotherAccountsUnmarkOfTheShowDoesNotWaitForThePlayersMark() {
        marked += "show"
        hold("POST ep1")
        c.progressSync.markWatched("ep1", showId = "show")
        waitFor { writes.size == 1 }
        runBlocking { c.accountStore.setActive("ben") }
        title("show").pressTitle()
        assertEquals(0, c.markOrder.waiting)
        waitFor { applied.toList() == listOf("DELETE show") }
    }

    @Test
    fun issue114_anUnmarkOfTheShowFollowsAKeptMarkOnItsWay() {
        marked += "show"
        // No answer for the player's mark: kept, and sent later.
        refused = setOf("POST ep1 1")
        val page = title("show")
        c.progressSync.markWatched("ep1", showId = "show")
        waitFor { runBlocking { c.progressSync.hasPending() } }
        hold("POST ep1")
        val flush = c.appScope.launch { c.progressSync.flush() }
        waitFor { writes.size == 2 }
        page.pressTitle()
        assertEquals(1, c.markOrder.waiting)
        gates.getValue("POST ep1").countDown()
        waitFor { flush.isCompleted && applied.size == 2 && c.markOrder.pending == 0 }
        assertEquals(listOf("POST ep1", "DELETE show"), applied.toList())
        assertEquals(false, "ep1" in marked)
    }

    /** Anna's token runs out; the sign-in service renews it once the gate
     *  "token" opens. */
    private fun tokenRunsOut() {
        hold("token")
        runBlocking {
            c.accountStore.addOrUpdate(account("anna").copy(accessToken = "tok-old", refreshToken = "refresh-anna", expiresAtEpochMillis = 0))
        }
    }

    @Test
    fun issue114_anUnmarkOfTheShowFollowsThePlayersMarkStillRenewingItsToken() {
        marked += "show"
        val page = title("show")
        tokenRunsOut()
        c.progressSync.markWatched("ep1", openedFor = "anna", showId = "show")
        waitFor { renewals.get() == 1 }
        page.pressTitle()
        assertEquals(1, c.markOrder.waiting)
        gates.getValue("token").countDown()
        waitFor { applied.size == 2 && c.markOrder.pending == 0 }
        assertEquals(listOf("POST ep1", "DELETE show"), applied.toList())
        assertEquals(false, "ep1" in marked)
    }

    @Test
    fun issue114_aPlayersMarkGivenUpAfterASwitchHoldsNothingUp() {
        marked += "show"
        val page = title("show")
        tokenRunsOut()
        c.progressSync.markWatched("ep1", openedFor = "anna", showId = "show")
        waitFor { renewals.get() == 1 }
        page.pressTitle()
        // Switched while the token renews: the player's mark is not sent.
        runBlocking { c.accountStore.setActive("ben") }
        gates.getValue("token").countDown()
        waitFor { applied.size == 1 && c.markOrder.pending == 0 }
        assertEquals(listOf("DELETE show tok-anna"), writes.toList())
    }

    @Test
    fun issue117_aKeptMarkIsNotSentAfterALaterUnmarkOfItsShow() {
        marked += "show"
        // No answer for the player's mark: kept, and sent later.
        refused = setOf("POST ep1 1")
        val page = title("show")
        c.progressSync.markWatched("ep1", showId = "show")
        waitFor { runBlocking { c.progressSync.hasPending() } }
        page.pressTitle()
        waitFor { applied.size == 1 && c.markOrder.pending == 0 }
        runBlocking { c.progressSync.flush() }
        assertEquals(listOf("DELETE show"), applied.toList())
        assertEquals(false, "ep1" in marked)
    }

    /** The player's mark of ep1 gets no answer and is kept. */
    private fun keepTheMark() {
        refused = refused + "POST ep1 1"
        c.progressSync.markWatched("ep1", showId = "show")
        waitFor { runBlocking { c.progressSync.hasPending() } && c.markOrder.pending == 0 }
    }

    @Test
    fun issue117_aKeptMarkIsNotSentAfterALaterUnmarkOfItsEpisode() {
        marked += "ep1"
        val page = title("show")
        keepTheMark()
        page.pressRow("ep1")
        waitFor { applied.size == 1 && c.markOrder.pending == 0 }
        runBlocking { c.progressSync.flush() }
        assertEquals(listOf("DELETE ep1"), applied.toList())
    }

    @Test
    fun issue117_aKeptMarkWaitingBehindAnUnmarkOfTheShowIsNotSent() {
        marked += "show"
        val page = title("show")
        keepTheMark()
        hold("DELETE show")
        page.pressTitle()
        waitFor { writes.size == 2 }
        val flush = c.appScope.launch { c.progressSync.flush() }
        waitFor { c.markOrder.waiting == 1 }
        gates.getValue("DELETE show").countDown()
        waitFor { flush.isCompleted && c.markOrder.pending == 0 }
        assertEquals(listOf("DELETE show"), applied.toList())
        assertEquals(2, writes.size)
    }

    @Test
    fun issue117_aMarkStillOutAtTheUnmarkOfTheShowIsNotKept() {
        marked += "show"
        hold("POST ep1")
        refused = setOf("POST ep1 1")
        val page = title("show")
        c.progressSync.markWatched("ep1", showId = "show")
        waitFor { writes.size == 1 }
        page.pressTitle()
        gates.getValue("POST ep1").countDown()
        waitFor { applied.size == 1 && c.markOrder.pending == 0 }
        assertEquals(false, runBlocking { c.progressSync.hasPending() })
    }

    @Test
    fun issue117_aRefusedUnmarkOfTheShowLeavesTheKeptMarkToSend() {
        marked += "show"
        refused = setOf("DELETE show")
        val page = title("show")
        keepTheMark()
        page.pressTitle()
        waitFor { writes.size == 2 && c.markOrder.pending == 0 }
        runBlocking { c.progressSync.flush() }
        assertEquals(listOf("POST ep1"), applied.toList())
    }

    @Test
    fun issue117_anotherAccountsUnmarkOfTheShowLeavesTheKeptMarkToSend() {
        marked += "show"
        keepTheMark()
        runBlocking { c.accountStore.setActive("ben") }
        title("show").pressTitle()
        waitFor { applied.size == 1 && c.markOrder.pending == 0 }
        runBlocking { c.accountStore.setActive("anna") }
        runBlocking { c.progressSync.flush() }
        assertEquals(listOf("DELETE show", "POST ep1"), applied.toList())
    }

    @Test
    fun issue117_aShowUnmarkedFromACardBeforeTheServerHasSaidDropsItsEpisodesKeptMarks() {
        marked += "show"
        keepTheMark()
        val model = own { BrowseScreenModel(c, "series") }
        waitFor { !model.state.value.loading && model.state.value.items.isNotEmpty() && model.working() <= 1 }
        // No page that asks about dated viewings was opened.
        assertNull(c.datedViewings.kept.value)
        model.toggleWatched("show")
        waitFor { applied.size == 1 && c.markOrder.pending == 0 }
        runBlocking { c.progressSync.flush() }
        assertEquals(listOf("DELETE show"), applied.toList())
    }

    @Test
    fun issue117_aMarkMadeAfterTheUnmarkOfTheShowStaysKept() {
        marked += "show"
        hold("DELETE show")
        refused = setOf("POST ep1 1")
        title("show").pressTitle()
        waitFor { writes.size == 1 }
        c.progressSync.markWatched("ep1", showId = "show")
        waitFor { c.markOrder.waiting == 1 }
        gates.getValue("DELETE show").countDown()
        waitFor { writes.size == 2 && c.markOrder.pending == 0 }
        waitFor { runBlocking { c.progressSync.hasPending() } }
        runBlocking { c.progressSync.flush() }
        assertEquals(listOf("DELETE show", "POST ep1"), applied.toList())
    }

    /** Holds the next [reads] answers of [path]. */
    private fun holdRead(path: String, reads: Int = 1) = Hold(reads).also { holds[path] = it }

    /** Waits until the server has made the answers [hold] keeps back. */
    private fun asked(hold: Hold) = waitFor { hold.held.get() >= hold.reads }

    @Test
    fun issue108_aPageReadAskedBeforeAWriteWasTakenDoesNotBringTheOldMarkBack() {
        hold("POST film")
        val model = title("film")
        model.pressTitle()
        val read = holdRead("/api/v1/items/film")
        model.refresh()
        asked(read)
        answer("POST film")
        read.open.countDown()
        waitFor { model.working() == 0 }
        assertEquals(true, model.titleMarked())
    }

    @Test
    fun issue108_aRowsReadAskedBeforeAWriteWasTakenDoesNotBringTheOldMarkBack() {
        hold("POST ep1")
        val model = title("show")
        model.pressRow("ep1")
        val read = holdRead("/api/v1/series/show/episodes")
        model.refresh()
        asked(read)
        answer("POST ep1")
        read.open.countDown()
        waitFor { model.working() == 0 }
        assertEquals(true, model.rowMarked("ep1"))
    }

    @Test
    fun issue108_aNewPagesFirstReadAskedBeforeAWriteWasTakenShowsTheNewMark() {
        hold("POST film")
        val page = title("film")
        page.pressTitle()
        page.leave()
        val read = holdRead("/api/v1/items/film")
        val model = own { DetailScreenModel(c, "film") }
        asked(read)
        answer("POST film")
        read.open.countDown()
        waitFor { model.state.value is DetailUiState.Ready && model.working() == 0 }
        assertEquals(true, model.titleMarked())
    }

    @Test
    fun issue108_aGridReadAskedBeforeAWriteWasTakenDoesNotBringTheOldMarkBack() {
        hold("POST film")
        val model = grid()
        model.toggleWatched("film")
        val read = holdRead("/api/v1/items")
        model.refresh()
        asked(read)
        answer("POST film")
        read.open.countDown()
        waitFor { !model.state.value.loading }
        assertEquals(true, model.cardMarked())
        assertEquals(true, keptMarked())
    }

    @Test
    fun issue108_aGridsNextPageAskedBeforeAWriteWasTakenShowsTheNewMark() {
        val model = own { BrowseScreenModel(c, "movie", pageSize = 1) }
        waitFor { !model.state.value.loading && model.state.value.items.isNotEmpty() }
        val page = title("film")
        val read = holdRead("/api/v1/items")
        model.loadMore()
        asked(read)
        page.pressTitle()
        waitFor { c.markOrder.pending == 0 && "film" in marked }
        read.open.countDown()
        waitFor { !model.state.value.loading }
        assertEquals(true, model.state.value.items.single { it.id == "film" }.watchedAt != null)
    }

    @Test
    fun issue108_aHomeReadAskedBeforeAWriteWasTakenDoesNotBringTheCardBack() {
        hidesWatched = true
        val model = home()
        fun rows() = (model.state.value as HomeUiState.Ready).let { it.recentMovies + it.topRated }.map { it.id }
        assertEquals(true, "film" in rows())
        // The three rails of titles; the hero's pool is kept from before.
        val read = holdRead("/api/v1/items", reads = 3)
        model.refresh()
        asked(read)
        model.toggleWatched("film")
        // The load after the write is through; the older one still waits.
        waitFor { c.markOrder.pending == 0 && model.working() == 1 }
        read.open.countDown()
        waitFor { model.working() == 0 }
        assertEquals(emptyList<String>(), rows())
    }

    private companion object {
        const val WAIT_MS = 20_000L
    }
}
