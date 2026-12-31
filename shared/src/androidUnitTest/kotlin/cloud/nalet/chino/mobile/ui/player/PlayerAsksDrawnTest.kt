package cloud.nalet.chino.mobile.ui.player

import android.app.Application
import android.media.MediaCodecInfo
import android.media.MediaFormat
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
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
import cloud.nalet.chino.mobile.data.devices.DeviceAnswer
import cloud.nalet.chino.mobile.data.devices.DeviceAsked
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodecList
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What another device asks of the player, drawn whole against a server stood
 * up in the test: done by the player as its buttons do it, said in its beats
 * and answered, or refused with the reason. The master has two audio tracks
 * and its media never comes, so the player loads for as long as the test
 * looks. The account, the titles and the device that asks are invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerAsksDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    private val asked = CopyOnWriteArrayList<String>()
    private val beats = CopyOnWriteArrayList<String>()

    private val openings = java.util.concurrent.LinkedBlockingDeque<MockResponse>()

    @Volatile private var master: (() -> MockResponse)? = null

    @Volatile private var beat: () -> MockResponse = { MockResponse().setResponseCode(204) }

    /** What the server says it can do. */
    @Volatile private var features = """{"devices":true}"""

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val route = path.substringBefore('?')
                asked += "${request.method} $path"
                val item = route.removePrefix("/api/v1/items/").substringBefore('/')
                return when {
                    route == "/api/config" -> json("""{"product":"chino","features":$features}""")
                    route == "/api/v1/me/stream-token" -> json("""{"stream_token":"t"}""")
                    route == "/api/v1/play/sessions" -> openings.poll() ?: json("""{"id":"s1","stream":"pass-1","beatSeconds":30}""", 201)
                    route.endsWith("/beat") -> beat().also { beats += request.body.readUtf8() }
                    route.startsWith("/api/v1/play/sessions/") -> MockResponse().setResponseCode(204)
                    route == "/api/v1/series/pier/episodes" -> json(
                        """{"seasons":[{"season":1,"episodes":[
                        {"id":"one","title":"Low Tide","season_number":1,"episode_number":1},
                        {"id":"two","title":"High Water","season_number":1,"episode_number":2}]}]}""",
                    )
                    route == "/api/v1/items/pier" -> json("""{"id":"pier","title":"The Long Pier","type":"series"}""")
                    route == "/api/v1/items/$item" && (item == "one" || item == "two") -> json(
                        """{"id":"$item","title":"Low Tide","type":"episode","parent_id":"pier","duration_ms":120000}""",
                    )
                    route.endsWith("/segments") -> json("""{"segments":[{"kind":"intro","start_ms":0,"end_ms":30000}]}""")
                    route.endsWith("/subtitles") -> json(
                        """{"subtitles":[{"id":"sub-1","lang":"de","url":"/api/v1/items/$item/play/subtitles/sub-1.vtt"}]}""",
                    )
                    route.endsWith("/sub-1.vtt") -> MockResponse().setBody("WEBVTT\n\n00:00.000 --> 00:02.000\nHello\n")
                    route.endsWith("/play/master.m3u8") -> master?.invoke() ?: playlist(MASTER)
                    route.endsWith("/index.m3u8") -> playlist(MEDIA)
                    route.endsWith(".mp4") || route.endsWith(".m4s") -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    private fun json(body: String, status: Int = 200) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private fun playlist(body: String) =
        MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl").setBody(body)

    private val containers = mutableListOf<AppContainer>()

    /** The runtime of the tests has no decoders of its own: with none the
     *  player turns no track on. */
    @Before
    fun decoders() {
        listOf(
            "c2.test.aac" to MediaFormat.createAudioFormat("audio/mp4a-latm", 48_000, 2),
            "c2.test.avc" to MediaFormat.createVideoFormat("video/avc", 1920, 1080),
        ).forEach { (name, format) ->
            val does = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(format)
            if (name.endsWith("avc")) does.setColorFormats(intArrayOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface))
            ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName(name).setCapabilities(does.build()).build())
        }
    }

    @After
    fun tearDown() {
        containers.forEach { it.close() }
        web.shutdown()
    }

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    private class Under : Screen {
        @Composable
        override fun Content() = Text("under the player")
    }

    private lateinit var nav: Navigator
    private lateinit var container: AppContainer

    /** A keyboard in use: in touch mode a button takes no key's focus. */
    private var keyboard by mutableStateOf(false)

    private fun openPlayer(itemId: String = "one") = openPlayer(PlayerScreen(itemId = itemId, fromStart = true))

    @OptIn(ExperimentalComposeUiApi::class)
    private fun openPlayer(player: PlayerScreen) {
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
        containers += c
        container = c
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            c.accountStore.addOrUpdate(
                Account(id = "anna", displayName = "Anna", email = "anna@example.com", accessToken = "access", refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0),
                setActive = true,
            )
            c.serverReach.check()
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides NoSignIn,
                LocalAutoCloseGuard provides remember { AutoCloseGuard() },
            ) {
                ChinoTheme {
                    val input = LocalInputModeManager.current
                    LaunchedEffect(keyboard) { if (keyboard) input.requestInputMode(InputMode.Keyboard) }
                    Navigator(Under()) {
                        nav = it
                        CurrentScreen()
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread { nav.push(player) }
    }

    /** Waits for [done], a state: each look takes the main thread's turn, as a
     *  look at the screen does. Without it what was written just before may
     *  never be drawn, where [done] looks at the server alone. */
    private fun waitFor(what: String, done: () -> Boolean) {
        try {
            compose.waitUntil(30_000) {
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(250)
                org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
                done()
            }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("never $what; asked: ${asked.joinToString("\n")}\nbeats: ${beats.joinToString("\n")}", e)
        }
    }

    /** As [waitFor], the player's clocks standing: who asked and the controls
     *  go after a few seconds of them, which a [waitFor] on a slow machine
     *  runs through. */
    private fun waitStill(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (true) {
            compose.waitForIdle()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (done()) return
            assertTrue(System.currentTimeMillis() < end, "never $what; asked: ${asked.joinToString("\n")}")
            Thread.sleep(5)
        }
    }

    /** Half a second of the player's clocks, the same on any machine: what has
     *  just opened is drawn whole, and nothing has gone yet. */
    private fun aMoment() {
        compose.mainClock.advanceTimeBy(500)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(500, java.util.concurrent.TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The title in the top bar, there while the controls show. */
    private fun controlsShow() = compose
        .onAllNodes(hasText("Low Tide", substring = true), useUnmergedTree = true)
        .fetchSemanticsNodes().isNotEmpty()

    private fun press(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
    }

    private fun button(name: String) = compose.onNode(hasContentDescription(name) and hasClickAction())

    /** The player is up, its length and its tracks known. */
    private fun playerUp() {
        openPlayer()
        // The player starts with the English track, the second of the two.
        waitFor("said its length and track") { beats.any { "\"durationSec\":120" in it && "\"audio\":\"a1\"" in it } }
    }

    /** Asks as another device's ask arrives, and waits for the answer. */
    private fun ask(
        what: String,
        positionSec: Double? = null,
        part: String? = null,
        track: String? = null,
        level: Double? = null,
        muted: Boolean? = null,
        trackSaid: Boolean = track != null,
        cast: Boolean = false,
        still: Boolean = false,
    ): DeviceAnswer? {
        val ask = DeviceAsked(
            id = "a-1", from = "Alex's phone", what = what, positionSec = positionSec, part = part,
            track = track, level = level, muted = muted, cast = cast, trackSaid = trackSaid,
        )
        val answer = CoroutineScope(Dispatchers.Default).async { container.askedPlayers.take(ask, "anna") { true } }
        if (still) {
            waitStill("answered $what") { answer.isCompleted }
        } else {
            waitFor("answered $what") { answer.isCompleted }
        }
        return runBlocking { answer.await() }
    }

    private fun beaten(what: String) = waitFor("beat $what") { beats.lastOrNull()?.contains(what) == true }

    @Test
    fun whatTheButtonsDoIsDoneAndSaidInABeat() {
        playerUp()

        assertEquals(DeviceAnswer.done("paused", 0), ask("pause"))
        beaten("\"state\":\"paused\"")
        assertEquals("loading", ask("play")?.state)

        assertEquals(DeviceAnswer.done("loading", 40), ask("seek", positionSec = 40.0))
        assertEquals(DeviceAnswer.done("loading", 50), ask("forward"))
        assertEquals(DeviceAnswer.done("loading", 40), ask("back"))
        beaten("\"positionSec\":40")

        assertEquals(true, ask("audio", track = "a0")?.done)
        beaten("\"audio\":\"a0\"")
        assertEquals(DeviceAnswer.cannotPlay, ask("audio", track = "a7"))

        assertEquals(true, ask("subtitles", track = "sub-1")?.done)
        beaten("\"subtitle\":\"sub-1\"")
        assertEquals(true, ask("subtitles", trackSaid = true)?.done)
        beaten("\"subtitle\":null")
        assertEquals(DeviceAnswer.cannotPlay, ask("subtitles", track = "sub-9"))

        assertEquals(true, ask("volume", level = 40.0)?.done)
        beaten("\"volume\":40,\"muted\":false")
        assertEquals(true, ask("volume", muted = true)?.done)
        beaten("\"volume\":40,\"muted\":true")
        assertEquals(true, ask("volume", muted = true)?.done)
        assertEquals(true, ask("volume", muted = false)?.done)
        beaten("\"volume\":40,\"muted\":false")
    }

    /** The media never comes: the title has not begun to play, and says nothing
     *  of playing or not. */
    @Test
    fun aPauseAskedWhileATitleLoadsIsWhatTheButtonReads() {
        playerUp()
        fun reads(name: String) = waitStill("read $name") {
            compose.onAllNodes(hasContentDescription(name) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        }
        ask("pause", still = true)
        reads("play")
        ask("play", still = true)
        reads("pause")
    }

    @Test
    fun theIntroOnScreenIsSkippedByItsName() {
        playerUp()
        assertEquals(DeviceAnswer.notNow, ask("skip", part = "credits"))
        assertEquals(DeviceAnswer.done("loading", 30), ask("skip", part = "intro"))
        beaten("\"part\":null")
        // A late one skips nothing else.
        assertEquals(DeviceAnswer.notNow, ask("skip", part = "intro"))
    }

    @Test
    fun whoAskedIsSaidUntilThePersonPressesInThePlayer() {
        playerUp()
        ask("pause", still = true)
        waitStill("said who asked") { shows("from Alex's phone") }

        compose.onRoot().performTouchInput {
            down(center)
            up()
        }
        // At once: the controls still show, as they would for a while yet.
        compose.waitForIdle()
        assertTrue(controlsShow())
        assertTrue(!shows("from Alex's phone"))
    }

    /** A screen reader's double tap and a key send no press: what they set
     *  off is the person's here all the same. */
    @Test
    @OptIn(ExperimentalTestApi::class)
    fun whatAScreenReaderOrAKeySetsOffTakesTheLineAwayToo() {
        playerUp()
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        keyboard = true
        compose.waitForIdle()
        fun said() {
            ask("pause", still = true)
            waitStill("said who asked") { shows("from Alex's phone") }
            aMoment()
        }
        fun gone(what: String) {
            compose.waitForIdle()
            assertTrue(!shows("from Alex's phone"), "$what left the line")
        }

        said()
        // Another device's ask takes it away no more than the person does nothing.
        assertEquals(DeviceAnswer.cannotPlay, ask("audio", track = "a7", still = true))
        assertTrue(shows("from Alex's phone"))
        // The one button for both reads what was just asked, though the title
        // still loads.
        button("play").performSemanticsAction(SemanticsActions.OnClick)
        gone("play")

        said()
        button("speed").performSemanticsAction(SemanticsActions.OnClick)
        gone("speed")

        said()
        compose.onNode(hasText("Skip Intro") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        gone("skip intro")

        said()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(60f) }
        gone("the seek bar")

        said()
        button("playback info").performSemanticsAction(SemanticsActions.RequestFocus)
        button("playback info").assertIsFocused()
        button("playback info").performKeyInput { pressKey(Key.Enter) }
        gone("a key")
    }

    /** With the report's dialog over it, the player is not looked at. */
    @Test
    fun aCoveredPlayerTakesNothingNotEvenStop() {
        features = """{"devices":true,"feedback":true}"""
        master = { MockResponse().setResponseCode(500) }
        openPlayer()
        waitFor("offered a report") { shows("Report a bug") }
        press("Report a bug")
        waitFor("showed the report") { shows("Cancel") }
        assertEquals(DeviceAnswer.notNow, ask("stop"))
        press("Cancel")
        waitFor("closed the report") { !shows("Cancel") }
        assertEquals(true, ask("stop")?.done)
    }

    /** Put away, the screen doesn't change: no other title is opened there. */
    @Test
    fun aPlayerPutAwayOpensNoOtherTitle() {
        playerUp()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(DeviceAnswer.notNow, ask("next"))
        assertEquals(true, ask("pause")?.done)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals(true, ask("next")?.done)

        waitFor("said its length") { beats.any { "\"itemId\":\"two\"" in it && "\"durationSec\":120" in it } }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(DeviceAnswer.notNow, ask("previous"))
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals(true, ask("previous")?.done)
    }

    @Test
    fun whatIsCastIsNotAskedOfThePlayer() {
        playerUp()
        assertEquals(DeviceAnswer.notNow, ask("pause", cast = true))
        assertTrue(!shows("from Alex's phone"))
    }

    @Test
    fun stopLeavesThePlayerAndEndsItsSession() {
        playerUp()
        assertEquals(DeviceAnswer.done(positionSec = 0), ask("stop"))
        waitFor("left the player") { shows("under the player") }
        waitFor("ended the session") { asked.any { it.startsWith("DELETE /api/v1/play/sessions/s1") } }
        assertEquals(DeviceAnswer.notNow, ask("play"))
    }

    @Test
    fun theNextEpisodeIsOpenedAndSaysWhoAskedForIt() {
        playerUp()
        assertEquals(DeviceAnswer.notNow, ask("previous"))
        assertEquals(DeviceAnswer.done("loading", 0), ask("next", still = true))
        waitStill("opened the next episode, saying who asked") {
            asked.any { it.startsWith("GET /api/v1/items/two/play/master.m3u8") } && shows("from Alex's phone")
        }
        // The next player takes asks.
        waitFor("said its length") { beats.any { "\"itemId\":\"two\"" in it && "\"durationSec\":120" in it } }
        assertEquals("paused", ask("pause")?.state)
    }

    /** Asked for here though a cast is connected: its next episode is too. */
    @Test
    fun theNextEpisodeOfATitleAskedForHerePlaysHere() {
        openPlayer(PlayerScreen(itemId = "one", fromStart = true).also { it.opening = PlayerOpening(playsHere = true) })
        waitFor("said its length and track") { beats.any { "\"durationSec\":120" in it && "\"audio\":\"a1\"" in it } }
        assertEquals(DeviceAnswer.done("loading", 0), ask("next"))
        waitFor("opened the next episode") { asked.any { it.startsWith("GET /api/v1/items/two/play/master.m3u8") } }
        val opening = checkNotNull((nav.lastItem as PlayerScreen).opening)
        assertTrue(opening.playsHere && opening.order == null)
    }

    @Test
    fun atTheLimitAnAskIsNoWayAroundIt() {
        openings += json(
            """{"error":"too_many_streams","maxStreams":1,"sessions":[{"id":"other",""" +
                """"device":{"name":"Living Room TV","kind":"tv"},"title":"Harbour Lights (2012)",""" +
                """"state":"playing","startedAt":"2026-11-15T18:42:00Z"}]}""",
            409,
        )
        openPlayer()
        waitFor("said where it plays") { shows("playing elsewhere") }
        assertEquals(DeviceAnswer.refused("too_many_streams"), ask("play"))
    }

    @Test
    fun aStoppedStreamIsNotStartedByAnAsk() {
        master = { MockResponse().setResponseCode(410) }
        beat = { json("""{"error":"session_ended","by":"admin","name":"Alex Urban"}""", 410) }
        openPlayer()
        waitFor("said it was stopped") { shows("this stream was stopped") }
        assertEquals(DeviceAnswer.refused("session_ended"), ask("play"))
    }

    @Test
    fun aTitleThatIsGoneIsSaidSo() {
        openings += json("""{"error":"title_not_found"}""", 404)
        openPlayer()
        waitFor("asked for a session") { asked.any { it.startsWith("POST /api/v1/play/sessions") } }
        waitFor("said it is gone") { ask("play") == DeviceAnswer.refused("title_not_found") }
    }

    @Test
    fun thePanelOfAnErrorTakesNothingButStop() {
        master = { MockResponse().setResponseCode(500) }
        openPlayer()
        waitFor("said it failed") { shows("try again") }
        assertEquals(DeviceAnswer.notNow, ask("play"))
        assertEquals(true, ask("stop")?.done)
        waitFor("left the player") { shows("under the player") }
    }

    private companion object {
        const val MASTER = "#EXTM3U\n" +
            "#EXT-X-VERSION:7\n" +
            "#EXT-X-INDEPENDENT-SEGMENTS\n" +
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"German\",LANGUAGE=\"de\",DEFAULT=YES,AUTOSELECT=YES,URI=\"a0/index.m3u8\"\n" +
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"English\",LANGUAGE=\"en\",AUTOSELECT=YES,URI=\"a1/index.m3u8\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS=\"avc1.64001e,mp4a.40.2\",AUDIO=\"aud\"\n" +
            "v0/index.m3u8\n"

        const val MEDIA = "#EXTM3U\n" +
            "#EXT-X-VERSION:7\n" +
            "#EXT-X-TARGETDURATION:6\n" +
            "#EXT-X-PLAYLIST-TYPE:VOD\n" +
            "#EXT-X-MAP:URI=\"init.mp4\"\n" +
            "#EXTINF:6.0,\ns0.m4s\n#EXTINF:6.0,\ns1.m4s\n#EXTINF:6.0,\ns2.m4s\n#EXTINF:6.0,\ns3.m4s\n#EXTINF:6.0,\ns4.m4s\n" +
            "#EXTINF:6.0,\ns5.m4s\n#EXTINF:6.0,\ns6.m4s\n#EXTINF:6.0,\ns7.m4s\n#EXTINF:6.0,\ns8.m4s\n#EXTINF:6.0,\ns9.m4s\n" +
            "#EXTINF:6.0,\ns10.m4s\n#EXTINF:6.0,\ns11.m4s\n#EXTINF:6.0,\ns12.m4s\n#EXTINF:6.0,\ns13.m4s\n#EXTINF:6.0,\ns14.m4s\n" +
            "#EXTINF:6.0,\ns15.m4s\n#EXTINF:6.0,\ns16.m4s\n#EXTINF:6.0,\ns17.m4s\n#EXTINF:6.0,\ns18.m4s\n#EXTINF:6.0,\ns19.m4s\n" +
            "#EXT-X-ENDLIST\n"
    }
}
