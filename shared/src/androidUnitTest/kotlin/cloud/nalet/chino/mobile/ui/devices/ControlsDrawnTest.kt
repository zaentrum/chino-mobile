package cloud.nalet.chino.mobile.ui.devices

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.devices.TABLET
import cloud.nalet.chino.mobile.data.devices.TV
import cloud.nalet.chino.mobile.data.devices.deviceData
import cloud.nalet.chino.mobile.data.devices.playingData
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val EVERYTHING =
    """["play","pause","seek","back","forward","skip","next","previous","audio","subtitles","volume","stop"]"""

/** A series of two episodes, the second of which plays, with two audio tracks
 *  and one subtitle. */
internal fun episodeRoutes(path: String): MockResponse? {
    fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    val plain = path.substringBefore('?')
    return when {
        plain.endsWith("/items/item-1") -> json("""{"id":"item-1","title":"Alone in the Night","type":"episode","parent_id":"series-1"}""")
        plain.endsWith("/series/series-1/episodes") -> json(
            """{"seasons":[{"season":1,"episodes":[""" +
                """{"id":"item-0","title":"Before","season_number":1,"episode_number":2},""" +
                """{"id":"item-1","title":"Alone in the Night","season_number":1,"episode_number":3}]}]}""",
        )
        plain.endsWith("/items/item-1/play/info") -> json(
            """{"mode":"packaged","audio_tracks":[{"rendition":"a0","language":"eng"},{"rendition":"a1","language":"deu"}]}""",
        )
        plain.endsWith("/items/item-1/subtitles") -> json("""{"subtitles":[{"id":"sub-1","lang":"eng","url":"/x.vtt"}]}""")
        plain.endsWith("/items/item-1/segments") -> json("""{"segments":[{"kind":"intro","start_ms":60000,"end_ms":150000}]}""")
        else -> null
    }
}

/** The TV of the household, which can do everything, and the tablet. */
internal fun household(
    tv: String = playingData(),
    can: String = EVERYTHING,
    connected: Boolean = true,
) = listOf(
    deviceData(TV, "Living Room TV", "tv", connected = connected, can = can, playing = tv),
    deviceData(
        TABLET, "Tablet", "tablet", can = can,
        playing = playingData(session = "s-2", itemId = "item-2", title = "Sintel", code = null, state = "paused", startedAt = "2026-11-15T17:00:00Z"),
    ),
)

/**
 * The full controls of another device (the specification, chino, figures
 * 14.15, 14.16 and 14.22; change 14.C21), drawn in the whole app against a
 * server stood up in the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ControlsDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val served = ServedApp(RuntimeEnvironment.getApplication() as Application).apply {
        devices = household()
        more = ::episodeRoutes
    }

    @After
    fun tearDown() {
        served.shutdown(compose)
    }

    private val barLine = "playing on Living Room TV"

    private val avatar = hasContentDescription(", user menu", substring = true) and hasClickAction()

    private fun count(matcher: SemanticsMatcher): Int = compose.onAllNodes(matcher).fetchSemanticsNodes().size

    private fun there(text: String) = count(hasText(text)) > 0

    private fun await(text: String) = compose.waitUntil(20_000) { there(text) }

    private fun named(name: String) = hasContentDescription(name) and hasClickAction()

    private fun button(name: String) = compose.onNode(named(name))

    private fun has(name: String) = count(named(name)) > 0

    private val open: Boolean get() = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(CONTROLS_TAG)).fetchSemanticsNodes().isNotEmpty()

    private fun start(): AppContainer {
        val c = served.open(compose)
        compose.waitUntil(20_000) { count(avatar) > 0 }
        await(barLine)
        return c
    }

    /** The app with the TV's controls open and its title read. */
    private fun controls(): AppContainer {
        val c = start()
        compose.onNode(hasText(barLine) and hasClickAction()).performClick()
        compose.waitUntil(10_000) { open }
        compose.waitUntil(20_000) { has("audio and subtitles") }
        compose.waitForIdle()
        return c
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun asked(what: String) = served.asks.any { "\"do\":\"$what\"" in it }

    private fun awaitAsk(what: String) = compose.waitUntil(10_000) { asked(what) }

    @Test
    fun aTapOnTheBarOpensThemOverThePageWithEveryPart() {
        controls()
        compose.onNode(hasText("Pioneer One") and isHeading()).assertIsDisplayed()
        assertTrue(there("S01E03 · Alone in the Night"))
        assertTrue(there(barLine))
        assertTrue(there("41:23"), "the length")
        for (name in listOf("close", "devices", "previous episode", "back 10 seconds", "pause", "forward 10 seconds", "audio and subtitles", "volume", "stop")) {
            button(name).assertIsDisplayed().assertIsEnabled().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        // The last episode has none after it.
        assertTrue(!has("next episode"))
        // The page under them is not read out.
        assertEquals(0, count(avatar))
        // The volume's button says where the level stands.
        assertEquals(1, count(named("volume") and hasStateDescription("80%")))
    }

    private fun hasStateDescription(text: String) = SemanticsMatcher("state says $text") { node ->
        node.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.StateDescription) { "" }.contains(text)
    }

    @Test
    fun theArrowBackAndASwipeFromTheStartingEdgeCloseThem() {
        val c = controls()
        button("close").performClick()
        compose.waitUntil(10_000) { !open }
        compose.waitUntil(10_000) { count(avatar) > 0 }

        compose.onNode(hasText(barLine) and hasClickAction()).performClick()
        compose.waitUntil(10_000) { open }
        back()
        compose.waitUntil(10_000) { !open }

        compose.onNode(hasText(barLine) and hasClickAction()).performClick()
        compose.waitUntil(10_000) { open }
        // A swipe from the middle is no way back.
        compose.onNodeWithTag(CONTROLS_TAG).performTouchInput {
            down(Offset(width * 0.3f, height * 0.2f))
            moveTo(Offset(width * 0.9f, height * 0.2f))
            up()
        }
        compose.waitForIdle()
        assertTrue(open)
        compose.onNodeWithTag(CONTROLS_TAG).performTouchInput {
            down(Offset(4f, height * 0.2f))
            moveTo(Offset(width * 0.7f, height * 0.2f))
            up()
        }
        compose.waitUntil(10_000) { !open }
        assertTrue(c.deviceBar.controls.value == null)
    }

    /** Each press once the one before is over. Its answer reaches the app on
     *  the main thread, which the wait gives its turn: without it what is
     *  pressed next stays behind an ask that never ends. */
    @Test
    fun eachButtonAsksItsOwnThing() {
        val c = controls()
        fun press(name: String, asks: String) {
            button(name).performScrollTo().performClick()
            compose.waitUntilIdle(20_000) { served.asks.any { asks in it } && c.deviceBar.controls.value?.pending == null }
        }
        press("back 10 seconds", "\"do\":\"back\"")
        assertEquals(1, served.asks.size)
        press("forward 10 seconds", "\"do\":\"forward\"")
        press("volume", "\"muted\":true")
        press("previous episode", "\"do\":\"previous\"")
        press("stop", "\"do\":\"stop\"")
        press("pause", "\"do\":\"pause\"")
        assertTrue(served.asks.all { it.startsWith("/api/v1/me/devices/$TV/ask ") }, served.asks.toString())
    }

    /** The level as it is drawn and touched: filled from its left end to the
     *  TV's 80 %, and a finger asks for what lies under it. */
    private fun theLevelRunsFromLeftToRight() {
        val c = controls()
        val level = compose.onNodeWithTag(LEVEL_TAG).fetchSemanticsNode().boundsInWindow
        val root = compose.activity.window.decorView
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(Canvas(picture)) }
        fun drawnAt(share: Float) = picture.getPixel((level.left + level.width * share).toInt(), level.center.y.toInt())
        for (share in listOf(0.05f, 0.5f, 0.75f)) {
            assertEquals(ChinoCloudBlue.toArgb(), drawnAt(share), "filled at $share")
        }
        assertEquals(ChinoBorder2.toArgb(), drawnAt(0.95f), "empty at its right end")

        compose.onNodeWithTag(LEVEL_TAG).performTouchInput {
            down(Offset(width * 0.25f, centerY))
            up()
        }
        compose.waitUntilIdle(20_000) { asked("volume") && c.deviceBar.controls.value?.pending == null }
        val to = Regex("\"level\":(\\d+)").find(served.asks.single())!!.groupValues[1].toInt()
        assertTrue(to in 23..27, "$to")
    }

    @Test
    fun theVolumeRunsFromLeftToRightAsItIsDrawnAndTouched() {
        theLevelRunsFromLeftToRight()
    }

    @Test
    fun inALayoutFromRightToLeftTheVolumeStillRunsFromLeftToRight() {
        served.rightToLeft = true
        theLevelRunsFromLeftToRight()
    }

    private fun seekBar() = compose.onNodeWithTag(SEEK_TAG)

    @Test
    fun aDragAlongTheSeekBarAsksOnceWhereItEnds() {
        controls()
        seekBar().performTouchInput {
            down(Offset(width * 0.2f, centerY))
            moveTo(Offset(width * 0.5f, centerY))
            moveTo(Offset(width * 0.75f, centerY))
        }
        compose.waitForIdle()
        assertTrue(served.asks.isEmpty(), "asked before the finger lifted")
        seekBar().performTouchInput { up() }
        awaitAsk("seek")
        val to = Regex("\"positionSec\":(\\d+)").find(served.asks.single())!!.groupValues[1].toInt()
        assertTrue(to in 1780..1950, "$to")
    }

    @Test
    fun aFingerThatGoesDownThePageFromTheSeekBarAsksNothing() {
        controls()
        seekBar().performTouchInput {
            down(Offset(width * 0.2f, centerY))
            moveBy(Offset(2f, 120f))
            moveBy(Offset(60f, 40f))
            up()
        }
        compose.waitForIdle()
        Thread.sleep(300)
        assertTrue(served.asks.isEmpty(), served.asks.toString())
    }

    @Test
    fun turnedWithADragInHandTheyStayOpenAndAskNothing() {
        val c = controls()
        seekBar().performTouchInput {
            down(Offset(width * 0.2f, centerY))
            moveTo(Offset(width * 0.6f, centerY))
        }
        compose.waitForIdle()
        served.turned = true
        compose.waitForIdle()
        assertTrue(open)
        assertTrue(c.deviceBar.controls.value?.key == TV)
        compose.onNode(hasText("Pioneer One") and isHeading()).assertExists()
        assertTrue(served.asks.isEmpty(), served.asks.toString())
        served.turned = false
        compose.waitForIdle()
        assertTrue(open)
        assertTrue(served.asks.isEmpty(), served.asks.toString())
    }

    @Test
    fun whereTheTvDoesNotAnswerItIsSaidUnderThePageOverNoButton() {
        served.askCode = 504
        controls()
        button("stop").performClick()
        await("Living Room TV doesn't answer.")
        val banner = compose.onNode(hasText("Living Room TV doesn't answer.")).fetchSemanticsNode().boundsInRoot
        for (name in listOf("back 10 seconds", "pause", "forward 10 seconds", "audio and subtitles", "volume", "stop")) {
            val at = button(name).fetchSemanticsNode().boundsInRoot
            assertTrue(at.bottom <= banner.top, "$name lies under the banner: $at, $banner")
        }
        button("dismiss").performClick()
        compose.waitUntil(10_000) { !there("Living Room TV doesn't answer.") }
    }

    @Test
    fun theListLiesOverThemAndARowTurnsThem() {
        val c = controls()
        button("devices").performClick()
        await("this phone")
        back()
        compose.waitUntil(10_000) { !there("this phone") }
        assertTrue(open)

        button("devices").performClick()
        await("this phone")
        compose.onNode(hasText("Tablet") and hasClickAction()).performClick()
        await("paused on Tablet")
        assertTrue(!there("this phone"), "the list stayed open")
        assertTrue(open)
        assertEquals(TABLET, c.deviceBar.controls.value?.key)
        button("play").assertIsDisplayed()
    }

    @Test
    fun thePanelListsTheTracksAndARowAsksForIt() {
        controls()
        button("audio and subtitles").performClick()
        compose.waitUntil(10_000) { there("audio") && there("subtitles") }
        assertTrue(there("off"))
        back()
        compose.waitUntil(10_000) { !there("off") }
        assertTrue(open, "back closed the controls, not the panel alone")
        button("audio and subtitles").performClick()
        compose.waitUntil(10_000) { there("off") }
        // The second audio track.
        compose.onAllNodes(isSelectable())[1].performClick()
        awaitAsk("audio")
        assertTrue("\"track\":\"a1\"" in served.asks.single(), served.asks.single())
        compose.waitUntil(10_000) { !there("off") }
    }

    @Test
    fun withoutItsConnectionOnlyCloseAndDevicesAreOn() {
        served.devices = household(connected = false)
        served.open(compose)
        val line = "no connection to Living Room TV"
        await(line)
        compose.onNode(hasText(line) and hasClickAction()).performClick()
        compose.waitUntil(20_000) { open && has("audio and subtitles") }
        assertTrue(there(line))
        button("close").assertIsEnabled()
        button("devices").assertIsEnabled()
        for (name in listOf("back 10 seconds", "pause", "forward 10 seconds", "audio and subtitles", "volume", "stop")) {
            button(name).assertIsNotEnabled()
        }
    }

    @Test
    fun putAwayAndBackTheyCloseWhereTheTvPlaysNoMore() {
        controls()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
        served.devices = listOf(deviceData(TV, "Living Room TV", "tv"))
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(20_000) { !open }
        assertTrue(!there("Pioneer One"), "an old title is drawn")
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi")
    fun heldSidewaysTheArtworkStandsBesideTheControls() {
        controls()
        val art = compose.onNodeWithTag(ARTWORK_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val play = button("pause").fetchSemanticsNode().boundsInRoot
        assertTrue(art.right < button("back 10 seconds").fetchSemanticsNode().boundsInRoot.left, "$art beside $play")
        for (name in listOf("close", "pause", "stop", "volume")) button(name).assertIsDisplayed()
    }

    @Test
    fun atTheLargestTextThePageScrollsAndPauseIsReached() {
        RuntimeEnvironment.setFontScale(2f)
        controls()
        button("pause").performScrollTo().assertIsDisplayed().performClick()
        awaitAsk("pause")
        button("stop").performScrollTo().assertIsDisplayed()
        button("close").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp-xhdpi")
    fun onASmallLowScreenPauseIsReachedAndNothingIsCutAtTheSides() {
        RuntimeEnvironment.setFontScale(2f)
        controls()
        for (name in listOf("previous episode", "back 10 seconds", "pause", "forward 10 seconds", "audio and subtitles", "volume", "stop")) {
            button(name).performScrollTo()
            val at = button(name).fetchSemanticsNode().boundsInRoot
            assertTrue(at.left >= 0f && at.right <= 320 * 2f, "$name: $at")
            button(name).assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        }
    }

    @Test
    fun whatTheTvCannotDoIsNotThere() {
        served.devices = household(can = """["pause"]""")
        start()
        compose.onNode(hasText(barLine) and hasClickAction()).performClick()
        compose.waitUntil(10_000) { open }
        button("pause").assertIsEnabled()
        for (name in listOf("back 10 seconds", "forward 10 seconds", "audio and subtitles", "volume", "stop", "previous episode", "next episode")) {
            assertTrue(!has(name), name)
        }
    }
}
