package cloud.nalet.chino.mobile.ui.addons

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import cloud.nalet.chino.mobile.data.addons.AddonRoute
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.addons.HandClock
import cloud.nalet.chino.mobile.data.addons.LIST
import cloud.nalet.chino.mobile.data.addons.LIST_ETAG
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.drawnActivityRule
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Issues 80 and 81, 19.C21: an addon's page as drawn, on a clock moved by
 * hand, against a server that answers as portal-api does: read again while
 * something is on its way (19.8), keeping the place; and its numbers in the
 * form of the phone's language (19.9).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp")
class AddonProgressReadsDrawnTest {
    /** Its coroutines run on the main thread in their turn, as on a phone: a
     *  page is seen before its first answer is in, never after. */
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    @get:Rule
    val graphs = AppGraphs()

    /** What the kept list answers now. */
    @Volatile private var body = list(row("Pioneer One", share = 62))
    private val reads = AtomicInteger()

    /** The bodies of the actions sent. */
    private val posted = CopyOnWriteArrayList<String>()

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    "/actions/" in path -> json("""{"done":{"toast":"done"}}""").also { posted += request.body.readUtf8() }
                    path == "/api/config" -> json("""{"product":"chino","features":{"extensions":true}}""")
                    path == "/api/portal/contributions/chino?schema=1" -> json(LIST).setHeader("ETag", LIST_ETAG)
                    path == "/api/portal/contributions/chino/sample/kept" -> json(body).also { reads.incrementAndGet() }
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

    private fun row(title: String, share: Int? = null, status: String = "on its way", state: String = "active", progress: String? = null): String {
        val p = progress ?: share?.let { """{"share": $it, "state": "$state"}""" }
        return """{"title": "$title", "open": {"item": "demo-${title.replace(' ', '-').lowercase()}"}, "status": {"state": "information", "text": "$status"},
            "actions": [{"key": "let-go", "label": "let go of $title", "with": {"id": 8}}]
            ${p?.let { ""","progress": $it""" }.orEmpty()}}"""
    }

    private fun list(vararg rows: String) =
        """{"addon": "sample", "key": "kept", "template": "list", "title": "kept", "items": [${rows.joinToString(",")}]}"""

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

    private val clock = HandClock()
    private var showing by mutableStateOf(true)

    /** The kept page over a navigator, as the app shows it; drawn once its
     *  first answer is in. */
    private fun open(first: String = "Pioneer One") {
        val c = phone()
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalPageTimers provides clock) {
                if (showing) Navigator(AddonPageScreen("sample", "kept")) { CurrentScreen() }
            }
        }
        compose.waitUntil(20_000) { shows(first) }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun says(said: String) =
        compose.onAllNodes(hasContentDescription(said), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun told(said: String) = compose.onAllNodes(
        hasContentDescription(said).and(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)),
        useUnmergedTree = true,
    ).fetchSemanticsNodes().isNotEmpty()

    private fun armed() = compose.runOnIdle { clock.armed }

    private fun advance(ms: Long) = compose.runOnIdle { clock.advance(ms) }

    /** The page waits for its next read, then [ms] pass. */
    private fun nextRead(ms: Long = 5_000) {
        compose.waitUntil(10_000) { armed() > 0 }
        advance(ms)
    }

    private fun front(front: Boolean) {
        compose.activityRule.scenario.moveToState(if (front) Lifecycle.State.RESUMED else Lifecycle.State.CREATED)
        compose.waitForIdle()
    }

    private fun nodeOf(said: String) = compose.onNodeWithContentDescription(said, useUnmergedTree = true).fetchSemanticsNode().id

    @Test
    fun issue80_aPageIsReadAgainEveryFiveSecondsWhileSomethingMoves() {
        open()
        assertTrue(shows("62%"))
        body = list(row("Pioneer One", share = 70))
        nextRead(4_999)
        assertEquals(1, reads.get())
        advance(1)
        compose.waitUntil(10_000) { shows("70%") }
        assertEquals(2, reads.get())
    }

    /** A lifecycle in front that says so only when [say] is called. */
    private class SaidLate : LifecycleOwner {
        private val heard = mutableListOf<LifecycleEventObserver>()
        override val lifecycle = object : Lifecycle() {
            override val currentState = State.RESUMED
            override fun addObserver(observer: LifecycleObserver) {
                heard += observer as LifecycleEventObserver
            }

            override fun removeObserver(observer: LifecycleObserver) {
                heard.removeAll { it === observer }
            }
        }

        fun say() = heard.toList().forEach { it.onStateChanged(this, Lifecycle.Event.ON_START) }
    }

    /** The first answer can be in before the page heard that it is in front:
     *  opened in front, it isn't read a second time for that. */
    @Test
    fun issue80_aPageOpenedInFrontIsReadOnceHoweverLateItHearsOfIt() {
        val c = phone()
        val owner = SaidLate()
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalPageTimers provides clock,
                LocalAddonGo provides AddonGo { },
                LocalLifecycleOwner provides owner,
            ) {
                AddonPage(AddonRoute("sample", "kept"), onBack = {}, onTab = {})
            }
        }
        compose.waitUntil(20_000) { shows("Pioneer One") }
        compose.runOnIdle { owner.say() }
        assertFalse(runCatching { compose.waitUntil(1_000) { reads.get() > 1 } }.isSuccess, "read ${reads.get()} times")
        // The pace is on: the next read comes after five seconds.
        nextRead()
        compose.waitUntil(10_000) { reads.get() == 2 }
    }

    @Test
    fun issue80_nothingIsReadWhileTheAppIsBehindAndItIsReadAtOnceInFront() {
        open()
        compose.waitUntil(10_000) { armed() > 0 }
        front(false)
        assertEquals(0, armed())
        body = list(row("Pioneer One", share = 80))
        advance(120_000)
        assertFalse(runCatching { compose.waitUntil(1_000) { reads.get() > 1 } }.isSuccess)
        // In front again: read at once, the clock not moved.
        front(true)
        compose.waitUntil(10_000) { shows("80%") }
        assertEquals(2, reads.get())
    }

    @Test
    fun issue80_aPageThatWentIsReadNoMore() {
        open()
        compose.waitUntil(10_000) { armed() > 0 }
        showing = false
        compose.waitForIdle()
        assertEquals(0, armed())
        advance(120_000)
        assertFalse(runCatching { compose.waitUntil(1_000) { reads.get() > 1 } }.isSuccess)
    }

    @Test
    fun issue80_anOpenRowMenuAndTheScreenReadersPlaceStayWithTheirRow() {
        val second = row("Second", share = 10)
        val third = row("Third", share = 20)
        body = list(row("First", share = 30), second, third)
        open("First")
        val said = "Second, on its way, 10%"
        val place = nodeOf(said)
        compose.onNodeWithContentDescription("actions for Second", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { shows("let go of Second") }

        // The row before it leaves the list.
        body = list(second, third)
        nextRead()
        compose.waitUntil(10_000) { !shows("First") }
        assertTrue(shows("let go of Second"))
        assertFalse(shows("let go of Third"))
        // The same node: what a screen reader was on, it still is.
        assertEquals(place, nodeOf(said))
    }

    /** A row that opens [open], or nothing, with its buttons [actions]. */
    private fun rowOf(title: String, open: String?, actions: String, status: String = "on its way") =
        """{"title": "$title", ${open?.let { """"open": {"item": "$it"}, """ }.orEmpty()}
            "status": {"state": "information", "text": "$status"}, "actions": [$actions], "progress": {"share": 10}}"""

    private fun button(label: String, id: Int, key: String = "let-go", confirm: String = "") =
        """{"key": "$key", "label": "$label", "with": {"id": $id}${if (confirm.isEmpty()) "" else ""","confirm": "$confirm""""}}"""

    private fun menuOf(title: String) {
        compose.onNodeWithContentDescription("actions for $title", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { shows("let go of $title") }
    }

    private fun press(label: String) = compose.onNode(hasText(label) and hasClickAction()).performClick()

    /** Whether an action was sent, once the app had its turn: its sends run
     *  on the main thread. */
    private fun sent(): Boolean {
        compose.waitForIdle()
        return posted.isNotEmpty()
    }

    private fun readNow(vararg rows: String, gone: String) {
        body = list(*rows)
        nextRead()
        compose.waitUntil(10_000) { !shows(gone) }
    }

    @Test
    fun issue80_theMenuOfARowThatLeftIsNotHandedToOneThatOpensTheSameThing() {
        val bravo = rowOf("Bravo", "demo-x", button("let go of Bravo", 2))
        body = list(rowOf("Alpha", "demo-x", button("let go of Alpha", 1)), bravo)
        open("Alpha")
        menuOf("Alpha")

        readNow(bravo, gone = "Alpha")
        assertFalse(shows("let go of Bravo"))
    }

    @Test
    fun issue80_ofTwoRowsAlikeNeitherKeepsAMenuOnceOneLeft() {
        val first = rowOf("First", "demo-first", button("let go of First", 9))
        val alpha = rowOf("Alpha", "demo-x", button("let go of Alpha", 1))
        val bravo = rowOf("Bravo", "demo-x", button("let go of Bravo", 1))
        body = list(first, alpha, bravo)
        open("First")
        val said = "Bravo, on its way, 10%"
        val place = nodeOf(said)
        menuOf("Bravo")

        // Both still there: the menu stays with its row.
        readNow(alpha, bravo, gone = "First")
        assertTrue(shows("let go of Bravo"))
        // One of them left: the other stays where a screen reader was, its menu closed.
        readNow(bravo, gone = "Alpha")
        assertFalse(shows("let go of Bravo"))
        assertEquals(place, nodeOf(said))
        // Opened again, it is that row's.
        menuOf("Bravo")
    }

    @Test
    fun issue80_aRowWithoutAnOpenKeepsItsMenuWhenItsButtonsChangeAndSendsWhatItShowed() {
        body = list(rowOf("Sintel", null, button("let go of Sintel", 8)))
        open("Sintel")
        val said = "Sintel, on its way, 10%"
        val place = nodeOf(said)
        menuOf("Sintel")

        body = list(
            rowOf("Sintel", null, button("let go now", 9) + "," + button("retry", 9, key = "retry"), status = "failed"),
        )
        nextRead()
        compose.waitUntil(10_000) { told("Sintel, failed") }
        assertEquals(place, nodeOf("Sintel, failed, 10%"))
        // What it showed when it was opened, and that is what goes.
        assertTrue(shows("let go of Sintel"))
        assertFalse(shows("retry"))
        press("let go of Sintel")
        compose.waitUntil(10_000) { sent() }
        assertEquals(listOf("""{"id":8}"""), posted.toList())
    }

    @Test
    fun issue80_theQuestionOfARowThatLeftClosesAndSendsNothing() =
        theQuestionOfAGoneRow(rowOf("Bravo", "demo-bravo", button("let go of Bravo", 2)))

    /** With no row left the list isn't drawn at all. */
    @Test
    fun issue80_theQuestionOfTheLastRowClosesOnceItIsGone() = theQuestionOfAGoneRow()

    private fun asked(vararg rows: String) {
        body = list(*rows)
        open("Alpha")
        menuOf("Alpha")
        press("let go of Alpha")
        compose.waitUntil(10_000) { shows("Let go of Alpha?") }
    }

    private val asking = rowOf("Alpha", "demo-alpha", button("let go of Alpha", 1, confirm = "Let go of Alpha?"))

    private fun theQuestionOfAGoneRow(vararg others: String) {
        asked(asking, *others)

        // The row leaves while its question shows.
        body = list(*others)
        nextRead()
        compose.waitUntil(10_000) { !shows("Let go of Alpha?") }
        assertFalse(runCatching { compose.waitUntil(1_000) { sent() } }.isSuccess)
    }

    @Test
    fun issue80_theQuestionOfAnActionItsRowNoLongerHasClosesAndSendsNothing() {
        asked(asking)

        // The row stays, with another button in that one's place.
        body = list(rowOf("Alpha", "demo-alpha", button("try again", 1, key = "retry"), status = "failed"))
        nextRead()
        compose.waitUntil(10_000) { told("Alpha, failed") }
        assertFalse(shows("Let go of Alpha?"))
        assertFalse(sent())
    }

    @Test
    fun issue80_theQuestionOfARowThatStaysIsKeptAndSendsWhatWasPressed() {
        val bravo = rowOf("Bravo", "demo-bravo", button("let go of Bravo", 2))
        asked(bravo, asking)

        body = list(asking)
        nextRead()
        compose.waitUntil(10_000) { !shows("Bravo") }
        assertTrue(shows("Let go of Alpha?"))
        press("let go of Alpha")
        compose.waitUntil(10_000) { sent() }
        assertEquals(listOf("""{"id":1}"""), posted.toList())
    }

    @Test
    @Config(qualifiers = "w411dp-h600dp")
    fun issue80_thePageStaysScrolledWhereItWas() {
        val rows = (1..20).map { row("Row $it", share = it) }.toTypedArray()
        body = list(*rows)
        open("Row 1")
        compose.onNodeWithContentDescription("actions for Row 12", useUnmergedTree = true).performScrollTo()
        compose.waitForIdle()
        fun scrolled() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val at = scrolled()
        assertTrue(at > 0f)

        body = list(*rows.also { it[11] = row("Row 12", share = 99) })
        nextRead()
        compose.waitUntil(10_000) { shows("99%") }
        assertEquals(at, scrolled())
    }

    @Test
    fun issue80_aScreenReaderIsToldANewStepAndTheEndOnceAndNeverANumber() {
        open()
        body = list(row("Pioneer One", share = 70))
        nextRead()
        compose.waitUntil(10_000) { shows("70%") }
        assertFalse(told("Pioneer One, on its way"))

        body = list(row("Pioneer One", share = 100, status = "being prepared"))
        nextRead()
        compose.waitUntil(10_000) { told("Pioneer One, being prepared") }

        // Ready: the progress ends, and the step is told.
        body = list(row("Pioneer One", status = "ready"))
        nextRead()
        compose.waitUntil(10_000) { told("Pioneer One, ready") }
        // Nothing is on its way any more: no next read.
        assertEquals(0, armed())
    }

    @Test
    @Config(qualifiers = "de-rDE-w411dp-h2400dp")
    fun issue81_aGermanPhoneWritesAProgressInGermanForm() {
        body = list(
            row(
                "Pioneer One",
                progress = """{"share": 62, "done": 1400000000, "total": 2200000000, "speed": 2500000, "failed": 9999, "state": "active"}""",
            ),
        )
        open()
        // A number stays with its percent sign and its unit: a no-break space.
        val nbsp = '\u00A0'
        assertTrue(shows("62$nbsp% · 1,4 of 2,2${nbsp}GB · 2,5${nbsp}MB/s"))
        assertTrue(shows("9.999"))
        assertTrue(says("Pioneer One, on its way, 62$nbsp%, 1,4 of 2,2${nbsp}GB, failed: 9.999"))
    }
}
