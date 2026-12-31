package cloud.nalet.chino.mobile.ui.devices

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.devices.LAPTOP
import cloud.nalet.chino.mobile.data.devices.TABLET
import cloud.nalet.chino.mobile.data.devices.TV
import cloud.nalet.chino.mobile.data.devices.deviceData
import cloud.nalet.chino.mobile.data.devices.playingData
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.waitUntilIdle
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val STARTS = """["play","pause","stop","start"]"""

/** A server that moves titles, as its `features` say it. */
internal const val MOVES = """{"devices":true,"device_moves":true}"""

/** The TV that plays an episode, a tablet that is paused with another title
 *  and a laptop that plays nothing; each can start a title. */
internal fun movers(tv: String = playingData(), tablet: String = PAUSED_FILM) = listOf(
    deviceData(TV, "Living Room TV", "tv", can = STARTS, playing = tv),
    deviceData(TABLET, "Tablet", "tablet", can = STARTS, playing = tablet),
    deviceData(LAPTOP, "Laptop", "computer", can = STARTS),
)

private val PAUSED_FILM =
    playingData(session = "s-2", itemId = "item-2", title = "Sintel", code = null, state = "paused", startedAt = "2026-11-15T17:00:00Z")

/** One film and one show in the library, with their pages. */
internal fun filmRoutes(path: String): MockResponse? {
    fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    val film = """{"id":"film","title":"Lantern Field","type":"movie","duration_ms":5400000}"""
    return when (path.substringBefore('?')) {
        "/api/v1/me/stream-token" -> json("""{"stream_token":"t"}""")
        "/api/v1/items" -> json("""{"items":[$film,{"id":"show","title":"Demo Show","type":"series"}],"total":2}""")
        "/api/v1/items/show" -> json("""{"id":"show","title":"Demo Show","type":"series"}""")
        "/api/v1/series/show/episodes" -> json(
            """{"seasons":[{"season":1,"episodes":[{"id":"ep1","title":"First Episode","season_number":1,"episode_number":1,"duration_ms":2460000}]}]}""",
        )
        "/api/v1/items/film" -> json(film)
        "/api/v1/items/film/progress" -> json("""{"position_sec":600}""")
        "/api/v1/items/film/play/info" -> json("""{"mode":"packaged","duration_ms":5400000,"audio_tracks":[{"rendition":"a0","language":"eng"}]}""")
        "/api/v1/items/film/subtitles" -> json("""{"subtitles":[]}""")
        else -> null
    }
}

/**
 * Moving a title from the list, the chosen device in the bar, and a title's
 * page that starts on it (the specification, chino, figures 14.12 to 14.14;
 * change 14.C25), drawn in the whole app against a server stood up in the
 * test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MovesDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val paths = CopyOnWriteArrayList<String>()
    private val answer = CountDownLatch(1)

    private val served = ServedApp(RuntimeEnvironment.getApplication() as Application).apply {
        features = MOVES
        devices = movers()
        askHeld = answer
        more = { path ->
            paths += path
            filmRoutes(path)
        }
    }

    @After
    fun tearDown() {
        answer.countDown()
        served.shutdown(compose)
    }

    private val avatar = hasContentDescription(", user menu", substring = true) and hasClickAction()

    private fun count(matcher: SemanticsMatcher): Int = compose.onAllNodes(matcher).fetchSemanticsNodes().size

    private fun there(text: String) = count(hasText(text)) > 0

    private fun await(text: String) = compose.waitUntil(20_000) { there(text) }

    private fun button(name: String) = compose.onNode(hasContentDescription(name) and hasClickAction())

    private fun row(name: String) = hasText(name) and hasClickAction()

    private fun open(): AppContainer {
        val c = served.open(compose)
        compose.waitUntil(20_000) { count(avatar) > 0 }
        return c
    }

    private fun loaders(): Int =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun list() {
        button("devices").performClick()
        compose.waitUntil(20_000) { there("this phone") || there("this tablet") }
    }

    private fun refuses(reason: String) {
        served.askCode = 409
        served.askBody = """{"error":"device_refused","reason":"$reason"}"""
    }

    @Test
    fun aRowIsAButtonWhereChoosingItDoesSomething() {
        served.devices = movers() + deviceData("d_old", "Old player", "tv", can = """["play","pause"]""")
        open()
        await("playing on Living Room TV")
        list()
        // The title comes here, goes to the laptop, or the bar turns.
        for (name in listOf("this phone", "Laptop", "Tablet")) assertEquals(1, count(row(name)), name)
        // It plays there already; one that can start nothing.
        for (name in listOf("Living Room TV", "Old player")) assertEquals(0, count(row(name)), name)
        compose.onNode(row("Laptop")).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun aMoveIsSaidInTheBarUntilItsAnswerAndWhyItFailedOverIt() {
        refuses("cannot_play")
        open()
        await("playing on Living Room TV")
        list()
        compose.onNode(row("Laptop")).performClick()
        await("loading on Laptop")
        assertTrue(!there("this phone"))
        assertTrue(there("Pioneer One — S01E03"))
        button("pause").assertIsNotEnabled()
        compose.waitUntilIdle(10_000) { served.asks.isNotEmpty() }
        val ask = served.asks.single()
        assertTrue(LAPTOP in ask && "\"do\":\"start\"" in ask && "\"session\":\"s-1\"" in ask, ask)

        answer.countDown()
        await("Laptop can't play this title.")
        await("playing on Living Room TV")
        button("dismiss").performClick()
        compose.waitUntil(10_000) { !there("Laptop can't play this title.") }
    }

    @Test
    fun aTitleThisPhoneCantHaveIsSaidOfThisPhone() {
        open()
        await("playing on Living Room TV")
        list()
        compose.onNode(row("this phone")).performClick()
        // The server has no such title for the account.
        await("This phone can't play this title.")
        assertTrue(there("playing on Living Room TV"))
        assertEquals(0, paths.count { it.startsWith("/api/v1/play/sessions") })
    }

    @Test
    fun theChosenDeviceIsReadyInTheBarWithNothingToPress() {
        served.devices = movers(tv = "null", tablet = "null")
        val c = open()
        compose.waitUntilIdle(20_000) { c.deviceBar.state.value.rows.size == 3 }
        assertEquals(0, count(hasContentDescription("devices")))
        c.chooses(LAPTOP)
        await("ready on Laptop")
        assertEquals(0, count(hasContentDescription("play") and hasClickAction()))
        assertEquals(0, count(hasContentDescription("pause")))
        assertEquals(0, count(row("ready on Laptop")))
        list()
        assertEquals(0, count(row("Laptop")))
        compose.onNode(row("this phone")).performClick()
        compose.waitUntil(10_000) { !there("ready on Laptop") && !there("this phone") }
    }

    private fun AppContainer.chooses(key: String) {
        compose.runOnUiThread { deviceBar.choose(key) }
        compose.waitForIdle()
    }

    /** Nothing plays, the laptop is chosen, and the page of [title] is open. */
    private fun page(title: String): AppContainer {
        served.devices = movers(tv = "null", tablet = "null")
        refuses("too_many_streams")
        val c = open()
        compose.waitUntilIdle(20_000) { c.deviceBar.state.value.rows.size == 3 }
        c.chooses(LAPTOP)
        button("movies").performClick()
        await(title)
        compose.onNode(row(title)).performScrollTo().performClick()
        return c
    }

    @Test
    fun anEpisodesRowStartsItOnTheChosenDevice() {
        page("Demo Show")
        await("Season 1")
        compose.onNode(hasText("Season 1")).performScrollTo().performClick()
        await("First Episode")
        compose.onNode(row("First Episode")).performScrollTo().performClick()
        compose.waitUntilIdle(20_000) { served.asks.isNotEmpty() }
        assertTrue("\"itemId\":\"ep1\"" in served.asks.single(), served.asks.single())
        // The bar says it as the other devices' titles.
        await("Demo Show — S01E01")
        await("loading on Laptop")
        assertEquals(0, paths.count { it.startsWith("/api/v1/play/sessions") })
    }

    @Test
    fun aTitlesPageStartsItOnTheChosenDeviceAndStays() {
        val c = page("Lantern Field")
        compose.waitUntil(20_000) { there("start over") }
        compose.onNode(row("start over")).performScrollTo().performClick()
        compose.waitUntilIdle(20_000) { served.asks.isNotEmpty() }
        val ask = served.asks.single()
        assertTrue(LAPTOP in ask && "\"itemId\":\"film\"" in ask && "\"positionSec\":0" in ask, ask)
        await("loading on Laptop")
        assertEquals("start over", c.deviceBar.waiting.value?.button)
        assertEquals(1, loaders(), "the pressed button waits")
        // Another title's page doesn't.
        back()
        await("Demo Show")
        compose.onNode(row("Demo Show")).performScrollTo().performClick()
        await("Season 1")
        assertEquals(0, loaders())
        back()
        compose.onNode(row("Lantern Field")).performScrollTo().performClick()
        await("start over")
        assertEquals(1, loaders())

        answer.countDown()
        await("This account already plays on as many devices as it may.")
        await("ready on Laptop")
        assertTrue(there("start over"))
        compose.waitUntilIdle(10_000) { loaders() == 0 }
        assertEquals(0, paths.count { it.startsWith("/api/v1/play/sessions") })
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun atTheLargestTextOnANarrowPhoneANameWrapsAndItsStateStandsUnderIt() {
        RuntimeEnvironment.setFontScale(2f)
        served.devices = listOf(deviceData(TV, "Living Room Television", "tv", playing = playingData()), deviceData(LAPTOP, "Laptop", "computer", can = STARTS))
        open()
        await("playing on Living Room Television")
        list()
        fun bounds(text: String, nth: Int = 0) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes()[nth].boundsInRoot
        val name = bounds("Living Room Television")
        val state = bounds("playing")
        assertTrue(state.top >= name.bottom, "$state beside $name")
        assertEquals(name.left, state.left)
        // Two lines of a name, not one with four letters.
        assertTrue(name.height > 1.5f * bounds("Laptop").height)
        // The title under it is read to its end, too: the row's, not the bar's.
        val title = compose.onAllNodes(hasText("Pioneer One — S01E03"), useUnmergedTree = true).fetchSemanticsNodes()
            .single { it.boundsInRoot.left == name.left && it.boundsInRoot.top >= name.bottom }
        val lines = mutableListOf<TextLayoutResult>()
        title.config[SemanticsActions.GetTextLayoutResult].action!!(lines)
        assertEquals(2, lines.single().lineCount)
        assertTrue(!lines.single().hasVisualOverflow)
    }

    @Test
    fun rightToLeftTheStateStandsAtTheLeft() {
        served.rightToLeft = true
        open()
        await("playing on Living Room TV")
        list()
        fun left(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot.left
        assertTrue(left("playing") < left("Living Room TV"))
        assertEquals(1, count(row("Laptop")))
    }
}
