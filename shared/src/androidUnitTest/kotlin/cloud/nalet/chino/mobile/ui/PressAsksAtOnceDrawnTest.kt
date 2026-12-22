package cloud.nalet.chino.mobile.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.App
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.RenewalPauses
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInNotAnswered
import cloud.nalet.chino.mobile.data.auth.SignInResult
import cloud.nalet.chino.mobile.data.addons.ContentAction
import cloud.nalet.chino.mobile.data.downloads.DownloadEntry
import cloud.nalet.chino.mobile.data.downloads.DownloadFailure
import cloud.nalet.chino.mobile.data.downloads.DownloadStatus
import cloud.nalet.chino.mobile.data.downloads.DownloadedTitle
import cloud.nalet.chino.mobile.data.downloads.Downloads
import cloud.nalet.chino.mobile.data.downloads.OwnerClaim
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.paging.Paged
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.ui.browse.BrowseContent
import cloud.nalet.chino.mobile.ui.browse.BrowseUiState
import cloud.nalet.chino.mobile.ui.components.CodeField
import cloud.nalet.chino.mobile.ui.detail.NewListInlineField
import cloud.nalet.chino.mobile.ui.downloads.Control
import cloud.nalet.chino.mobile.ui.downloads.ControlState
import cloud.nalet.chino.mobile.ui.downloads.ControlView
import cloud.nalet.chino.mobile.ui.downloads.DownloadRow
import cloud.nalet.chino.mobile.ui.profile.AccountLockGroup
import cloud.nalet.chino.mobile.ui.watchlist.NameListDialog
import cloud.nalet.chino.mobile.waitUntilOrSay
import java.lang.reflect.Proxy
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
    fun issue92_theKeyboardsDoneIsAPress() {
        var done = 0
        var shown by mutableStateOf(0)
        compose.setContent {
            when (shown) {
                0 -> CodeField(label = "code", value = "1234", onValueChange = {}, onDone = { done++ })
                1 -> NewListInlineField(value = "Evenings", onValueChange = {}, errorText = null, onSubmit = { done++ })
                2 -> NameListDialog(title = "new list", confirmLabel = "create", initial = "Evenings", errorText = null, onConfirm = { done++ }, onDismiss = {})
                else -> Unit
            }
        }
        for (field in 0..2) {
            shown = field
            compose.waitForIdle()
            pause()
            compose.onNode(hasSetTextAction()).performImeAction()
            compose.waitForIdle()
            assertEquals(field + 1, done, "field $field")
            assertTrue(sendsNow(), "field $field")
        }
        // The last field taken out while the main thread still runs: what it
        // writes as it goes is handed on. Left to the end of the test, that
        // message is dropped, and in a later test of the same run no write
        // reaches a screen on its own.
        shown = 3
        compose.waitForIdle()
    }

    @Test
    fun issue92_theRowsAndGroupsTryAgainSayTheirPressToo() {
        var tried = 0
        var shown by mutableStateOf(0)
        val app = RuntimeEnvironment.getApplication() as Application
        val container = graphs.ends(
            AppContainer(
                // Nothing listens there: the lock's question gets no answer.
                buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "http://127.0.0.1:1", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
                accountStoreFactory = PlatformAccountStoreFactory(app),
                tokenStoreFactory = PlatformTokenStoreFactory(app),
                settingsStoreFactory = PlatformSettingsStoreFactory(app),
                serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
                deviceStaticContext = emptyMap(),
            ),
        )
        val account = Account(id = "alex", displayName = "Alex", email = "", accessToken = "a", refreshToken = "r", expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0)
        val claim = OwnerClaim("alex", addedAtMs = 1, checkedAtMs = 1)
        val entry = DownloadEntry(
            title = DownloadedTitle(
                itemId = "film",
                item = Item(id = "film", title = "Harbour Lights", kind = "movie"),
                quality = "Medium (720p)",
                server = "http://localhost",
                owners = listOf(claim),
            ),
            status = DownloadStatus.Failed(DownloadFailure.NoAnswer),
            onPhoneBytes = 0,
            claim = claim,
        )
        // Only what a row asks of the phone's downloads.
        val downloads = Proxy.newProxyInstance(Downloads::class.java.classLoader, arrayOf(Downloads::class.java)) { _, method, _ ->
            if (method.name == "retry") tried++
            null
        } as Downloads
        val films = Paged(items = listOf(entry.title.item), nextOffset = 1, endReached = false)
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                when (shown) {
                    0 -> AccountLockGroup(account)
                    1 -> BrowseContent(
                        state = BrowseUiState(paged = films, loading = false, loadMoreFailed = true),
                        pageTitle = "Movies", banner = null, gridState = rememberLazyGridState(), onFilter = {}, onRetry = {},
                        onRetryLoadMore = { tried++ }, onItemSelected = {}, onToggleWatched = {}, onPlay = null,
                    )
                    2 -> ControlView(Control(ControlState.StartFailed(DownloadFailure.NoAnswer), {}, {}, { tried++ }), compact = false, modifier = Modifier)
                    else -> DownloadRow(entry, downloads, onPlay = {})
                }
            }
        }
        compose.waitUntilOrSay(30_000) { compose.onAllNodes(hasText("try again")).fetchSemanticsNodes().isNotEmpty() }
        pause()
        // The group asks its own question again, and shows the same after it.
        read("try again")
        assertTrue(sendsNow(), "account lock")
        for (screen in 1..3) {
            shown = screen
            compose.waitForIdle()
            pause()
            read("try again")
            compose.waitForIdle()
            assertEquals(screen, tried, "screen $screen")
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
