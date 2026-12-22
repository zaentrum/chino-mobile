package cloud.nalet.chino.mobile.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.App
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.data.auth.RenewalPauses
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInNotAnswered
import cloud.nalet.chino.mobile.data.auth.SignInResult
import cloud.nalet.chino.mobile.data.addons.ContentAction
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.ui.addons.AddonActionMenu
import cloud.nalet.chino.mobile.ui.addons.AddonFailed
import cloud.nalet.chino.mobile.ui.addons.actionsFor
import cloud.nalet.chino.mobile.ui.auth.WhosWatchingServer
import cloud.nalet.chino.mobile.ui.components.CardMenu
import cloud.nalet.chino.mobile.ui.components.CouldntLoad
import cloud.nalet.chino.mobile.ui.components.ErrorBanner
import cloud.nalet.chino.mobile.ui.components.QuestionDialog
import cloud.nalet.chino.mobile.ui.components.personPresses
import cloud.nalet.chino.mobile.ui.profile.HistoryRow
import cloud.nalet.chino.mobile.ui.profile.VIEWING_MENU
import cloud.nalet.chino.mobile.ui.shell.AvatarMenu
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TestTimeSource

/**
 * A person's press never waits out a pause between sign-in renewals (issue
 * 92): a tap anywhere in the app, or on a question over it, and "try again"
 * also as a screen reader presses it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class PressAsksAtOnceDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    @get:Rule
    val graphs = AppGraphs()

    /** Pauses of a clock that stands: only a press ends one. */
    private val pauses = RenewalPauses(TestTimeSource())

    private fun pause() {
        runBlocking { runCatching { pauses.renewal<Unit> { throw SignInNotAnswered("none") } } }
        assertFalse(sendsNow(), "no pause runs")
    }

    /** Whether a renewal would be sent now; one that is ends the pause. */
    private fun sendsNow(): Boolean {
        var sent = false
        runBlocking { runCatching { pauses.renewal { sent = true } } }
        return sent
    }

    /** As a screen reader presses: the control's action, no touch. */
    private fun read(text: String) =
        compose.onNode(hasText(text) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun issue92_tryAgainSaysItsPressAlsoWithoutATouch() {
        var tried = 0
        var shown by mutableStateOf(0)
        compose.setContent {
            when (shown) {
                0 -> CouldntLoad(title = "couldn't load", sentence = null, action = "try again", onAction = { tried++ })
                1 -> ErrorBanner(text = "can't reach the server", action = "try again", onAction = { tried++ })
                else -> AddonFailed(reason = "can't reach the server", onRetry = { tried++ })
            }
        }
        for (screen in 0..2) {
            shown = screen
            compose.waitForIdle()
            pause()
            read("try again")
            compose.waitForIdle()
            assertEquals(screen + 1, tried)
            assertTrue(sendsNow(), "screen $screen")
        }
    }

    @Test
    fun issue92_aTapIsAPressAndTheControlStillHasIt_aScrollIsNone() {
        var tapped = 0
        compose.setContent {
            Column(Modifier.fillMaxSize().personPresses()) {
                Box(Modifier.testTag("title").size(80.dp).clickable { tapped++ })
                Box(Modifier.testTag("scrolls").fillMaxSize().verticalScroll(rememberScrollState())) {
                    Box(Modifier.size(2000.dp))
                }
            }
        }
        pause()
        compose.onNodeWithTag("scrolls").performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertFalse(sendsNow(), "a scroll counted as a press")
        compose.onNodeWithTag("title").performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(1, tapped)
        assertTrue(sendsNow())
    }

    @Test
    fun issue92_aTapOnAQuestionIsAPress() {
        var done = 0
        compose.setContent {
            QuestionDialog(title = "remove it?", action = "remove", onAction = { done++ }, onDismiss = {}) {}
        }
        compose.waitForIdle()
        pause()
        compose.onNodeWithText("remove").performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(1, done)
        assertTrue(sendsNow())
    }

    @Test
    fun issue92_aTapInAMenuIsAPress() {
        var done = 0
        var shown by mutableStateOf(0)
        compose.setContent {
            when (shown) {
                0 -> CardMenu(expanded = true, onDismiss = {}, watched = false, onPlay = { done++ })
                1 -> AvatarMenu("Alex", "alex@example.com", emptyList(), onAccount = { done++ }, onSettings = {}, onPage = {}, onSignOut = {})
                2 -> AddonActionMenu("Harbour Lights", listOf(ContentAction("ask", "ask again", emptyMap(), false, "")), { _, _, _ -> done++ }, busy = false)
                else -> HistoryRow(
                    item = Item(id = "f1", title = "Harbour Lights", kind = "movie"),
                    seriesTitle = null, baseUrl = "http://localhost", token = "t", onClick = {}, onChangeDay = { done++ }, onDelete = {},
                )
            }
        }
        // What opens each menu, where it is not open already, and the item tapped.
        val menus = listOf(
            null to "play",
            hasContentDescription(", user menu", substring = true) to "account",
            hasContentDescription(actionsFor("Harbour Lights")) to "ask again",
            hasContentDescription(VIEWING_MENU) to "change day",
        )
        menus.forEachIndexed { at, (opener, item) ->
            shown = at
            compose.waitForIdle()
            if (opener != null) {
                compose.onNode(opener and hasClickAction()).performClick()
                compose.waitForIdle()
            }
            pause()
            compose.onNode(hasText(item) and hasClickAction()).performTouchInput { click() }
            compose.waitForIdle()
            assertEquals(at + 1, done, "menu $at")
            assertTrue(sendsNow(), "menu $at")
        }
    }

    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @Test
    fun issue92_everyTapInTheAppIsAPress() {
        val app = RuntimeEnvironment.getApplication() as Application
        val server = WhosWatchingServer()
        // The app sets the image loader of its process as it starts.
        coil3.SingletonImageLoader.reset()
        val container = graphs.ends(server.phone(app, "alex", "mia"))
        var drawn by mutableStateOf(true)
        try {
            compose.setContent {
                if (drawn) {
                    App(
                        container = container,
                        signInLauncher = object : SignInLauncher {
                            override suspend fun signIn(): SignInResult = SignInResult.Cancelled
                        },
                    )
                }
            }
            compose.waitUntil(30_000) {
                compose.mainClock.advanceTimeBy(250)
                compose.onAllNodes(hasText("Who's watching?")).fetchSemanticsNodes().isNotEmpty()
            }
            pause()
            compose.onNodeWithText("Who's watching?").performTouchInput { click() }
            compose.waitForIdle()
            assertTrue(sendsNow())
        } finally {
            drawn = false
            compose.waitForIdle()
            graphs.end()
            server.shutdown()
        }
    }
}
