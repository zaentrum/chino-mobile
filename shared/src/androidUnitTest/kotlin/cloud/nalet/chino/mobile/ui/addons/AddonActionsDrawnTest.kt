package cloud.nalet.chino.mobile.ui.addons

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performClick
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.addons.ACTION_TIMEOUT_MS
import cloud.nalet.chino.mobile.data.addons.AddonRoute
import cloud.nalet.chino.mobile.data.addons.HandClock
import cloud.nalet.chino.mobile.data.addons.KEPT
import cloud.nalet.chino.mobile.data.addons.LIST
import cloud.nalet.chino.mobile.data.addons.LIST_ETAG
import cloud.nalet.chino.mobile.data.addons.TITLE_SINTEL
import cloud.nalet.chino.mobile.data.addons.TOAST_MS
import cloud.nalet.chino.mobile.data.addons.Toast
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.drawnComposeRule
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
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 19.C15: an addon's actions on a page of a phone (19.7, figures 19.19 and
 * 19.20) as drawn, against a server stood up in the test that answers as
 * portal-api does for the sample addon: the button that rests while it is
 * sent, the question first, the toast and the content read again, the
 * warning banner, a sign-in renewed, the 15 seconds an action is waited for,
 * and nothing settled for another account or after the page went.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class AddonActionsDrawnTest {
    /** Its steps are written for coroutines that run at once. */
    @get:Rule
    val compose = drawnComposeRule(onTestThread = false)

    private val app = RuntimeEnvironment.getApplication() as Application

    @get:Rule
    val graphs = AppGraphs()

    /** Sintel's page once it was kept: a status in place of the button. */
    private val sintelKept = TITLE_SINTEL.replace(
        """"actions": [{"key": "keep", "label": "keep", "with": {"id": 3}}],""",
        """"actions": [{"confirm": "Let go of Sintel? It leaves the titles you kept.", "danger": true, "key": "let-go", "label": "let go", "with": {"id": 3}}],
           "status": {"state": "success", "text": "kept"},""",
    )

    @Volatile private var sintel = TITLE_SINTEL
    @Volatile private var bensList = LIST

    /** What portal-api answers an action, by the bearer it came with. */
    @Volatile private var actionAnswer: (bearer: String?) -> MockResponse = { json("""{"done":{"toast":"Kept Sintel"}}""") }
    /** Holds an action's answer back until it is let go. */
    @Volatile private var actionHeld: CountDownLatch? = null
    /** What the sign-in service answers a renewal. */
    @Volatile private var renewalAnswer: () -> MockResponse = {
        json("""{"access_token":"tok-anna-2","refresh_token":"refresh-anna-2","expires_in":300,"token_type":"Bearer"}""")
    }
    /** Holds the read of Sintel's page back until it is let go. */
    @Volatile private var sintelHeld: CountDownLatch? = null
    /** The actions answered. */
    private val actionsAnswered = java.util.concurrent.atomic.AtomicInteger()

    /** Every request: its method and path, its bearer and its body. */
    private data class Seen(val method: String, val path: String, val bearer: String?, val body: String, val type: String?)

    private val seen: MutableList<Seen> = Collections.synchronizedList(mutableListOf())

    /** The requests so far, copied under the list's lock: the server's
     *  thread adds to it meanwhile. */
    private fun log(): List<Seen> = synchronized(seen) { seen.toList() }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val bearer = request.getHeader("Authorization")
                seen += Seen(request.method.orEmpty(), path, bearer, request.body.readUtf8(), request.getHeader("Content-Type"))
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{"extensions":true}}""")
                    path == "/api/portal/contributions/chino?schema=1" ->
                        if (bearer == "Bearer tok-ben") json(bensList) else json(LIST).setHeader("ETag", LIST_ETAG)
                    path.contains("/actions/") -> {
                        actionHeld?.await(20, TimeUnit.SECONDS)
                        actionAnswer(bearer).also { actionsAnswered.incrementAndGet() }
                    }
                    path.startsWith("/api/portal/contributions/chino/sample/kept") -> json(KEPT)
                    path.startsWith("/api/portal/contributions/chino/sample/title?") -> {
                        sintelHeld?.await(20, TimeUnit.SECONDS)
                        json(sintel)
                    }
                    path == "/auth/protocol/openid-connect/token" -> renewalAnswer()
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    @After
    fun tearDown() {
        actionHeld?.let { while (it.count > 0) it.countDown() }
        sintelHeld?.let { while (it.count > 0) it.countDown() }
        web.shutdown()
    }

    /** The phone, signed in as Anna to the test's server, its list read. */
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

    private var showing by mutableStateOf(true)
    private var backs = 0

    private val sintelsPage = AddonRoute("sample", "title", mapOf("id" to "3", "kind" to "movie"))

    private fun open(route: AddonRoute, c: AppContainer = phone(), clock: HandClock? = null) {
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalPageTimers provides clock, LocalAddonGo provides AddonGo { }) {
                if (showing) AddonPage(route, onBack = { backs++ }, onTab = {})
            }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun button(label: String) = compose.onNode(hasText(label).and(hasClickAction()))

    private fun actions() = log().filter { "/actions/" in it.path }

    /** Whether an action was sent, once the app had its turn: its sends run
     *  on the main thread. */
    private fun sent(): Boolean {
        compose.waitForIdle()
        return actions().isNotEmpty()
    }

    /** Whether the actions held back were answered, once the app had its turn. */
    private fun answered(n: Int): Boolean {
        compose.waitForIdle()
        return actionsAnswered.get() == n
    }

    private fun reads(prefix: String) = log().count { it.method == "GET" && it.path.startsWith(prefix) }

    private val sintelsReads get() = reads("/api/portal/contributions/chino/sample/title?")

    /** The region a screen reader hears the banner from, and what it says. */
    private fun warningHeard(): String? = compose.onAllNodes(
        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
            .and(SemanticsMatcher("says a warning") { n -> n.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith("warning: ") } }),
        useUnmergedTree = true,
    ).fetchSemanticsNodes().firstOrNull()?.config?.get(SemanticsProperties.ContentDescription)?.single()

    /** Sintel's page, drawn. */
    private fun sintelsPageDrawn(c: AppContainer = phone(), clock: HandClock? = null) {
        open(sintelsPage, c, clock)
        compose.waitUntil(20_000) { shows("Sintel") && shows("keep") }
    }

    @Test
    fun aButtonSendsItsActionWithTheBearerAndRestsUntilItCameToSomething() {
        actionHeld = CountDownLatch(1)
        sintelsPageDrawn()
        button("keep").performClick()
        compose.waitUntil(10_000) { sent() }
        // Sent to portal-api alone, with the action's values and Anna's bearer.
        assertEquals(
            listOf(Seen("POST", "/api/portal/contributions/chino/sample/title/actions/keep", "Bearer tok-anna", """{"id":3}""", "application/json")),
            actions().map { it.copy(type = it.type?.substringBefore(';')) },
        )
        // It rests: a second press sends nothing.
        button("keep").assertIsNotEnabled()
        button("keep").performClick()
        compose.waitForIdle()
        sintel = sintelKept
        actionHeld?.countDown()
        // Taken: the toast, and the page read again shows what is true now.
        compose.waitUntil(10_000) { shows("Kept Sintel") && shows("kept") }
        assertEquals(1, actions().size)
        assertEquals(2, sintelsReads)
        assertTrue(log().filter { it.path.startsWith("/api/portal/contributions/chino/sample/title?") }.all { it.bearer == "Bearer tok-anna" })
        assertEquals(null, warningHeard())
    }

    @Test
    fun theContentReadAgainShowsAStatusInPlaceOfTheButton() {
        sintelsPageDrawn()
        sintel = sintelKept
        button("keep").performClick()
        compose.waitUntil(10_000) { shows("Kept Sintel") && shows("kept") && shows("let go") }
        assertFalse(shows("keep"))
        // What showed stayed until the new answer was in: no blocks between.
        assertFalse(shows("couldn't load this page"))
    }

    @Test
    fun theQuestionOfAButtonThePageNoLongerHasClosesAndSendsNothing() {
        // Kept, and on its way: the page is read again on its own.
        val onItsWay = sintelKept.replace(""""text": "kept"},""", """"text": "kept"}, "progress": {"share": 10},""")
        sintel = onItsWay
        val clock = HandClock()
        open(sintelsPage, clock = clock)
        compose.waitUntil(20_000) { shows("Sintel") && shows("let go") }
        button("let go").performClick()
        val question = "Let go of Sintel? It leaves the titles you kept."
        compose.waitUntil(10_000) { shows(question) }

        // The next read has another button in that one's place.
        sintel = onItsWay.replace(""""key": "let-go", "label": "let go"""", """"key": "retry", "label": "try again"""")
        compose.waitUntil(10_000) { compose.runOnIdle { clock.armed } > 0 }
        compose.runOnIdle { clock.advance(5_000) }
        compose.waitUntil(10_000) { shows("try again") }
        assertFalse(shows(question))
        assertFalse(sent())
    }

    @Test
    fun aRowsActionAsksFirstAndCancelSendsNothing() {
        actionAnswer = { json("""{"done":{"toast":"Let go of Pioneer One"}}""") }
        open(AddonRoute("sample", "kept"))
        compose.waitUntil(20_000) { shows("Pioneer One") }
        compose.onNodeWithContentDescription("actions for Pioneer One", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { shows("let go") }
        button("let go").performClick()
        // The question: the action's label, the addon's sentence, cancel and
        // the action again.
        compose.waitUntil(5_000) { shows("Let go of Pioneer One? It leaves the titles you kept.") }
        assertTrue(shows("cancel"))
        button("cancel").performClick()
        compose.waitForIdle()
        assertFalse(shows("Let go of Pioneer One? It leaves the titles you kept."))
        assertEquals(emptyList(), actions())

        compose.onNodeWithContentDescription("actions for Pioneer One", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { shows("let go") }
        button("let go").performClick()
        compose.waitUntil(5_000) { shows("Let go of Pioneer One? It leaves the titles you kept.") }
        button("let go").performClick()
        compose.waitUntil(10_000) { shows("Let go of Pioneer One") && sent() }
        assertEquals(
            listOf("/api/portal/contributions/chino/sample/kept/actions/let-go" to """{"id":8}"""),
            actions().map { it.path to it.body },
        )
        assertFalse(shows("Let go of Pioneer One? It leaves the titles you kept."))
    }

    @Test
    fun anActionThatFailedShowsTheBannerAndNoToastAndNothingChanges() {
        actionAnswer = { MockResponse().setResponseCode(502) }
        sintelsPageDrawn()
        button("keep").performClick()
        compose.waitUntil(10_000) { shows("That didn't work: Sample addon didn't answer.") }
        assertFalse(shows("Kept Sintel"))
        assertEquals(1, sintelsReads)
        button("keep").assertIsEnabled()
        // Heard politely, "warning:" before it.
        compose.waitUntil(5_000) { warningHeard() == "warning: That didn't work: Sample addon didn't answer." }
        // Under the page for one thing's name: before what it shows.
        val banner = compose.onNode(hasText("That didn't work: Sample addon didn't answer."), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val title = compose.onNode(hasText("Sintel"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(banner.bottom <= title.top, "the banner stands above the title: $banner, $title")

        // Refused: it says so.
        actionAnswer = { MockResponse().setResponseCode(409) }
        button("keep").performClick()
        compose.waitUntil(10_000) { shows("That didn't work: Sample addon refused it.") }
        assertFalse(shows("That didn't work: Sample addon didn't answer."))
        // An action that works takes the banner away.
        actionAnswer = { json("""{"done":{"toast":"Kept Sintel"}}""") }
        button("keep").performClick()
        compose.waitUntil(10_000) { shows("Kept Sintel") }
        assertFalse(shows("That didn't work: Sample addon refused it."))
        compose.waitUntil(5_000) { warningHeard() == null }
    }

    @Test
    fun onAListTheBannerStandsAtThePagesHead() {
        actionAnswer = { MockResponse().setResponseCode(500) }
        open(AddonRoute("sample", "kept"))
        compose.waitUntil(20_000) { shows("Pioneer One") }
        compose.onNodeWithContentDescription("actions for Pioneer One", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { shows("let go") }
        button("let go").performClick()
        compose.waitUntil(5_000) { shows("cancel") }
        compose.onAllNodes(hasText("let go").and(hasClickAction())).fetchSemanticsNodes().let { assertEquals(1, it.size) }
        button("let go").performClick()
        compose.waitUntil(10_000) { shows("That didn't work: Sample addon didn't answer.") }
        val banner = compose.onNode(hasText("That didn't work: Sample addon didn't answer."), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val row = compose.onNode(hasText("Pioneer One"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(banner.bottom <= row.top, "the banner stands above the rows: $banner, $row")
    }

    @Test
    fun aContributionGoneHasTheListAskedAgain() {
        actionAnswer = { MockResponse().setResponseCode(404) }
        val c = phone()
        val before = reads("/api/portal/contributions/chino?schema=1")
        sintelsPageDrawn(c)
        button("keep").performClick()
        compose.waitUntil(10_000) { shows("That didn't work: Sample addon refused it.") && reads("/api/portal/contributions/chino?schema=1") > before }
    }

    @Test
    fun anActionIsWaitedForFifteenSecondsAtTheMostAndItsToastLeavesAfterFive() {
        val clock = HandClock()
        actionHeld = CountDownLatch(1)
        sintelsPageDrawn(clock = clock)
        button("keep").performClick()
        compose.waitUntil(10_000) { sent() }
        compose.runOnIdle { clock.advance(ACTION_TIMEOUT_MS - 1) }
        compose.waitForIdle()
        button("keep").assertIsNotEnabled()
        assertFalse(shows("That didn't work: Sample addon didn't answer."))
        compose.runOnIdle { clock.advance(1) }
        compose.waitUntil(5_000) { shows("That didn't work: Sample addon didn't answer.") }
        button("keep").assertIsEnabled()
        // What it came to after that counts for nothing.
        actionHeld?.countDown()
        compose.waitForIdle()
        Thread.sleep(300)
        compose.waitForIdle()
        assertFalse(shows("Kept Sintel"))
        assertEquals(1, sintelsReads)

        // Sent again and taken: the toast leaves by itself after five seconds.
        actionHeld = null
        button("keep").performClick()
        compose.waitUntil(10_000) { shows("Kept Sintel") }
        compose.runOnIdle { clock.advance(TOAST_MS - 1) }
        compose.waitForIdle()
        assertTrue(shows("Kept Sintel"))
        compose.runOnIdle { clock.advance(1) }
        compose.waitUntil(5_000) { !shows("Kept Sintel") }
    }

    @Test
    fun theToastStandsAtThePagesFootAboveTheTabs() {
        sintelsPageDrawn()
        button("keep").performClick()
        compose.waitUntil(10_000) { shows("Kept Sintel") }
        val toast = compose.onNode(hasText("Kept Sintel"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val tab = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab), useUnmergedTree = true)
            .fetchSemanticsNodes().first().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val gap = with(compose.density) { (tab.top - toast.bottom).toDp().value }
        assertTrue(gap in 24f..40f, "the toast stands above the tabs: $gap dp")
        // In the middle.
        assertEquals(root.center.x, toast.center.x, with(compose.density) { 16.dp.toPx() })
        // A screen reader hears it.
        compose.waitUntil(5_000) {
            compose.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite).and(hasContentDescription("Kept Sintel")),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun ofTwoToastsTheNewestIsHeard() {
        var toasts by mutableStateOf(listOf(Toast(1, "Kept Sintel")))
        // The test's clock is moved by hand (issue 39): the region says the
        // newest SAID_AGAIN_AFTER_MS after it went empty, on that clock. A
        // waitUntil moves it one frame per poll, within a time on the wall,
        // and on a busy machine the wall's time ran out first.
        compose.mainClock.autoAdvance = false
        compose.setContent { AddonToaster(toasts) }
        compose.mainClock.advanceTimeBy(100)
        assertEquals("Kept Sintel", toastHeard())
        // A second one while the first still shows: the region goes empty,
        // then says the second.
        toasts = listOf(Toast(1, "Kept Sintel"), Toast(2, "Let go of Sintel"))
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(100)
        assertEquals(null, toastHeard())
        compose.mainClock.advanceTimeBy(SAID_AGAIN_AFTER_MS)
        assertEquals("Let go of Sintel", toastHeard())
    }

    /** What the toasts' region says to a screen reader. */
    private fun toastHeard(): String? = compose.onAllNodes(
        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        useUnmergedTree = true,
    ).fetchSemanticsNodes().firstOrNull()?.config?.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }?.firstOrNull()

    @Test
    fun aSignInThatRanOutIsRenewedAndTheActionSentOnceMore() {
        actionAnswer = { bearer ->
            if (bearer == "Bearer tok-anna") MockResponse().setResponseCode(401) else json("""{"done":{"toast":"Kept Sintel"}}""")
        }
        sintelsPageDrawn()
        button("keep").performClick()
        compose.waitUntil(10_000) { shows("Kept Sintel") }
        assertEquals(listOf("Bearer tok-anna", "Bearer tok-anna-2"), actions().map { it.bearer })
        assertEquals(1, log().count { it.path == "/auth/protocol/openid-connect/token" })
        val renewal = log().single { it.path == "/auth/protocol/openid-connect/token" }
        assertTrue("grant_type=refresh_token" in renewal.body && "refresh_token=refresh-anna" in renewal.body, renewal.body)
        assertFalse(shows("That didn't work: Sample addon refused it."))
    }

    @Test
    fun aSignInRenewedMeanwhileIsSentWithoutRenewingAgain() {
        actionHeld = CountDownLatch(1)
        actionAnswer = { bearer ->
            if (bearer == "Bearer tok-anna") MockResponse().setResponseCode(401) else json("""{"done":{"toast":"Kept Sintel"}}""")
        }
        val c = phone()
        sintelsPageDrawn(c)
        button("keep").performClick()
        compose.waitUntil(10_000) { sent() }
        // Another call renewed Anna's sign-in while the action was out.
        runBlocking {
            c.accountStore.addOrUpdate(
                Account(
                    id = "anna", displayName = "Anna", email = "", accessToken = "tok-anna-3", refreshToken = "refresh-anna-3",
                    expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        actionHeld?.countDown()
        compose.waitUntil(10_000) { shows("Kept Sintel") }
        // Sent once more with that token, and the sign-in service not asked.
        assertEquals(listOf("Bearer tok-anna", "Bearer tok-anna-3"), actions().map { it.bearer })
        assertEquals(0, log().count { it.path == "/auth/protocol/openid-connect/token" })
    }

    @Test
    fun aRenewalTheSignInServiceRefusesIsRefused() {
        actionAnswer = { MockResponse().setResponseCode(401) }
        renewalAnswer = { json("""{"error":"invalid_grant"}""").setResponseCode(400) }
        sintelsPageDrawn()
        button("keep").performClick()
        compose.waitUntil(10_000) { shows("That didn't work: Sample addon refused it.") }
        assertEquals(1, log().count { it.path == "/auth/protocol/openid-connect/token" })
        assertEquals(listOf("Bearer tok-anna"), actions().map { it.bearer })
    }

    @Test
    fun aSecondRefusalOfTheSignInIsRefused() {
        actionAnswer = { MockResponse().setResponseCode(401) }
        sintelsPageDrawn()
        button("keep").performClick()
        compose.waitUntil(10_000) { shows("That didn't work: Sample addon refused it.") }
        assertEquals(listOf("Bearer tok-anna", "Bearer tok-anna-2"), actions().map { it.bearer })
    }

    @Test
    fun whatAnActionCameToOnceAnotherAccountIsSignedInShowsNowhere() {
        actionHeld = CountDownLatch(1)
        val c = phone()
        sintelsPageDrawn(c)
        button("keep").performClick()
        compose.waitUntil(10_000) { sent() }
        runBlocking {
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
        // The page is read again as Ben.
        compose.waitUntil(10_000) { log().any { it.path.startsWith("/api/portal/contributions/chino/sample/title?") && it.bearer == "Bearer tok-ben" } }
        compose.waitUntil(10_000) { shows("keep") }
        val asBen = sintelsReads
        actionHeld?.countDown()
        compose.waitUntil(5_000) { answered(1) }
        Thread.sleep(500)
        compose.waitForIdle()
        assertFalse(shows("Kept Sintel"))
        assertEquals(asBen, sintelsReads)
        button("keep").assertIsEnabled()
    }

    @Test
    fun aPagesContentWaitsOnThePagesClock() {
        sintelHeld = CountDownLatch(1)
        val clock = HandClock()
        open(sintelsPage, clock = clock)
        compose.waitUntil(10_000) { sintelsReads == 1 }
        compose.waitForIdle()
        // Its read asked and not answered: the blocks wait 0.4 s on the
        // page's clock, as its actions do theirs.
        assertEquals(1, clock.armed)
        sintelHeld?.countDown()
        compose.waitUntil(10_000) { shows("keep") }
        compose.waitForIdle()
        assertEquals(0, clock.armed)
    }

    @Test
    fun aPageThatWentBeforeTheAnswerSettlesNothing() {
        actionHeld = CountDownLatch(1)
        val clock = HandClock()
        sintelsPageDrawn(clock = clock)
        button("keep").performClick()
        compose.waitUntil(10_000) { sent() }
        showing = false
        compose.waitForIdle()
        actionHeld?.countDown()
        // The request isn't stopped: it may have reached the addon already.
        compose.waitUntil(5_000) { answered(1) }
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals(1, sintelsReads)
        assertFalse(shows("Kept Sintel"))
        // Nor is a toast kept for it, waiting to leave: no timer is left.
        assertEquals(0, clock.armed)
    }

    @Test
    fun aSecondFailureOfTheSameWordsIsHeardAgain() {
        val warning = "warning: That didn't work: Sample addon didn't answer."
        var said by mutableStateOf(warning)
        var at by mutableStateOf(1)
        val heard = mutableListOf<String>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val h = rememberHeard(said, at)
            SideEffect { if (heard.lastOrNull() != h) heard += h }
        }
        compose.mainClock.advanceTimeBy(100)
        assertEquals(listOf("", warning), heard)
        // The same words for a second failure: the region is empty first,
        // long enough for the change to be seen, then says them again.
        at = 2
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(200)
        assertEquals(listOf("", warning, ""), heard)
        compose.mainClock.advanceTimeBy(SAID_AGAIN_AFTER_MS)
        assertEquals(listOf("", warning, "", warning), heard)
        // Other words: the same.
        said = "warning: That didn't work: Sample addon refused it."
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(100)
        assertEquals("", heard.last())
        compose.mainClock.advanceTimeBy(SAID_AGAIN_AFTER_MS)
        assertEquals(said, heard.last())
        // Nothing to say: at once.
        said = ""
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(50)
        assertEquals(listOf("", warning, "", warning, "", "warning: That didn't work: Sample addon refused it.", ""), heard)
    }
}
