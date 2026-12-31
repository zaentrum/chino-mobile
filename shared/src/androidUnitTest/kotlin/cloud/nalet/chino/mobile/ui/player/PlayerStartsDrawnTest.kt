package cloud.nalet.chino.mobile.ui.player

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.WritableDownloadIndex
import cafe.adriel.voyager.core.screen.Screen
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
import cloud.nalet.chino.mobile.data.devices.AskedPlayers
import cloud.nalet.chino.mobile.data.devices.DeviceAnswer
import cloud.nalet.chino.mobile.data.devices.DeviceAsked
import cloud.nalet.chino.mobile.data.downloads.DownloadedTitle
import cloud.nalet.chino.mobile.data.downloads.OwnerClaim
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.downloads.AndroidDownloadsPlatform
import cloud.nalet.chino.mobile.downloads.DownloadEngine
import cloud.nalet.chino.mobile.downloads.DownloadKeepsItsAccountTest
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.sinceBootMillis
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import cloud.nalet.chino.mobile.ui.zap.ZapSection
import cloud.nalet.chino.mobile.data.devices.TV
import cloud.nalet.chino.mobile.data.devices.deviceData
import cloud.nalet.chino.mobile.data.devices.helloData
import cloud.nalet.chino.mobile.data.devices.playingData
import cloud.nalet.chino.mobile.data.devices.rowMeans
import cloud.nalet.chino.mobile.ui.devices.DevicesConnection
import cloud.nalet.chino.mobile.ui.downloads.ProvideDeviceKind
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/**
 * A title another device starts here, and one it takes from here, with the
 * phone's own player and its pages, drawn whole against a server stood up in
 * the test. The media never comes, so the title loads for as long as the test
 * looks. The account, the titles and the devices are invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerStartsDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application
    private val asked = CopyOnWriteArrayList<String>()
    private val opened = CopyOnWriteArrayList<String>()
    private val places = CopyOnWriteArrayList<String>()

    @Volatile private var opening: (from: Boolean) -> MockResponse = { from ->
        json("""{"id":"s${opened.size}","stream":"pass","beatSeconds":30${if (from) ""","from":"old"""" else ""}}""", 201)
    }

    @Volatile private var beat: () -> MockResponse = { MockResponse().setResponseCode(204) }
    @Volatile private var saved: () -> MockResponse = { MockResponse().setResponseCode(204) }

    /** The account's other devices; null: the test doesn't look at them. */
    @Volatile private var household: List<String>? = null

    /** The bodies of what was asked of them; each is answered once [askHeld]
     *  opens. */
    private val moved = CopyOnWriteArrayList<String>()
    private val askHeld = CountDownLatch(1)
    @Volatile private var askAnswer: () -> MockResponse = { MockResponse().setBody("{}") }

    /** What the app's messages said. */
    private val said = CopyOnWriteArrayList<String>()

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val route = request.path.orEmpty().substringBefore('?')
                asked += "${request.method} $route"
                val item = route.removePrefix("/api/v1/items/").substringBefore('/')
                return when {
                    route == "/api/config" -> json("""{"product":"chino","features":{"devices":true,"device_moves":true}}""")
                    route == "/api/v1/me/devices/connect" -> household?.let(::stream) ?: MockResponse().setResponseCode(404)
                    route.endsWith("/ask") -> {
                        moved += request.body.readUtf8()
                        askHeld.await(30, TimeUnit.SECONDS)
                        askAnswer()
                    }
                    route == "/api/v1/me/stream-token" -> json("""{"stream_token":"t"}""")
                    route == "/api/v1/play/packaged-ids" -> json("""{"ids":["film"]}""")
                    route == "/api/v1/items" -> json("""{"items":[{"id":"film","title":"A Film","type":"movie","duration_ms":5400000}]}""")
                    route == "/api/v1/play/sessions" -> {
                        val body = request.body.readUtf8()
                        opened += body
                        opening("\"from\":\"old\"" in body)
                    }
                    route.endsWith("/beat") -> beat()
                    route.startsWith("/api/v1/play/sessions/") -> MockResponse().setResponseCode(204)
                    route.endsWith("/progress") && request.method == "POST" -> {
                        places += "$item ${request.body.readUtf8()}"
                        saved()
                    }
                    route.endsWith("/progress") -> json("""{"position_sec":600}""")
                    route == "/api/v1/items/$item" && (item == "one" || item == "two") ->
                        json("""{"id":"$item","title":"Harbour Lights","type":"movie","duration_ms":7200000}""")
                    item == "slow" -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                    route.endsWith("/play/master.m3u8") -> playlist("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS=\"avc1.640028\"\nv0/index.m3u8\n")
                    route.endsWith("/index.m3u8") -> playlist(
                        "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:3600\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXT-X-MAP:URI=\"init.mp4\"\n" +
                            "#EXTINF:3600,\ns0.m4s\n#EXTINF:3600,\ns1.m4s\n#EXT-X-ENDLIST\n",
                    )
                    route.endsWith(".mp4") || route.endsWith(".m4s") -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    private fun json(body: String, status: Int = 200) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    /** The devices at once, then nothing but heartbeats. */
    private fun stream(devices: List<String>): MockResponse {
        val hello = "event: hello\ndata: ${helloData(*devices.toTypedArray(), arrived = System.currentTimeMillis())}\n\n"
        return MockResponse()
            .setHeader("Content-Type", "text/event-stream")
            .setBody(hello + ": hb\n\n".repeat(30_000))
            .throttleBody(hello.toByteArray().size.toLong(), 2, TimeUnit.SECONDS)
    }

    private fun playlist(body: String) = MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl").setBody(body)

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    private class Under : Screen {
        @Composable
        override fun Content() = Text("under the player")
    }

    private class ZapPage : Screen {
        @Composable
        override fun Content() = ZapSection(onLeave = {})
    }

    /** Both titles, downloaded; none of their media is there, so that nothing
     *  can stream them in its place either. */
    private fun onThePhone(c: AppContainer) {
        (app as DownloadKeepsItsAccountTest.Host).container = c
        c.downloads
        val engine = DownloadEngine.get(app)
        runBlocking { engine.titles.awaitReady() }
        for (id in listOf("one", "two")) {
            val title = DownloadedTitle(
                itemId = id, item = Item(id = id, title = "Harbour Lights", kind = "movie", durationMs = 7_200_000), quality = "720p", server = c.serverBase,
                owners = listOf(OwnerClaim("anna", addedAtMs = 1, checkedAtMs = System.currentTimeMillis())), extrasDone = true,
            )
            val request = DownloadRequest.Builder(title.key, Uri.parse("${c.serverBase}/v1/items/$id/play/master.m3u8")).setMimeType(MimeTypes.APPLICATION_M3U8).build()
            (engine.manager.downloadIndex as WritableDownloadIndex).putDownload(Download(request, Download.STATE_COMPLETED, 1, 1, 1, 0, 0))
            engine.titles.put(title)
        }
    }

    private var listening: Job? = null
    private lateinit var nav: Navigator
    private lateinit var container: AppContainer
    private lateinit var players: AskedPlayers

    @After
    fun tearDown() {
        askHeld.countDown()
        listening?.cancel()
        DownloadEngine::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        if (::container.isInitialized) container.close()
        web.shutdown()
    }

    /** With downloads the phone is asked whether it is connected at all. */
    private fun connected() {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val internet = ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, internet)
    }

    private fun openApp(root: Screen = Under(), downloads: Boolean = false) {
        connected()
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
            downloadsPlatform = if (downloads) AndroidDownloadsPlatform(app) else null,
        )
        container = c
        players = c.askedPlayers
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            c.accountStore.addOrUpdate(
                Account(id = "anna", displayName = "Anna", email = "anna@example.com", accessToken = "access", refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0),
                setActive = true,
            )
            c.serverReach.check()
        }
        c.devicesInFront.value = true
        listening = CoroutineScope(Dispatchers.Default).launch { c.toasts.collect { said += it.text } }
        if (downloads) onThePhone(c)
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalAutoCloseGuard provides remember { AutoCloseGuard() },
            ) {
                ChinoTheme {
                    ProvideDeviceKind {
                        Navigator(root) {
                            nav = it
                            if (household != null) DevicesConnection(signedInScreen = true)
                            StartsHere(it)
                            CurrentScreen()
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (true) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(50)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (done()) return
            assertTrue(System.currentTimeMillis() < end, "never $what; asked: ${asked.joinToString("\n")}")
            Thread.sleep(5)
        }
    }

    /** What a screen reader is told of; what lies under a start is not. */
    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun asks(what: String, itemId: String, session: String? = null): Deferred<DeviceAnswer?> {
        val ask = DeviceAsked(id = "a-1", from = "Alex's phone", what = what, itemId = itemId, session = session, endsAtMs = sinceBootMillis() + 20_000)
        return CoroutineScope(Dispatchers.Default).async { players.take(ask, "anna") { true } }
    }

    private fun answer(what: String, asked: Deferred<DeviceAnswer?>): DeviceAnswer? {
        waitFor(what) { asked.isCompleted }
        return runBlocking { asked.await() }
    }

    /** The title of the person's own, up and its place read. */
    private fun playerUp(): PlayerScreen {
        openApp()
        val player = PlayerScreen(itemId = "one")
        compose.runOnUiThread { nav.push(player) }
        waitFor("asked for the media") { asked.any { it.endsWith("/items/one/play/v0/index.m3u8") } }
        return player
    }

    @Test
    fun aStartedPlayerStandsInThePlaceOfTheOneThatWasThereAndSaysNothing() {
        val before = playerUp()
        val start = asks("start", "two", session = "old")
        waitFor("opened to take over") { opened.any { "\"from\":\"old\"" in it } }
        // One player at any time, and nothing of the new one is said yet.
        assertEquals(2, nav.items.size)
        assertNotSame(before, nav.lastItem)
        assertTrue(!shows("Harbour Lights") && !shows("from Alex's phone"))
        waitFor("asked for its media") { asked.any { it.endsWith("/items/two/play/v0/index.m3u8") } }

        // A press of the person's here ends it, and nothing else: at once,
        // not as its time runs out.
        val order = checkNotNull((nav.lastItem as PlayerScreen).opening?.order)
        assertEquals(null, order.over)
        compose.onRoot().performTouchInput {
            down(center)
            up()
        }
        assertEquals(DeviceAnswer.notNow, order.over)
        assertEquals(DeviceAnswer.notNow, answer("answered", start))
        waitFor("had the first title back") { (nav.lastItem as? PlayerScreen)?.let { it.opening?.again?.itemId == "one" } == true }
        assertEquals(2, nav.items.size)
        assertEquals(600_000, (nav.lastItem as PlayerScreen).opening?.again?.positionMs)
        assertEquals(0, asked.count { it.endsWith("/take") })
        assertEquals(emptyList(), places.filter { it.startsWith("two") })
    }

    /** A screen reader says it and nothing else, and its double tap, which is
     *  no press, ends it. */
    @Test
    fun aStartIsSaidAsLoadingAndAScreenReaderCanEndIt() {
        openApp()
        val start = asks("start", "two", session = "old")
        waitFor("opened to take over") { opened.any { "\"from\":\"old\"" in it } }
        assertEquals(1, compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
        val order = checkNotNull((nav.lastItem as PlayerScreen).opening?.order)
        assertEquals(null, order.over)
        compose.onNode(hasContentDescription("loading") and hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
            .performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(DeviceAnswer.notNow, order.over)
        assertEquals(DeviceAnswer.notNow, answer("answered", start))
        waitFor("was gone") { nav.items.size == 1 }
        assertEquals(0, asked.count { it.endsWith("/take") })
    }

    @Test
    fun aPlayerThatWasStillLoadingIsOpenedAgainAsItWas() {
        openApp()
        compose.runOnUiThread { nav.push(PlayerScreen(itemId = "slow", resumeSec = 90).also { it.opening = PlayerOpening(playsHere = true) }) }
        waitFor("began to load") { asked.any { "/items/slow" in it } }
        val before = nav.lastItem
        val start = asks("start", "two", session = "old")
        waitFor("opened to take over") { opened.any { "\"from\":\"old\"" in it } }
        val looks = asked.count { "/items/slow" in it }
        compose.runOnUiThread { container.askedPlayers.putAway() }
        assertEquals(DeviceAnswer.notNow, answer("answered", start))
        waitFor("loaded the first title again") { asked.count { "/items/slow" in it } > looks }
        assertEquals(2, nav.items.size)
        assertNotSame(before, nav.lastItem)
        val opening = checkNotNull((nav.lastItem as PlayerScreen).opening)
        assertTrue(opening.playsHere && opening.order == null && opening.again == null)
        assertEquals(emptyList(), places)
    }

    /** Someone stopped its stream: a start that came to nothing is no reason
     *  to play it again. */
    @Test
    fun aPlayerWhoseStreamWasStoppedIsNotOpenedAgain() {
        beat = { json("""{"error":"session_ended","by":"admin"}""", 410) }
        openApp()
        compose.runOnUiThread { nav.push(PlayerScreen(itemId = "one")) }
        waitFor("was stopped") { answer("answered", asks("pause", "one")) == DeviceAnswer.refused("session_ended") }
        opening = { json("""{"error":"too_many_streams","maxStreams":1,"sessions":[]}""", 409) }
        assertEquals(DeviceAnswer.refused("too_many_streams"), answer("answered", asks("start", "two")))
        waitFor("was gone") { nav.items.size == 1 }
        assertEquals(2, opened.size)
    }

    @Test
    fun aRefusedStartLeavesThePageThatWasThereWithNoDialogOnIt() {
        openApp()
        opening = { json("""{"error":"too_many_streams","maxStreams":1,"sessions":[]}""", 409) }
        assertEquals(DeviceAnswer.refused("too_many_streams"), answer("answered", asks("start", "two")))
        waitFor("was gone") { nav.items.size == 1 }
        assertTrue(shows("under the player"))
        assertTrue(!shows("Playing on other devices"))
    }

    @Test
    fun handedOverBeforeItCouldPlayItStandsAtItsSavedPlace() {
        playerUp()
        assertEquals(DeviceAnswer.done("playing", 600), answer("answered", asks("handover", "one")))
        waitFor("was gone") { nav.items.size == 1 }
        // Its session is the server's to end, and no place comes after it.
        val later = places.size
        waitFor("a moment later") { true }
        assertEquals(0, asked.count { it.startsWith("DELETE /api/v1/play/sessions") })
        assertEquals(later, places.size)
        assertTrue(places.all { "\"session\":\"s1\"" in it }, "$places")
    }

    @Test
    fun takenOverWhileItDidntAnswerThePlayerLeavesWithoutAWord() {
        beat = { json("""{"error":"session_ended","by":"self","moved":true}""", 410) }
        openApp()
        compose.runOnUiThread { nav.push(PlayerScreen(itemId = "one")) }
        waitFor("was gone") { asked.any { it.endsWith("/beat") } && nav.items.size == 1 }
        assertTrue(!shows("stopped"))
        assertEquals(1, opened.size)
    }

    /** The same said to a place it saved, before any beat of its. */
    @Test
    fun aPlaceRefusedAsMovedHasThePlayerLeave() {
        saved = { json("""{"error":"session_ended","by":"self","moved":true}""", 410) }
        playerUp()
        val saving = CoroutineScope(Dispatchers.Default).async { container.progressSync.saveNow("one", 600, 7_200, session = "s1") }
        waitFor("saved a place") { saving.isCompleted }
        waitFor("was gone") { nav.items.size == 1 }
        assertTrue(!shows("stopped"))
        assertEquals(1, opened.size)
        assertEquals(0, asked.count { it.startsWith("DELETE /api/v1/play/sessions") })
    }

    @Test
    fun zapEndsAsAStartOpensAndItsPageIsThereAgainWhereNothingComesOfIt() {
        openApp(ZapPage())
        waitFor("zapped") { opened.any { "\"kind\":\"zap\"" in it } }
        val start = asks("start", "two", session = "old")
        waitFor("opened to take over") { opened.any { "\"from\":\"old\"" in it } }
        waitFor("ended zap's stream") { "DELETE /api/v1/play/sessions/s1" in asked }
        assertEquals(1, opened.count { "\"kind\":\"zap\"" in it })
        compose.runOnUiThread { container.askedPlayers.putAway() }
        assertEquals(DeviceAnswer.notNow, answer("answered", start))
        waitFor("zapped again") { nav.items.size == 1 && opened.count { "\"kind\":\"zap\"" in it } == 2 }
        assertEquals(0, asked.count { it.endsWith("/take") })
    }

    @Test
    @Config(application = DownloadKeepsItsAccountTest.Host::class)
    fun aDownloadedTitleIsStartedFromThePhoneInASessionOfItsOwn() {
        openApp(downloads = true)
        val start = asks("start", "two", session = "old")
        waitFor("opened") { opened.isNotEmpty() }
        // Nothing of it is there to play: the other device plays on.
        assertEquals(false, answer("answered", start)?.done)
        assertTrue("\"from\":\"old\"" in opened.single(), "$opened")
        assertEquals(0, asked.count { it.endsWith("/take") || it.contains("/two/play/") }, "$asked")
        assertEquals(emptyList(), places)
    }

    @Test
    @Config(application = DownloadKeepsItsAccountTest.Host::class)
    fun aDownloadHandedOverSavesItsPlaceAndCloses() {
        openApp(downloads = true)
        compose.runOnUiThread { nav.push(PlayerScreen(itemId = "one", resumeSec = 700)) }
        var got: DeviceAnswer? = null
        // Up only once the phone's files were looked at.
        waitFor("handed over") {
            val ask = asks("handover", "one")
            waitFor("answered") { ask.isCompleted }
            got = runBlocking { ask.await() }
            got != DeviceAnswer.notNow
        }
        assertEquals(DeviceAnswer.done("playing", 700), got)
        waitFor("was gone") { nav.items.size == 1 }
        waitFor("saved its place") { places.isNotEmpty() }
        assertTrue("\"position_sec\":700" in places.single(), "$places")
    }

    private val idleTv = deviceData(TV, "Living Room TV", "tv", can = """["play","pause","stop","start"]""")

    private val devicesButton = hasContentDescription("devices") and hasClickAction()

    private fun has(matcher: androidx.compose.ui.test.SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun toTheTv() {
        waitFor("offered the devices") { has(devicesButton) }
        compose.onNode(devicesButton).performClick()
        waitFor("opened the list") { shows("this phone") || shows("this tablet") }
        compose.onNode(hasText("Living Room TV") and hasClickAction()).performClick()
        waitFor("asked the TV") { moved.isNotEmpty() }
    }

    @Test
    fun aRowOfThePlayersListTakesItsTitleAwayOnceTheServerAsksForIt() {
        household = listOf(idleTv)
        playerUp()
        toTheTv()
        val body = moved.single()
        for (part in listOf("\"do\":\"start\"", "\"itemId\":\"one\"", "\"positionSec\":600", "\"session\":\"s1\"")) assertTrue(part in body, body)
        // The player stays as it is, and says where its title goes.
        waitFor("said where it loads") { shows("loading on Living Room TV") }
        assertTrue(!shows("this phone"))
        assertEquals(2, nav.items.size)
        assertEquals(0, asked.count { it.startsWith("DELETE /api/v1/play/sessions") })

        assertEquals(DeviceAnswer.done("playing", 600), answer("answered", asks("handover", "one", session = "s1")))
        waitFor("was gone") { nav.items.size == 1 }
        assertTrue(shows("under the player"))
        waitFor("chose the TV") { container.deviceBar.state.value.chosen == TV }
        askHeld.countDown()
        waitFor("had the answer") { container.deviceBar.state.value.starting == null }
        assertEquals(emptyList(), said)
        assertEquals(0, asked.count { it.startsWith("DELETE /api/v1/play/sessions") })
        assertEquals(1, opened.size)
    }

    @Test
    fun whereTheTvTakesNothingThePlayerSaysSoAndGoesOn() {
        household = listOf(idleTv)
        askAnswer = { json("""{"error":"device_refused","reason":"cannot_play"}""", 409) }
        playerUp()
        toTheTv()
        askHeld.countDown()
        waitFor("said why") { said.isNotEmpty() }
        assertEquals(listOf("Living Room TV can't play this title."), said)
        waitFor("said it once") { container.deviceBar.state.value.notice == null && !shows("loading on") }
        assertEquals(2, nav.items.size)
        assertNull(container.deviceBar.state.value.chosen)
        assertEquals(0, asked.count { it.startsWith("DELETE /api/v1/play/sessions") })
        assertTrue(has(devicesButton))
    }

    @Test
    fun aPlayerWithoutADeviceToGoToHasNoButton() {
        household = listOf(deviceData(TV, "Living Room TV", "tv"))
        playerUp()
        waitFor("knew the devices") { container.deviceBar.state.value.rows.isNotEmpty() }
        waitFor("drew") { true }
        assertTrue(!has(devicesButton))
    }

    @Test
    fun aDeviceThatPlaysSomethingElseIsNoButtonInThePlayer() {
        household = listOf(deviceData(TV, "Living Room TV", "tv", can = """["play","start"]""", playing = playingData()))
        playerUp()
        waitFor("offered the devices") { has(devicesButton) }
        compose.onNode(devicesButton).performClick()
        waitFor("opened the list") { shows("this phone") }
        assertTrue(shows("Pioneer One — S01E03"))
        assertTrue(!has(hasText("Living Room TV") and hasClickAction()))
        assertTrue(!has(hasText("this phone") and hasClickAction()))
    }

    private fun buttonsTop(): Float = compose.onNode(devicesButton).fetchSemanticsNode().boundsInRoot.top / compose.onRoot().fetchSemanticsNode().boundsInRoot.height

    @Test
    fun onAPhoneTheButtonIsAtTheTop() {
        household = listOf(idleTv)
        playerUp()
        waitFor("offered the devices") { has(devicesButton) }
        assertTrue(buttonsTop() < 0.2f)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-hdpi")
    fun onATabletItIsBelowBesidePlaybackInfo() {
        household = listOf(idleTv)
        playerUp()
        waitFor("offered the devices") { has(devicesButton) }
        assertTrue(buttonsTop() > 0.8f)
        val info = compose.onNode(hasContentDescription("playback info") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val devices = compose.onNode(devicesButton).fetchSemanticsNode().boundsInRoot
        assertTrue(devices.right <= info.left && info.left - devices.right < devices.width, "$devices $info")
    }

    @Test
    @Config(application = DownloadKeepsItsAccountTest.Host::class)
    fun aDownloadGoesWithASessionOpenedAtThePressAndEndedWhereItStays() {
        household = listOf(idleTv)
        askAnswer = { json("""{"error":"device_refused","reason":"needs_click"}""", 409) }
        openApp(downloads = true)
        compose.runOnUiThread { nav.push(PlayerScreen(itemId = "one", resumeSec = 700)) }
        toTheTv()
        assertEquals(1, opened.size)
        assertTrue("\"session\":\"s1\"" in moved.single() && "\"positionSec\":700" in moved.single(), moved.single())
        askHeld.countDown()
        waitFor("said why") { said.isNotEmpty() }
        assertEquals(listOf("Living Room TV needs a click first."), said)
        waitFor("ended the session") { "DELETE /api/v1/play/sessions/s1" in asked }
        assertEquals(2, nav.items.size)
    }

    @Test
    fun aTitleTakenHereWhileZapPlaysEndsZapAndSaysNothingWhereThePersonLeaves() {
        household = listOf(deviceData(TV, "Living Room TV", "tv", can = """["play","start"]""", playing = playingData(session = "old", itemId = "two")))
        openApp(ZapPage())
        waitFor("zapped") { opened.any { "\"kind\":\"zap\"" in it } }
        val bar = container.deviceBar
        waitFor("knew the devices") { bar.state.value.bar != null }
        compose.runOnUiThread { bar.pick(rowMeans(null, bar.state.value.list(inPlayer = false), moves = true)!!) }
        waitFor("opened to take over") { opened.any { "\"from\":\"old\"" in it } }
        waitFor("ended zap's stream") { "DELETE /api/v1/play/sessions/s1" in asked }
        compose.runOnUiThread { container.askedPlayers.putAway() }
        waitFor("zapped again") { nav.items.size == 1 && opened.count { "\"kind\":\"zap\"" in it } == 2 }
        assertEquals(0, asked.count { it.endsWith("/take") })
        assertNull(bar.state.value.notice)
        assertEquals(emptyList(), moved)
    }

    /** The system restores the pages of a process it ended: a player a start
     *  opened, which is over by then, starts nothing. */
    @Test
    fun aStartedPlayerBroughtBackByTheSystemStartsNothing() {
        openApp()
        compose.runOnUiThread { nav.push(PlayerScreen(itemId = "two").also { it.ordered = true }) }
        waitFor("was gone") { nav.items.size == 1 }
        assertEquals(emptyList(), opened)
    }
}
