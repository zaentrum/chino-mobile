package cloud.nalet.chino.mobile.ui.profile

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performClick
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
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
import java.time.LocalDate
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A viewing in the watch history can be moved to another day or deleted
 * (change 16.C31, specification chino, sections 16.5.1, 16.8 and 16.9), drawn
 * against a chino-api stood up in the test that keeps the viewings: the calls
 * sent (PATCH with the day and the zone, DELETE with the viewing's id), the
 * row that moves or leaves with the counts following, delete asking first, and
 * a failure that leaves the row as it was. The titles are invented.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class WatchHistoryViewingsDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    private class Viewing(val id: Long, val title: String, var day: LocalDate)

    private val firstOfMonth = LocalDate.now().withDayOfMonth(1)
    private val thisMonth = firstOfMonth.toString().substring(0, 7)

    /** The server's viewings: three, all in this month. */
    private val viewings = CopyOnWriteArrayList(
        listOf(Viewing(11, "Film One", firstOfMonth), Viewing(12, "Film Two", firstOfMonth), Viewing(13, "Film Three", firstOfMonth)),
    )

    /** What the server answers a PATCH and a DELETE with; 204 changes the viewing, any other changes nothing. */
    @Volatile private var patchAnswer = 204
    @Volatile private var deleteAnswer = 204

    /** A 404 for a viewing the server no longer has, as if it was deleted elsewhere. */
    @Volatile private var goneBeforeDelete = false

    /** The viewing ids whose rows come without a `viewing_id`. */
    @Volatile private var withoutId = emptySet<Long>()

    /** A PATCH answers 400 with this error, a 404 when [patchAnswer] is 404. */
    @Volatile private var patchError: String? = null

    private class Sent(val method: String, val path: String, val tz: String?, val body: String)

    private val sent = CopyOnWriteArrayList<Sent>()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun monthOf(v: Viewing) = v.day.toString().substring(0, 7)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                val path = url.encodedPath
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{}}""")
                    path == "/api/v1/me/viewings/months" -> {
                        val months = viewings.groupBy { monthOf(it) }.toSortedMap(reverseOrder())
                        json("""{"months":[${months.entries.joinToString(",") { """{"month":"${it.key}","count":${it.value.size}}""" }}]}""")
                    }
                    path == "/api/v1/me/viewings" -> {
                        val rows = viewings.filter { monthOf(it) == url.queryParameter("month") }
                            .sortedWith(compareByDescending<Viewing> { it.day }.thenByDescending { it.id })
                        json(
                            """{"count":${rows.size},"items":[${rows.joinToString(",") {
                                """{"id":"t${it.id}",${if (it.id in withoutId) "" else """"viewing_id":${it.id},"""}"title":"${it.title}","type":"movie","year":2019,"watched_at":"${it.day}T12:00:00+00:00"}"""
                            }}]}""",
                        )
                    }
                    path.startsWith("/api/v1/me/viewings/") -> {
                        val id = path.substringAfterLast('/').toLong()
                        sent += Sent(request.method.orEmpty(), path, url.queryParameter("tz"), request.body.readUtf8())
                        val v = viewings.firstOrNull { it.id == id }
                        when {
                            request.method == "PATCH" && patchAnswer == 204 && v != null -> {
                                v.day = LocalDate.parse(Regex("\"watched_on\":\"([^\"]+)\"").find(sent.last().body)!!.groupValues[1])
                                MockResponse().setResponseCode(204)
                            }
                            request.method == "PATCH" && patchAnswer == 404 -> {
                                viewings.removeAll { it.id == id }
                                MockResponse().setResponseCode(404)
                            }
                            request.method == "PATCH" -> MockResponse().setResponseCode(patchAnswer)
                                .also { r -> patchError?.let { r.setHeader("Content-Type", "application/json").setBody("""{"error":"$it"}""") } }
                            request.method == "DELETE" && goneBeforeDelete -> {
                                viewings.removeAll { it.id == id }
                                MockResponse().setResponseCode(404)
                            }
                            request.method == "DELETE" && deleteAnswer == 204 -> {
                                viewings.removeAll { it.id == id }
                                MockResponse().setResponseCode(204)
                            }
                            else -> MockResponse().setResponseCode(if (request.method == "DELETE") deleteAnswer else 400)
                        }
                    }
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

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    private fun page() {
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
                    id = "alex", displayName = "Alex Urban", email = "", accessToken = "access", refreshToken = null,
                    expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalSignInLauncher provides NoSignIn) {
                cloud.nalet.chino.mobile.ui.theme.ChinoTheme {
                    Navigator(WatchHistoryScreen()) { CurrentScreen() }
                }
            }
        }
    }

    private fun shown(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String) = compose.waitUntil(30_000) { shown(text) }

    private fun waitUntilGone(text: String) = compose.waitUntil(30_000) { !shown(text) }

    private val heading get() = "${monthName(thisMonth)}"

    private fun waitForCount(n: Int) = waitFor("$heading ($n)")

    /** Opens the menu of the row of [title] (rows list newest first: Film Three, Two, One). */
    private fun openMenu(title: String) {
        waitFor(title)
        val order = listOf("Film Three", "Film Two", "Film One")
        val all = compose.onAllNodes(hasContentDescription(VIEWING_MENU))
        all[order.indexOf(title).coerceAtMost(all.fetchSemanticsNodes().size - 1)].performClick()
        compose.waitForIdle()
    }

    private fun press(label: String) = compose.onNode(hasText(label) and hasClickAction()).performClick()

    private fun calls(method: String) = sent.filter { it.method == method }

    private fun waitForCall(method: String) = compose.waitUntil(30_000) { calls(method).isNotEmpty() }

    @Test
    fun change16C31_changeDayAsksTheDayAndSendsItWithTheZoneAndTheRowMovesToItsNewMonth() {
        page()
        waitForCount(3)
        openMenu("Film Two")
        press(CHANGE_DAY)
        waitFor("When did you watch it?")
        // asked, nothing sent yet
        assertTrue(sent.isEmpty(), "sent before the answer: ${sent.map { it.path }}")
        compose.onNode(hasText("choose a day")).performClick()
        compose.onNode(hasContentDescription("Earlier month")).performClick()
        compose.waitForIdle()
        val expected = LocalDate.now().minusMonths(1).toString()
        compose.onNode(hasContentDescription("Chosen day: $expected")).assertExists()
        press(CHANGE_DAY)
        waitForCall("PATCH")
        val patch = calls("PATCH").single()
        assertEquals("/api/v1/me/viewings/12", patch.path)
        assertEquals(TimeZone.getDefault().id, patch.tz)
        assertEquals("""{"watched_on":"$expected"}""", patch.body)
        // the row leaves this month, whose count follows; the question is closed
        waitForCount(2)
        waitUntilGone("When did you watch it?")
        assertTrue(!shown("Film Two"), "the moved viewing is in a month that is collapsed")
        assertTrue(shown("Film One") && shown("Film Three"))
    }

    @Test
    fun change16C31_todayIsSentAsTodaysDayAndCancelSendsNothing() {
        page()
        waitForCount(3)
        openMenu("Film One")
        press(CHANGE_DAY)
        waitFor("When did you watch it?")
        press("cancel")
        waitUntilGone("When did you watch it?")
        assertTrue(sent.isEmpty())
        openMenu("Film One")
        press(CHANGE_DAY)
        waitFor("When did you watch it?")
        press(CHANGE_DAY)
        waitForCall("PATCH")
        assertEquals("""{"watched_on":"${LocalDate.now()}"}""", calls("PATCH").single().body)
        assertEquals("/api/v1/me/viewings/11", calls("PATCH").single().path)
        waitUntilGone("When did you watch it?")
        waitForCount(3)
    }

    @Test
    fun change16C31_deleteAsksFirstCancelSendsNothingAndDeleteTakesTheRowOffWithItsCount() {
        page()
        waitForCount(3)
        openMenu("Film Two")
        press(DELETE_VIEWING)
        waitFor(DELETE_VIEWING_TITLE)
        assertTrue(shown(DELETE_VIEWING_BODY))
        press("cancel")
        waitUntilGone(DELETE_VIEWING_TITLE)
        assertTrue(sent.isEmpty(), "cancel sent: ${sent.map { it.method + it.path }}")
        assertTrue(shown("Film Two"))
        openMenu("Film Two")
        press(DELETE_VIEWING)
        waitFor(DELETE_VIEWING_TITLE)
        compose.onAllNodes(hasText(DELETE_VIEWING) and hasClickAction()).onFirst().performClick()
        waitForCall("DELETE")
        assertEquals("/api/v1/me/viewings/12", calls("DELETE").single().path)
        waitForCount(2)
        waitUntilGone(DELETE_VIEWING_TITLE)
        assertTrue(!shown("Film Two"))
        assertTrue(shown("Film One") && shown("Film Three"))
    }

    @Test
    fun change16C31_deletingTheLastViewingOfAMonthTakesTheMonthOffThePage() {
        viewings.removeAll { it.id != 11L }
        page()
        waitForCount(1)
        openMenu("Film One")
        press(DELETE_VIEWING)
        waitFor(DELETE_VIEWING_TITLE)
        compose.onAllNodes(hasText(DELETE_VIEWING) and hasClickAction()).onFirst().performClick()
        waitForCall("DELETE")
        // the month has no viewing left: its heading is gone, and so is the history
        waitUntilGone(heading)
        waitFor(NOTHING_WATCHED)
    }

    @Test
    fun change16C31_aChangeThatFailsLeavesTheRowAsItWasAndSaysSo() {
        patchAnswer = 500
        page()
        waitForCount(3)
        openMenu("Film Two")
        press(CHANGE_DAY)
        waitFor("When did you watch it?")
        press(CHANGE_DAY)
        waitFor(COULDNT_CHANGE_DAY)
        waitUntilGone("When did you watch it?")
        assertTrue(shown("Film Two") && shown("$heading (3)"))
        assertEquals(1, calls("PATCH").size)
    }

    @Test
    fun change16C31_aDeleteThatFailsLeavesTheRowAsItWasAndSaysSo() {
        deleteAnswer = 500
        page()
        waitForCount(3)
        openMenu("Film Three")
        press(DELETE_VIEWING)
        waitFor(DELETE_VIEWING_TITLE)
        compose.onAllNodes(hasText(DELETE_VIEWING) and hasClickAction()).onFirst().performClick()
        waitFor(COULDNT_DELETE_VIEWING)
        waitUntilGone(DELETE_VIEWING_TITLE)
        assertTrue(shown("Film Three") && shown("$heading (3)"))
    }

    @Test
    fun change16C31_aViewingTheServerNoLongerHasIsGoneAndThePageReadsAgain() {
        goneBeforeDelete = true
        page()
        waitForCount(3)
        openMenu("Film Three")
        press(DELETE_VIEWING)
        waitFor(DELETE_VIEWING_TITLE)
        compose.onAllNodes(hasText(DELETE_VIEWING) and hasClickAction()).onFirst().performClick()
        waitForCount(2)
        assertTrue(!shown("Film Three") && !shown(COULDNT_DELETE_VIEWING))
    }

    @Test
    fun change16C31_aDayChinoApiRefusesAsLaterThanTodayIsSaidInTheQuestionWhichStays() {
        patchAnswer = 400
        patchError = "watched_on_in_future"
        page()
        waitForCount(3)
        openMenu("Film Two")
        press(CHANGE_DAY)
        waitFor("When did you watch it?")
        press(CHANGE_DAY)
        waitFor("A day can't be later than today.")
        assertTrue(shown("When did you watch it?") && !shown(COULDNT_CHANGE_DAY))
        assertTrue(shown("Film Two"))
    }

    @Test
    fun change16C31_aChangeOfAViewingTheServerNoLongerHasReadsTheHistoryAgainWithoutAFailureLine() {
        patchAnswer = 404
        page()
        waitForCount(3)
        openMenu("Film Two")
        press(CHANGE_DAY)
        waitFor("When did you watch it?")
        press(CHANGE_DAY)
        waitForCount(2)
        waitUntilGone("When did you watch it?")
        assertTrue(!shown("Film Two") && !shown(COULDNT_CHANGE_DAY))
    }

    @Test
    fun change16C31_aRowWithoutAViewingIdHasNoMenu() {
        withoutId = setOf(12L)
        page()
        waitForCount(3)
        waitFor("Film Two")
        assertEquals(2, compose.onAllNodes(hasContentDescription(VIEWING_MENU)).fetchSemanticsNodes().size)
    }

    @Test
    fun change16C31_aMonthReadPastTwoHundredRowsIsReadAgainInFullAfterAChange() {
        viewings.addAll((100L..299L).map { Viewing(it, "Extra $it", firstOfMonth) })
        page()
        waitForCount(203)
        val list = androidx.compose.ui.test.hasScrollToIndexAction() and
            androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)
        // scroll on until the last row (past 200) is read
        var tries = 0
        while (!shown("Film One") && tries++ < 12) {
            runCatching { compose.onNode(list).performScrollToKey("more:$thisMonth") }
            compose.waitForIdle()
            runCatching { compose.waitUntil(5_000) { shown("Film One") } }
        }
        compose.onNode(list).performScrollToKey("$thisMonth:0")
        compose.waitForIdle()
        compose.onAllNodes(hasContentDescription(VIEWING_MENU)).onFirst().performClick()
        press(DELETE_VIEWING)
        waitFor(DELETE_VIEWING_TITLE)
        compose.onAllNodes(hasText(DELETE_VIEWING) and hasClickAction()).onFirst().performClick()
        waitUntilGone(DELETE_VIEWING_TITLE)
        compose.waitUntil(30_000) { calls("DELETE").isNotEmpty() }
        compose.waitUntil(30_000) { runCatching { compose.onNode(list).performScrollToKey("month:$thisMonth") }.isSuccess && shown("${heading} (202)") }
        // all 202 rows were read again, not the first 200
        compose.onNode(list).performScrollToKey("$thisMonth:201")
        waitFor("Film One")
    }
}
