package cloud.nalet.chino.mobile.ui.detail

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.unit.toSize
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import cafe.adriel.voyager.core.screen.Screen
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.WrongShown
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
import cloud.nalet.chino.mobile.data.downloads.AvailabilityCheck
import cloud.nalet.chino.mobile.data.downloads.DeletedNotice
import cloud.nalet.chino.mobile.data.downloads.DownloadEntry
import cloud.nalet.chino.mobile.data.downloads.DownloadPlan
import cloud.nalet.chino.mobile.data.downloads.DownloadPreferences
import cloud.nalet.chino.mobile.data.downloads.DownloadStatus
import cloud.nalet.chino.mobile.data.downloads.DownloadedTitle
import cloud.nalet.chino.mobile.data.downloads.Downloads
import cloud.nalet.chino.mobile.data.downloads.DownloadsPlatform
import cloud.nalet.chino.mobile.data.downloads.DownloadsSummary
import cloud.nalet.chino.mobile.data.downloads.MemoryProgressBookStore
import cloud.nalet.chino.mobile.data.downloads.Owner
import cloud.nalet.chino.mobile.data.downloads.OwnerClaim
import cloud.nalet.chino.mobile.data.downloads.StorageUse
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.WrongState
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.ui.AccessibilityNodes
import cloud.nalet.chino.mobile.ui.player.AutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.LocalAutoCloseGuard
import cloud.nalet.chino.mobile.ui.screenReaderOn
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Flag
import com.composables.icons.lucide.Lucide
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "wrong movie", "wrong show", "wrong episode" (6.C31), drawn on a title's
 * page and its episode rows against a chino-api stood up in the test. The
 * titles are invented.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WrongMenuDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    @get:Rule
    val graphs = AppGraphs()

    private val app = RuntimeEnvironment.getApplication() as Application

    @Volatile private var features = """{"wrongTitle":true}"""

    /** Each title's "wrong" member; a title without one here has none. */
    private val wrong = mutableMapOf("film" to "null", "show" to "null", "ep1" to "null", "ep2" to "null")

    /** What a press is answered with; 200: what it asks is done. */
    @Volatile private var pressStatus = 200

    /** The presses at the server: method and path. */
    private val presses = CopyOnWriteArrayList<String>()

    /** While set, the file's two episodes are one row. */
    @Volatile private var oneFile = false

    private val downloads = FakeDownloads()

    private fun member(id: String) = wrong[id]?.let { ""","wrong":$it""" }.orEmpty()

    private fun episode(id: String, number: Int, title: String, more: String = "") =
        """{"id":"$id","title":"$title","season_number":1,"episode_number":$number,"duration_ms":2460000$more${member(id)}}"""

    private fun episodes() = if (oneFile) {
        episode("ep1", 1, "First Episode", ""","covers":["ep2"],"episodeEnd":2""") + "," +
            episode("ep2", 2, "Second Episode", ""","coveredBy":"ep1"""")
    } else {
        episode("ep1", 1, "First Episode") + "," + episode("ep2", 2, "Second Episode")
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: return MockResponse().setResponseCode(404)
                if (gone) return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                return when {
                    path == "/api/v1/items/ep1" ->
                        json("""{"id":"ep1","title":"First Episode","type":"episode","parent_id":"show","season_number":1,"episode_number":1${member("ep1")}}""")
                    path == "/api/config" -> json("""{"product":"chino","features":$features}""")
                    path == "/api/v1/me/stream-token" -> json("""{"stream_token":"tok","expires_at":"2099-01-01T00:00:00Z"}""")
                    path == "/api/v1/items/film" ->
                        json("""{"id":"film","title":"Demo Film","type":"movie","year":2019,"description":"An invented story."${member("film")}}""")
                    path == "/api/v1/items/show" ->
                        json("""{"id":"show","title":"Demo Show","type":"series","year":2019,"description":"An invented show."${member("show")}}""")
                    path == "/api/v1/series/show/episodes" -> json("""{"seasons":[{"season":1,"episodes":[${episodes()}]}]}""")
                    path.endsWith("/wrong") -> {
                        presses += "${request.method} $path"
                        if (pressStatus != 200) {
                            MockResponse().setResponseCode(pressStatus)
                        } else {
                            json(if (request.method == "PUT") """{"state":"reported"}""" else """{"state":null}""")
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

    /** How wide the page is drawn; unset: as wide as the window. */
    private var width by mutableStateOf<Int?>(null)

    /** As with a keyboard: a button takes the focus. */
    private val keyboard = object : InputModeManager {
        override val inputMode = InputMode.Keyboard
        override fun requestInputMode(inputMode: InputMode) = true
    }

    private var withKeyboard = false

    /** While set, the network is gone: no request has an answer. */
    @Volatile private var gone = false

    private var navigator: Navigator? = null

    private class Elsewhere : Screen {
        @Composable
        override fun Content() {
            Text("another screen")
        }
    }

    /** The page of [id], drawn once [until] shows on it. [thenGone]: the
     *  network goes after the server was asked what it offers, before the
     *  page loads. */
    private fun page(
        id: String,
        until: String = if (id == "film") "An invented story." else "Season 1",
        thenGone: Boolean = false,
        setContent: (@Composable () -> Unit) -> Unit = { compose.setContent(it) },
    ): AppContainer {
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino"),
            )
        }
        val c = graphs.ends(
            AppContainer(
                buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
                accountStoreFactory = PlatformAccountStoreFactory(app),
                tokenStoreFactory = PlatformTokenStoreFactory(app),
                settingsStoreFactory = PlatformSettingsStoreFactory(app),
                serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
                deviceStaticContext = emptyMap(),
                downloadsPlatform = FakePlatform(downloads),
            ),
        )
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            c.accountStore.addOrUpdate(
                Account(
                    id = "viewer", displayName = "Viewer", email = "", accessToken = "access", refreshToken = null,
                    expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
                ),
                setActive = true,
            )
            // As the shell does: ask the server what it offers.
            c.serverReach.check()
        }
        gone = thenGone
        setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalAutoCloseGuard provides remember { AutoCloseGuard() },
                LocalInputModeManager provides if (withKeyboard) keyboard else LocalInputModeManager.current,
            ) {
                ChinoTheme {
                    Box(modifier = width?.let { Modifier.width(it.dp) } ?: Modifier) {
                        Navigator(DetailScreen(id)) { nav ->
                            navigator = nav
                            CurrentScreen()
                        }
                    }
                }
            }
        }
        waitForText(until)
        return c
    }

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun waitForText(text: String) = compose.waitUntil(30_000) { shown(text) }

    private val anyMenu = hasContentDescription("more for ", substring = true)

    private fun buttons() = compose.onAllNodes(anyMenu).fetchSemanticsNodes().map { it.config[SemanticsProperties.ContentDescription].single() }

    private fun button(name: String) = compose.onNode(hasContentDescription("more for $name"))

    private fun open(name: String) {
        button(name).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun press(text: String) {
        compose.onNode(hasText(text)).performClick()
        compose.waitForIdle()
    }

    private fun popupView(node: SemanticsNode): View = (node.root as ViewRootForTest).view

    /** The system's back, on the menu's window. */
    private fun closeMenu(item: String) {
        val window = popupView(compose.onNode(hasText(item)).fetchSemanticsNode()).parent as View
        compose.runOnUiThread {
            window.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            window.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
        compose.waitForIdle()
        assertTrue(!shown(item), "the menu is closed")
    }

    private fun openSeason() {
        compose.onNode(hasText("Season 1")).performScrollTo().performClick()
        waitForText("First Episode")
    }

    /** Where [node] is laid out, on the screen or below it: nothing clipped. */
    private fun bounds(node: SemanticsNode): Rect = Rect(node.positionInRoot, node.size.toSize())

    private fun inWindow(node: SemanticsNode): Rect = Rect(node.positionInWindow, node.size.toSize())

    /** Where the window of the menu that says [item] stands, in the app's. */
    private fun menuAt(item: String): Rect {
        val window = popupView(compose.onNode(hasText(item)).fetchSemanticsNode()).parent as View
        val at = window.layoutParams as WindowManager.LayoutParams
        return Rect(Offset(at.x.toFloat(), at.y.toFloat()), Size(window.width.toFloat(), window.height.toFloat()))
    }

    private fun draw(view: View): Bitmap {
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(picture)) }
        return picture
    }

    private fun nodes(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes()

    /** Everything that can be pressed between the line [from] stands on and
     *  [until], but the menu button, comes before it in reading order. */
    private fun assertLast(name: String, from: SemanticsNode, until: Float) {
        val button = button(name).fetchSemanticsNode()
        val last = bounds(button)
        val others = nodes(hasClickAction())
            .filter { it.id != button.id && bounds(it).top >= bounds(from).top - 1 && bounds(it).bottom <= until + 1 }
        assertTrue(others.size >= 2, "other controls of the row: ${others.size}")
        others.forEach {
            val other = bounds(it)
            assertTrue(
                other.center.y < last.top || (other.center.y <= last.bottom && other.right <= last.left + 1),
                "${it.config} at $other comes after the menu button at $last",
            )
        }
    }

    @Test
    fun withTheFeatureOffNoPageHasAMenu() {
        features = "{}"
        page("show")
        openSeason()
        assertEquals(emptyList(), buttons())
    }

    @Test
    fun aServerThatSaysFalseHasNoMenu() {
        features = """{"wrongTitle":false}"""
        page("film")
        assertEquals(emptyList(), buttons())
    }

    @Test
    fun aMoviesButtonIsTheLastOfTheTitleRow() {
        page("film")
        assertEquals(listOf("more for Demo Film"), buttons())
        val story = compose.onNode(hasText("An invented story.")).fetchSemanticsNode()
        assertLast("Demo Film", compose.onNode(hasContentDescription("mark as watched")).fetchSemanticsNode(), bounds(story).top)
        val last = bounds(button("Demo Film").fetchSemanticsNode())
        assertEquals(96f, last.width, "a whole square")
        assertEquals(96f, last.height)
    }

    @Test
    fun aShowAndEachEpisodeHaveTheirOwnAndTheEpisodesIsLastInItsLine() {
        page("show")
        assertEquals(listOf("more for Demo Show"), buttons())
        openSeason()
        assertEquals(listOf("more for Demo Show", "more for S01E01", "more for S01E02"), buttons())
        val marks = nodes(hasContentDescription("mark as watched"))
        // the show's, then the rows'
        assertLast("S01E01", marks[1], bounds(compose.onNode(hasText("Second Episode")).fetchSemanticsNode()).top)
        open("S01E02")
        press("wrong episode")
        compose.waitUntil(30_000) { presses.isNotEmpty() }
        assertEquals(listOf("PUT /api/v1/items/ep2/wrong"), presses.toList())
        waitForText("wrong episode · reported")
    }

    @Test
    fun aPressShowsItsStateAndTheMenuStaysOpen() {
        page("film")
        open("Demo Film")
        press("wrong movie")
        waitForText("wrong movie · reported")
        compose.waitUntil(30_000) { presses.size == 1 }

        // The item says "reported" from the press on, the answer may still be
        // out, and a press does nothing until it is in: pressed until it takes.
        compose.waitUntil(30_000) {
            if (shown("wrong movie · reported")) press("wrong movie · reported")
            shown("wrong movie")
        }
        compose.waitUntil(30_000) { presses.size == 2 }
        assertEquals(listOf("PUT /api/v1/items/film/wrong", "DELETE /api/v1/items/film/wrong"), presses.toList())
    }

    @Test
    fun aPressThatDoesNotArriveSaysSoAndTheNextAsksTheSame() {
        pressStatus = 503
        page("film")
        open("Demo Film")
        press("wrong movie")
        waitForText("wrong movie · not sent")

        pressStatus = 200
        press("wrong movie · not sent")
        waitForText("wrong movie · reported")
        assertEquals(listOf("PUT /api/v1/items/film/wrong", "PUT /api/v1/items/film/wrong"), presses.toList())
    }

    @Test
    fun whatAReadSaysStandsInEachItem() {
        wrong["show"] = "\"checked\""
        wrong["ep1"] = "\"reported\""
        wrong["ep2"] = "\"corrected\""
        page("show")
        openSeason()
        listOf(
            "Demo Show" to "wrong show · checked",
            "S01E01" to "wrong episode · reported",
            "S01E02" to "wrong episode · corrected",
        ).forEach { (name, text) ->
            open(name)
            assertTrue(shown(text), text)
            closeMenu(text)
        }
        // Nothing of it stands on the page itself.
        assertTrue(nodes(hasText("reported", substring = true)).isEmpty())
        assertTrue(presses.isEmpty())
    }

    @Test
    fun theIconIsACheckForAReportedTitleAndAFlagForEveryOther() {
        assertEquals(Lucide.Check, wrongIcon(WrongShown(WrongState.Reported)))
        assertEquals(Lucide.Check, wrongIcon(WrongShown(WrongState.Reported, notSent = true)))
        listOf(WrongState.None, WrongState.Corrected, WrongState.Checked).forEach {
            assertEquals(Lucide.Flag, wrongIcon(WrongShown(it)), "$it")
            assertEquals(Lucide.Flag, wrongIcon(WrongShown(it, notSent = true)), "$it")
        }
    }

    @Test
    fun theStateStaysWhileASeasonIsClosedAndOpened() {
        page("show")
        openSeason()
        open("S01E01")
        press("wrong episode")
        waitForText("wrong episode · reported")
        closeMenu("wrong episode · reported")

        compose.onNode(hasText("Season 1")).performScrollTo().performClick()
        compose.waitUntil(30_000) { !shown("First Episode") }
        openSeason()
        open("S01E01")
        assertTrue(shown("wrong episode · reported"))
    }

    @Test
    fun aFileOfSeveralEpisodesHasOneMenuForItsFirst() {
        oneFile = true
        page("show")
        openSeason()
        assertEquals(listOf("more for Demo Show", "more for S01E01–02"), buttons())
        open("S01E01–02")
        press("wrong episode")
        compose.waitUntil(30_000) { presses.isNotEmpty() }
        assertEquals(listOf("PUT /api/v1/items/ep1/wrong"), presses.toList())
    }

    @Test
    fun closedByTheKeyboardTheMenuGivesItsButtonTheFocusBack() {
        withKeyboard = true
        page("film")
        val button = button("Demo Film")
        button.performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        button.assertIsFocused()
        button.performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        // The menu's window takes the keyboard too.
        val item = compose.onNode(hasText("wrong movie"))
        val window = popupView(item.fetchSemanticsNode())
        compose.runOnUiThread { window.requestFocusFromTouch() }
        item.performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        item.assertIsFocused()
        item.performKeyInput { pressKey(Key.Enter) }
        waitForText("wrong movie · reported")
        compose.onNode(hasText("wrong movie · reported")).assertIsFocused()
        closeMenu("wrong movie · reported")
        button.assertIsFocused()
    }

    @Test
    fun openedByTouchAndClosedTheFocusIsOnTheButton() {
        withKeyboard = true
        page("film")
        open("Demo Film")
        closeMenu("wrong movie")
        button("Demo Film").assertIsFocused()
    }

    private fun info(node: SemanticsNode): AccessibilityNodeInfo =
        checkNotNull(popupView(node).accessibilityNodeProvider?.createAccessibilityNodeInfo(node.id))

    @Test
    fun aScreenReaderHearsTheButtonAndTheItemAsItChanges() {
        screenReaderOn(compose.activity)
        page("film")
        compose.onNode(hasContentDescription("more for Demo Film")).performScrollTo()
        compose.waitForIdle()
        val said = checkNotNull(AccessibilityNodes(compose.activity).of(button("Demo Film").fetchSemanticsNode()))
        assertEquals("more for Demo Film", said.contentDescription.toString())
        assertEquals("android.widget.Button", said.className.toString())
        assertTrue(said.isClickable)

        open("Demo Film")
        assertTrue(
            nodes(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "more for Demo Film")).isNotEmpty(),
            "the menu is named",
        )
        assertTrue(info(compose.onNode(hasText("wrong movie")).fetchSemanticsNode()).isClickable, "the item")
        // Its words are a live region themselves: said again as they change.
        fun words(text: String) = info(compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode())
        assertEquals("wrong movie", words("wrong movie").text.toString())
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, words("wrong movie").liveRegion)

        pressStatus = 503
        press("wrong movie")
        waitForText("wrong movie · not sent")
        assertEquals("wrong movie · not sent", words("wrong movie · not sent").text.toString())
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, words("wrong movie · not sent").liveRegion)
    }

    private fun assertWholeText(text: String) {
        val node = compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(text), useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertTrue(!layout.hasVisualOverflow, "$text is cut at ${node.size}")
        val window = popupView(node)
        assertTrue(bounds(node).right <= window.width && bounds(node).bottom <= window.height, "$text in its menu")
    }

    @Test
    @Config(fontScale = 2f)
    fun atTwiceTheTextSizeTheRowWrapsAndNothingIsCut() {
        wrong["ep1"] = "\"reported\""
        pressStatus = 503
        page("show")
        openSeason()
        val window = compose.activity.window.decorView.width
        assertEquals(720, window)
        listOf("Demo Show", "S01E01", "S01E02").forEach { name ->
            button(name).performScrollTo()
            compose.waitForIdle()
            val at = bounds(button(name).fetchSemanticsNode())
            assertEquals(96f, at.width, "$name: a whole square")
            assertEquals(96f, at.height, "$name: a whole square")
            assertTrue(at.left >= 0 && at.right <= window, "$name: on the screen, $at")
        }
        open("S01E01")
        press("wrong episode · reported")
        waitForText("wrong episode · reported · not sent")
        assertWholeText("wrong episode · reported · not sent")
    }

    @Test
    @Config(qualifiers = "w800dp-h780dp-xhdpi")
    fun theMenuStaysOpenAsThePageTurnsNarrow() {
        page("film")
        open("Demo Film")
        width = 360
        compose.waitForIdle()
        assertTrue(shown("wrong movie"))
    }

    private fun entry(id: String, parent: String? = null, status: DownloadStatus = DownloadStatus.Downloaded(1_000_000)) = DownloadEntry(
        title = DownloadedTitle(
            itemId = id,
            item = Item(id = id, title = "Demo $id", kind = if (parent == null) "movie" else "episode", parentId = parent),
            quality = "Medium (720p)",
            server = web.url("/api/").toString(),
        ),
        status = status,
        onPhoneBytes = 1_000_000,
        claim = OwnerClaim(subject = "viewer", addedAtMs = 0, checkedAtMs = 0),
    )

    @Test
    fun aDownloadedTitleHasNoMenuWhileTheServerCannotBeReached() {
        downloads.entries.value = listOf(entry("film"))
        val c = page("film")
        assertEquals(listOf("more for Demo Film"), buttons())
        open("Demo Film")

        compose.runOnUiThread { c.serverReach.report(false) }
        compose.waitForIdle()
        assertEquals(emptyList(), buttons())
        assertTrue(!shown("wrong movie"), "its menu went with it")

        compose.runOnUiThread { c.serverReach.report(true) }
        compose.waitForIdle()
        assertEquals(listOf("more for Demo Film"), buttons())
        assertTrue(!shown("wrong movie"), "and does not open again by itself")
    }

    @Test
    fun aTitleThatIsNotOnThePhoneKeepsItsMenuWhileTheServerCannotBeReached() {
        downloads.entries.value = listOf(entry("other"), entry("film", status = DownloadStatus.Downloading(50)))
        val c = page("film")
        compose.runOnUiThread { c.serverReach.report(false) }
        compose.waitForIdle()
        assertEquals(listOf("more for Demo Film"), buttons())
    }

    @Test
    fun aDownloadedEpisodeAndItsShowHaveNoMenuThenTheOthersDo() {
        downloads.entries.value = listOf(entry("ep1", parent = "show"))
        val c = page("show")
        openSeason()
        compose.runOnUiThread { c.serverReach.report(false) }
        compose.waitForIdle()
        assertEquals(listOf("more for S01E02"), buttons())
    }

    @Test
    fun theMenuIsStillOpenOnceThePageIsDrawnAnewFromWhatItSaved() {
        val restoration = StateRestorationTester(compose)
        page("film") { restoration.setContent(it) }
        open("Demo Film")
        restoration.emulateSavedInstanceStateRestore()
        waitForText("wrong movie")
    }

    @Test
    fun aPageOpenedByAnEpisodeSaysTheShowsStateToo() {
        wrong["show"] = "\"corrected\""
        page("ep1")
        open("Demo Show")
        waitForText("wrong show · corrected")
    }

    @Test
    fun backOnThePageTheTitlesStateIsReadAgain() {
        page("film")
        wrong["film"] = "\"checked\""
        compose.runOnUiThread { navigator!!.push(Elsewhere()) }
        waitForText("another screen")
        compose.runOnUiThread { navigator!!.pop() }
        waitForText("An invented story.")
        open("Demo Film")
        waitForText("wrong movie · checked")
    }

    @Test
    fun theDrawnIconIsTheCheckForAReportedTitleAndTheFlagElse() {
        wrong["show"] = "\"reported\""
        wrong["ep2"] = "\"corrected\""
        page("show")
        openSeason()
        // What stands before the words of the open item.
        fun icon(name: String, text: String): Bitmap {
            open(name)
            val item = compose.onNode(hasText(text)).fetchSemanticsNode()
            val words = compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode()
            val left = bounds(item).left.toInt()
            val picture = Bitmap.createBitmap(
                draw(popupView(item)), left, bounds(item).top.toInt(), bounds(words).left.toInt() - left, item.size.height,
            )
            closeMenu(text)
            return picture
        }
        val reported = icon("Demo Show", "wrong show · reported")
        val none = icon("S01E01", "wrong episode")
        val corrected = icon("S01E02", "wrong episode · corrected")
        assertTrue(none.sameAs(corrected), "the same flag for both")
        assertTrue(!reported.sameAs(none), "the check, not the flag, for the reported one")
    }

    @Test
    fun theMenuIsTheAppsSurfaceWithItsBorder() {
        page("film")
        open("Demo Film")
        val picture = draw(popupView(compose.onNode(hasText("wrong movie")).fetchSemanticsNode()))
        assertEquals(ChinoBorder2.toArgb(), picture.getPixel(0, picture.height / 2), "the border")
        assertEquals(ChinoSurface.toArgb(), picture.getPixel(6, 6), "the surface")
    }

    @Test
    fun theMenuStandsUnderItsButtonEndOnEnd() {
        page("show")
        open("Demo Show")
        val button = inWindow(button("Demo Show").fetchSemanticsNode())
        val menu = menuAt("wrong show")
        assertEquals(button.bottom + 8, menu.top)
        assertEquals(button.right, menu.right)
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xhdpi")
    fun turnedWithNoRoomUnderItsButtonTheMenuStandsOverIt() {
        page("film")
        open("Demo Film")
        val button = inWindow(button("Demo Film").fetchSemanticsNode())
        val menu = menuAt("wrong movie")
        assertEquals(button.top - 8, menu.bottom)
        assertEquals(button.right, menu.right)
    }

    @Test
    fun theMenuStaysClearOfTheSystemsBars() {
        page("show")
        open("Demo Show")
        val node = button("Demo Show").fetchSemanticsNode()
        val button = inWindow(node)
        assertEquals(button.bottom + 8, menuAt("wrong show").top)
        // A bar at the foot that reaches up to the button.
        val bar = compose.activity.window.decorView.height - button.bottom.toInt()
        compose.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                popupView(node),
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bar))
                    .build(),
            )
        }
        compose.waitForIdle()
        assertEquals(button.top - 8, menuAt("wrong show").bottom)
    }

    @Test
    fun aDownloadThatWaitsForItsCheckHasNoMenuOutOfReachEither() {
        downloads.entries.value = listOf(entry("film", status = DownloadStatus.CheckNeeded(1_000_000)))
        val c = page("film")
        compose.runOnUiThread { c.serverReach.report(false) }
        compose.waitForIdle()
        assertEquals(emptyList(), buttons())
    }

    @Test
    fun thePageFromThePhoneHasNoMenu() {
        downloads.entries.value = listOf(entry("film"))
        page("film", until = "Demo film", thenGone = true)
        assertEquals(emptyList(), buttons())
        // Deleted on this very page: no download now, and the page still the
        // phone's.
        compose.runOnUiThread { downloads.entries.value = emptyList() }
        compose.waitForIdle()
        assertTrue(shown("Demo film"))
        assertEquals(emptyList(), buttons())
    }

    @Test
    fun theNetworkGoneAFailedPressTakesTheMenuFromADownloadedTitle() {
        downloads.entries.value = listOf(entry("film"))
        page("film")
        open("Demo Film")
        gone = true
        press("wrong movie")
        compose.waitUntil(30_000) { buttons().isEmpty() }
        assertTrue(!shown("wrong movie · not sent"), "its menu went with it")
    }

    @Test
    fun overItsButtonTheMenuStaysUnderTheTopBar() {
        // 200 high: no room under the button, and none over it.
        assertEquals(48 + 32, place(IntRect(504, 40, 600, 136), window = IntSize(720, 200)).y)
    }

    private val provider = ButtonMenuPosition(gap = 8, gutter = 32, top = 48, bottom = 96)

    private fun place(anchor: IntRect, window: IntSize = IntSize(720, 1560), menu: IntSize = IntSize(500, 120), rtl: Boolean = false) =
        provider.calculatePosition(anchor, window, if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr, menu)

    @Test
    fun theMenuOpensUnderItsButtonEndOnEnd() {
        assertEquals(IntOffset(100, 504), place(IntRect(504, 400, 600, 496)))
        assertEquals(IntOffset(96, 504), place(IntRect(96, 400, 192, 496), rtl = true))
    }

    @Test
    fun atASideTheMenuIsMovedIn() {
        assertEquals(32, place(IntRect(32, 400, 128, 496)).x)
        assertEquals(720 - 32 - 500, place(IntRect(624, 400, 720, 496)).x)
        assertEquals(720 - 32 - 500, place(IntRect(624, 400, 720, 496), rtl = true).x)
    }

    @Test
    fun atTheBottomBarTheMenuOpensOverItsButton() {
        // 1560 high, the bar 96 and the gutter 32: room for 120 under 1304.
        assertEquals(1312, place(IntRect(504, 1208, 600, 1304)).y)
        assertEquals(1209 - 8 - 120, place(IntRect(504, 1209, 600, 1305)).y)
    }

    @Test
    fun aTurnedPhoneHasItsOwnPlace() {
        val anchor = IntRect(504, 500, 600, 596)
        assertEquals(604, place(anchor).y)
        assertEquals(500 - 8 - 120, place(anchor, window = IntSize(1560, 720)).y)
    }

    private class FakePlatform(private val downloads: Downloads) : DownloadsPlatform {
        override fun downloadCaps() = ""
        override fun networkUp(): Boolean? = null
        override val progressBookStore = MemoryProgressBookStore()
        override fun downloads(container: AppContainer) = downloads
        override fun scheduleProgressFlush() = Unit
    }

    /** Downloads that hold what the test says they do. */
    private class FakeDownloads : Downloads {
        override val entries = MutableStateFlow<List<DownloadEntry>>(emptyList())
        override val preferences = MutableStateFlow(DownloadPreferences())
        override val notice = MutableStateFlow<DeletedNotice?>(null)
        override suspend fun setQuality(sizeClass: Int) = Unit
        override suspend fun setWifiOnly(wifiOnly: Boolean) = Unit
        override suspend fun start(plan: DownloadPlan) = Unit
        override fun cancel(itemId: String) = Unit
        override fun delete(itemId: String) = Unit
        override fun deleteAll() = Unit
        override fun retry(itemId: String) = Unit
        override suspend fun storage() = StorageUse(usedBytes = 1_000_000, freeBytes = 5_000_000_000)
        override fun isOnPhone(owner: Owner, itemId: String) = false
        override fun summaryOf(owner: Owner) = DownloadsSummary(0, 0)
        override fun summaryOfServer(server: String) = DownloadsSummary(0, 0)
        override suspend fun dropOwner(owner: Owner) = Unit
        override suspend fun dropServer(server: String) = Unit
        override fun noticeSeen(titles: List<String>) = Unit
        override suspend fun checkAvailability(itemIds: List<String>?) = AvailabilityCheck.NotAnswered
        override fun fileUrl(itemId: String, file: String?): String? = null
    }
}
