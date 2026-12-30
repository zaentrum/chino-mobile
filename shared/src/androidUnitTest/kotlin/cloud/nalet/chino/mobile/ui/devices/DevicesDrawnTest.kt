package cloud.nalet.chino.mobile.ui.devices

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.devices.CAST_ROW
import cloud.nalet.chino.mobile.data.devices.CastHere
import cloud.nalet.chino.mobile.data.devices.PlayState
import cloud.nalet.chino.mobile.data.devices.TV
import cloud.nalet.chino.mobile.data.devices.deviceData
import cloud.nalet.chino.mobile.data.devices.playingData
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.sinceBootMillis
import cloud.nalet.chino.mobile.waitUntilIdle
import cloud.nalet.chino.mobile.whileTheScreensGoOn
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The bar of what the account's other devices play and the list of them (the
 * specification, chino, figures 14.9 to 14.13; change 14.C19), drawn in the
 * whole app against a server stood up in the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DevicesDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val served = ServedApp(RuntimeEnvironment.getApplication() as Application)

    @After
    fun tearDown() {
        served.shutdown(compose)
    }

    private val avatar = hasContentDescription(", user menu", substring = true) and hasClickAction()

    private fun count(matcher: SemanticsMatcher): Int = compose.onAllNodes(matcher).fetchSemanticsNodes().size

    private fun there(text: String) = count(hasText(text)) > 0

    private fun await(text: String) = compose.waitUntil(20_000) { there(text) }

    private fun awaitGone(text: String) = compose.waitUntil(10_000) { !there(text) }

    private fun button(name: String) = compose.onNode(hasContentDescription(name) and hasClickAction())

    private fun open(): AppContainer {
        val c = served.open(compose)
        compose.waitUntil(20_000) { count(avatar) > 0 }
        return c
    }

    private fun menu(entry: String) {
        compose.onNode(avatar).performClick()
        compose.onNode(hasText(entry) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private val barLine = "playing on Living Room TV"

    @Test
    fun theBarSaysWhatTheTvPlaysAndPausesIt() {
        open()
        await(barLine)
        assertTrue(there("Pioneer One — S01E03"))
        button("devices").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        button("pause").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(10_000) { served.asks.isNotEmpty() }
        val ask = served.asks.single()
        assertTrue(ask.startsWith("/api/v1/me/devices/$TV/ask "), ask)
        assertTrue("\"do\":\"pause\"" in ask, ask)
        // A tap on the bar beside its buttons opens nothing for another device
        // (the full controls are 14.C21).
        assertEquals(0, count(hasText(barLine) and hasClickAction()))
        // And says what may be asked of this one.
        val can = "\"can\":[\"play\",\"pause\",\"seek\",\"back\",\"forward\",\"skip\",\"next\",\"previous\",\"audio\",\"subtitles\",\"volume\",\"stop\"]"
        assertTrue(can in served.connects.single(), served.connects.single())
    }

    @Test
    fun theListNamesThisPhoneAndTheOthersAndARowThatPlaysTurnsTheBar() {
        open()
        await(barLine)
        button("devices").performClick()
        await("this phone")
        compose.onNode(hasText("devices") and isHeading()).assertIsDisplayed()
        // This phone first, then the bar's device, then the others by name,
        // each with what it does.
        val tops = listOf("this phone", "Living Room TV", "Laptop", "Tablet")
            .map { compose.onNode(hasText(it)).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        compose.onNode(hasText("Living Room TV") and isSelected()).assertIsDisplayed()
        assertTrue(there("paused"))
        // No row is a button but one that plays another title.
        assertEquals(0, count(hasText("this phone") and hasClickAction()))
        assertEquals(0, count(hasText("Laptop") and hasClickAction()))
        assertEquals(0, count(hasText("Living Room TV") and hasClickAction()))
        // The page under the list is not read out.
        assertEquals(0, count(hasText(barLine)))
        assertEquals(0, count(avatar))
        compose.onNode(hasText("Tablet") and hasClickAction()).performClick()
        await("paused on Tablet")
        assertTrue(!there("this phone"), "the list stayed open")
        button("play").assertIsDisplayed()
    }

    @Test
    fun theListIsLeftByBackAndByATapBesideIt() {
        open()
        await(barLine)
        button("devices").performClick()
        await("this phone")
        back()
        awaitGone("this phone")
        await(barLine)
        button("devices").performClick()
        await("this phone")
        // A tap on the sheet itself leaves it open.
        compose.onNode(hasText("this phone")).performClick()
        compose.waitForIdle()
        assertTrue(there("this phone"))
        button("close").performClick()
        awaitGone("this phone")
    }

    @Test
    fun aPressTheTvDoesNotAnswerIsSaidAboveTheBar() {
        served.askCode = 504
        open()
        await(barLine)
        button("pause").performClick()
        await("Living Room TV doesn't answer.")
        // The bar keeps saying what the TV last reported, and the press is
        // not sent again.
        assertTrue(there(barLine))
        assertEquals(1, served.asks.size)
        button("dismiss").performClick()
        awaitGone("Living Room TV doesn't answer.")
    }

    @Test
    fun aPageOverTheShellHasTheBarAndTheList() {
        open()
        await(barLine)
        menu("account")
        compose.waitUntil(10_000) { count(avatar) == 0 }
        await(barLine)
        button("devices").performClick()
        await("this phone")
        assertEquals(0, count(hasText(barLine)))
        back()
        awaitGone("this phone")
        await(barLine)
        assertEquals(0, count(avatar))
    }

    @Test
    fun zapHasNoBar() {
        open()
        await(barLine)
        button("zap").performClick()
        awaitGone(barLine)
        button("home").performClick()
        await(barLine)
    }

    @Test
    fun putAwayTheAppLetsTheConnectionGoAndTakesItAgain() {
        val c = open()
        await(barLine)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitUntil(10_000) { c.ownDevices.seen.value.devices.isEmpty() }
        assertEquals(1, served.connects.size)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(20_000) { served.connects.size == 2 }
        await(barLine)
    }

    @Test
    fun aTabOpensItsPageWithTheListClosed() {
        open()
        await(barLine)
        button("devices").performClick()
        await("this phone")
        button("movies").performClick()
        awaitGone("this phone")
        await(barLine)
    }

    @Test
    fun aCastOfThisPhoneIsInTheBarAsAnyDevice() {
        val c = open()
        await(barLine)
        val pressed = mutableListOf<Boolean>()
        var controls = 0
        c.pressCast = { pressed += it }
        c.openCastControls = { controls++ }
        val now = sinceBootMillis()
        c.castHere.value = CastHere("Bedroom", "s-cast", "item-cast", "Big Buck Bunny", PlayState.Playing, 60_000, 600_000, now, now)
        await("playing on Bedroom")
        button("pause").performClick()
        assertEquals(listOf(false), pressed)
        assertTrue(served.asks.isEmpty())
        // A tap on the bar beside its buttons opens the cast's full controls.
        compose.onNode(hasText("playing on Bedroom") and hasClickAction()).performClick()
        assertEquals(1, controls)
    }

    @Test
    fun aServerWithoutDevicesSeesTheAppAsItWas() {
        served.features = "{}"
        val c = open()
        compose.waitUntil(10_000) { c.serverReach.features.value != null }
        compose.waitForIdle()
        assertTrue(served.connects.isEmpty())
        assertEquals(0, count(hasContentDescription("devices")))
        menu("settings")
        assertTrue(!there(SHOW_ON_MY_OTHER_DEVICES))
    }

    @Test
    fun theSwitchTakesThePhoneOffTheOthersLists() {
        open()
        await(barLine)
        assertTrue("\"shown\":true" in served.connects.single(), served.connects.single())
        menu("settings")
        await(SHOW_ON_MY_OTHER_DEVICES)
        compose.onNode(hasText(SHOW_ON_MY_OTHER_DEVICES) and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(20_000) { served.connects.size == 2 }
        assertTrue("\"shown\":false" in served.connects.last(), served.connects.last())
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi")
    fun sidewaysALongListScrollsUnderItsHeading() {
        served.devices = HOUSEHOLD + (1..8).map { deviceData("d_more$it", "Screen $it", "tv") }
        open()
        await(barLine)
        button("devices").performClick()
        await("this phone")
        val heading = compose.onNode(hasText("devices") and isHeading())
        val at = heading.fetchSemanticsNode().boundsInRoot
        compose.onNode(hasText("Screen 8")).performScrollTo().assertIsDisplayed()
        assertEquals(at, heading.fetchSemanticsNode().boundsInRoot)
        heading.assertIsDisplayed()
    }

    @Test
    fun atTheLargestTextALongNameLeavesBothButtons() {
        RuntimeEnvironment.setFontScale(2f)
        val name = "The television in the room at the far end of the upper floor"
        served.devices = listOf(deviceData(TV, name, "tv", playing = playingData()))
        open()
        await("playing on $name")
        button("devices").assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        button("pause").assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        button("devices").performClick()
        await("this phone")
        assertTrue(there(name))
        assertTrue(there("playing"))
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun atTheLargestTextOnANarrowPhoneTheListStillNamesTheDevice() {
        RuntimeEnvironment.setFontScale(2f)
        served.devices = listOf(deviceData(TV, "Living Room TV", "tv", connected = false, playing = playingData()))
        open()
        await("no connection to Living Room TV")
        button("devices").performClick()
        await("this phone")
        val name = compose.onNode(hasText("Living Room TV"), useUnmergedTree = true)
        name.assertWidthIsAtLeast(80.dp)
        assertTrue(there("no connection"))
    }

    /** A cast of this phone's to [screen], as the platform says it, begun now. */
    private fun AppContainer.casts(screen: String, startedAtMs: Long = sinceBootMillis()) {
        castHere.value = CastHere(screen, "s-cast", "item-cast", "Big Buck Bunny", PlayState.Playing, 60_000, 600_000, sinceBootMillis(), startedAtMs)
        compose.waitForIdle()
    }

    @Test
    fun aTapBegunOnOneDevicesButtonAsksNoOtherTheBarTurnsTo() {
        val c = open()
        await(barLine)
        val pressed = mutableListOf<Boolean>()
        c.pressCast = { pressed += it }
        button("pause").performTouchInput { down(center) }
        c.casts("Bedroom")
        await("playing on Bedroom")
        button("pause").performTouchInput { up() }
        compose.waitForIdle()
        assertTrue(pressed.isEmpty(), "asked the cast")
        assertTrue(served.asks.isEmpty(), "asked the TV")
    }

    @Test
    fun aTapBegunOnARowOfTheListChoosesNoOtherThatMovesUnderIt() {
        served.devices = listOf(
            deviceData(TV, "Living Room TV", "tv", playing = playingData()),
            deviceData("d_attic", "Attic", "tv", playing = playingData(session = "s-3", startedAt = "2026-11-15T17:00:00Z")),
        )
        val c = open()
        await(barLine)
        // Begun long before the TV did: the bar stays with the TV, and the
        // rows are the TV, Attic, Bedroom.
        c.casts("Bedroom", startedAtMs = -1_000_000_000_000L)
        button("devices").performClick()
        await("this phone")
        await("Bedroom")
        assertEquals(TV, c.deviceBar.state.value.bar?.key)
        fun top(text: String) = compose.onNode(hasText(text)).fetchSemanticsNode().boundsInRoot.top
        val under = compose.onNode(hasText("Bedroom")).fetchSemanticsNode().boundsInRoot.center
        compose.onRoot().performTouchInput { down(under) }
        // The cast begins anew: Bedroom, Attic, the TV - whose row now lies
        // under the finger.
        c.casts("Bedroom", startedAtMs = sinceBootMillis() + 1)
        compose.waitUntil(10_000) { top("Bedroom") < top("Attic") }
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(CAST_ROW, c.deviceBar.state.value.bar?.key)
        assertTrue(there("this phone"), "a row was chosen")
    }

    @Test
    fun theInitialsInPlaceOfAPosterAreNotReadOut() {
        open()
        await(barLine)
        // The server has no poster: the initials stand in its place by now.
        runCatching { compose.waitUntil(3_000) { there("PO") || there("PS") } }
        assertEquals(0, count(hasText("PO")) + count(hasText("PS")))
    }

    @Test
    fun theButtonIsOffWhileItsPressIsOut() {
        // Out until the test lets it be answered, however long the looks take.
        val answer = CountDownLatch(1)
        served.askHeld = answer
        val c = open()
        await(barLine)
        button("pause").assertIsEnabled().performClick()
        // The bar's state is put together off the main thread: the screen has
        // the press once that is done, which a look right after the tap can
        // be ahead of.
        compose.waitUntil(10_000) { c.deviceBar.state.value.pressing }
        button("pause").assertIsNotEnabled()
        compose.waitUntilIdle(10_000) { served.asks.isNotEmpty() }
        button("pause").assertIsNotEnabled()
        answer.countDown()
    }

    @Test
    fun theLineMovesByItselfWhileTheTvPlays() {
        open()
        await(barLine)
        fun line() = compose.onNodeWithTag(DEVICES_LINE_TAG, useUnmergedTree = true).fetchSemanticsNode().size.width
        val before = line()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(5))
        compose.waitUntil(10_000) { line() > before }
    }

    private val ben = Account(
        id = "ben", displayName = "Ben", email = "ben@example.com", accessToken = "access", refreshToken = null,
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0, lockSet = true,
    )

    private fun chooseAnna() {
        compose.waitUntil(20_000) { there("Anna") }
        compose.onNode(hasText("Anna") and hasClickAction()).performClick()
    }

    @Test
    fun beforeWhosWatchingNothingIsSaidOfDevices() {
        val c = served.open(compose, ben)
        compose.waitUntil(20_000) { there("Anna") }
        compose.whileTheScreensGoOn { c.serverReach.check() }
        assertTrue(c.serverReach.features.value?.devices == true)
        c.casts("Bedroom")
        compose.waitUntil(10_000) { c.deviceBar.state.value.bar != null }
        compose.waitForIdle()
        assertEquals(0, count(hasText("playing on Bedroom")))
        assertEquals(0, count(hasContentDescription("devices")))
    }

    @Test
    fun theListDoesNotOutliveTheScreenItWasOpenedOn() {
        // Anna has no code, as kept with the account: the server says nothing
        // of it here, and Anna opens.
        val anna = Account(
            id = "anna", displayName = "Anna", email = "anna@example.com", accessToken = "access", refreshToken = null,
            expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0, lockSet = false,
        )
        served.open(compose, anna, ben)
        chooseAnna()
        await(barLine)
        button("devices").performClick()
        await("this phone")
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(16))
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        chooseAnna()
        compose.waitUntil(20_000) { count(avatar) > 0 || there("this phone") }
        compose.waitForIdle()
        assertTrue(!there("this phone"), "the list is still open")
    }

    @Test
    fun outOfReachTheConnectionIsLetGoAndTakenAgain() {
        val c = open()
        await(barLine)
        served.configCode = 503
        compose.whileTheScreensGoOn { c.serverReach.check() }
        compose.waitUntil(20_000) { served.connects.size == 2 }
    }

    @Test
    fun aTitleThatPlaysOnKeepsTheConnectionWhilePutAway() {
        val c = open()
        await(barLine)
        c.awayClock.playing()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitUntil(10_000) { !c.devicesInFront.value }
        Thread.sleep(1_000)
        assertTrue(c.ownDevices.seen.value.devices.isNotEmpty(), "the connection was let go")
    }
}
