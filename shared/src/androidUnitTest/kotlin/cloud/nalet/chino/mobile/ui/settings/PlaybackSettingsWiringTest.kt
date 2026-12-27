package cloud.nalet.chino.mobile.ui.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.App
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.PlaybackBook
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.readBook
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
import cloud.nalet.chino.mobile.data.downloads.PlanResult
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.ui.downloads.signOutOfThisPhone
import cloud.nalet.chino.mobile.ui.player.PlayChoice
import cloud.nalet.chino.mobile.waitUntilIdle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlinx.serialization.json.Json

/**
 * Where the app reads the playback settings of the account (change 16.C34):
 * at its start, back in front, on another account and as settings open; the
 * settings screen's switches send the account's choice; and an account
 * leaving the phone takes its values along. The app drawn against a server
 * stood up in the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp")
class PlaybackSettingsWiringTest {
    @get:Rule(order = 0)
    val graphs = AppGraphs()

    @get:Rule(order = 1)
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application

    /** The app drawn whole sets the image loader: none left by an earlier test. */
    @Before
    @OptIn(coil3.annotation.DelicateCoilApi::class)
    fun newImageLoader() = coil3.SingletonImageLoader.reset()

    private data class Seen(val method: String, val path: String, val authorization: String?, val body: String)

    private val seen: MutableList<Seen> = Collections.synchronizedList(mutableListOf())

    @Volatile private var flag = true

    @Volatile private var refuses = false

    @Volatile private var settingsOfAll = """{"watchlist_by_kind":false,"audio_language":"original","subtitle_language":"off","auto_skip_intro":true,"auto_play_next":true,"countdown_seconds":null}"""

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += Seen(request.method.orEmpty(), request.path.orEmpty(), request.getHeader("Authorization"), request.body.readUtf8())
                return when {
                    request.path == "/api/config" -> json("""{"product":"chino","features":{"playback_settings":$flag}}""")
                    request.path == "/api/v1/me/settings" && request.method == "PATCH" && refuses ->
                        json("""{"error":"auto_play_next_invalid"}""").setResponseCode(400)
                    request.path == "/api/v1/me/settings" -> json(settingsOfAll)
                    request.path == "/api/v1/me/stream-token" -> json("""{"stream_token":"TOKEN"}""")
                    request.path == "/api/v1/items/film" -> json("""{"id":"film","title":"A Film","type":"movie"}""")
                    request.path == "/api/v1/items/film/play/info" -> json("""{"mode":"packaged","duration_ms":7200000}""")
                    request.path.orEmpty().startsWith("/api/v1/items/film/play/master.m3u8") ->
                        MockResponse().setBody(MASTER)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @After
    fun tearDown() {
        content = null
        compose.waitForIdle()
        web.shutdown()
    }

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    private object SettingsHost : Screen {
        @Composable
        override fun Content() = SettingsSection()
    }

    private var content by mutableStateOf<(@Composable () -> Unit)?>(null)

    // Names of its own for each test: the phone's stores are one to a process.
    private val anna = "anna-${UUID.randomUUID()}"
    private val ben = "ben-${UUID.randomUUID()}"

    private fun account(id: String) =
        Account(id = id, displayName = if (id == anna) "Anna" else "Ben", email = "", accessToken = "tok-$id", refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0)

    /** The phone with Anna open, and nobody else. */
    private fun phone(): AppContainer {
        val store = PlatformAccountStoreFactory(app).create()
        runBlocking {
            store.snapshotBlocking().accounts.forEach { store.remove(it.id) }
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
            ),
        )
        runBlocking {
            // The book of an earlier test goes: no server was found here yet.
            c.settings.updatePlaybackBook { null }
            c.accountStore.addOrUpdate(account(anna), setActive = true)
        }
        return c
    }

    @Test
    fun whatPlaysAndDownloadsGoesByTheAccountAndNotByThePhonesOwn() {
        val c = phone()
        settingsOfAll = settingsOfAll.replace("\"audio_language\":\"original\"", "\"audio_language\":\"fr\"")
        runBlocking {
            c.settings.setPreferredAudioLang("ita")
            c.playbackSettings.refresh().join()

            assertEquals("fr", c.playSettings(PlayChoice()).preferredAudioLang)
            assertEquals("fr", c.downloadAudio(anna))
            assertEquals("fr", c.downloadAudioAsItChanges.first())
            val plan = assertIs<PlanResult.Ready>(c.planDownload("film", 720, anna)).plan
            assertEquals(listOf("de", "fr"), plan.audios.mapNotNull { it.language }.sorted())
            c.settings.setPreferredAudioLang("orig")
        }
    }

    @Test
    fun aDeletedAccountEndsItsOwnPartAlone() {
        val c = phone()
        flag = false
        runBlocking {
            // A server without the settings, where a sign-out would leave the
            // choice open to those signed in later.
            c.settings.updatePlaybackBook {
                Json.encodeToString(PlaybackBook.serializer(), PlaybackBook(takeOver = listOf(anna, ben)))
            }
            c.forgetDeletedAccount(anna)
        }
        val book = readBook(runBlocking { c.settings.playbackBook.first() })
        assertEquals(listOf(ben), book.takeOver)
        assertEquals(false, book.reopened)
    }

    private fun draw(what: @Composable () -> Unit) {
        content = what
        compose.setContent { content?.invoke() }
    }

    private fun openSettings(c: AppContainer) = draw {
        CompositionLocalProvider(LocalAppContainer provides c, LocalSignInLauncher provides NoSignIn) { Navigator(SettingsHost) }
    }

    /** Most of what is waited for here is at the server or in the store, which
     *  no look at the screen says: each look takes the main thread's turn
     *  first, so what the app wrote reaches its screens ([waitUntilIdle]). */
    private fun waitFor(what: () -> Boolean) = compose.waitUntilIdle(20_000) {
        compose.mainClock.advanceTimeBy(250)
        what()
    }

    private fun reads(id: String) = synchronized(seen) {
        seen.count { it.method == "GET" && it.path == "/api/v1/me/settings" && it.authorization == "Bearer tok-$id" }
    }

    private fun patches() = synchronized(seen) { seen.filter { it.method == "PATCH" } }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun press(text: String) = compose.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()

    @Test
    fun theSettingsAreReadAtStartBackInFrontAndOnAnotherAccount() {
        val c = phone()
        draw { App(container = c, signInLauncher = NoSignIn) }
        waitFor { reads(anna) >= 1 }
        compose.waitForIdle()

        runBlocking { c.accountStore.addOrUpdate(account(ben), setActive = true) }
        // Drawn with the account just chosen.
        compose.waitForIdle()
        waitFor { reads(ben) >= 1 }

        compose.waitForIdle()
        val before = reads(ben)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor { reads(ben) > before }
        assertEquals(emptyList(), patches())
    }

    @Test
    fun openingSettingsReadsThemAndASwitchSendsItsFieldAlone() {
        val c = phone()
        openSettings(c)
        waitFor { reads(anna) >= 1 }
        compose.waitForIdle()

        press("Auto-play next episode")
        waitFor { patches().isNotEmpty() }
        assertEquals(listOf("""{"auto_play_next":false}""" to "Bearer tok-$anna"), patches().map { it.body to it.authorization })
    }

    @Test
    fun aRefusedChangeSaysSoUnderItsGroup() {
        val c = phone()
        refuses = true
        openSettings(c)
        waitFor { reads(anna) >= 1 }
        compose.waitForIdle()

        press("Auto-play next episode")
        waitFor { shows("Couldn't save the setting.") }
    }

    @Test
    fun withoutTheFlagASwitchIsThePhonesAndNothingIsSent() {
        val c = phone()
        flag = false
        runBlocking { c.settings.setAutoPlayNext(true) }
        openSettings(c)
        waitFor { c.serverReach.features.value != null }
        compose.waitForIdle()

        press("Auto-play next episode")
        waitFor { runBlocking { !c.settings.flow.first().autoPlayNext } }
        assertEquals(emptyList(), patches())
        assertEquals(0, reads(anna))
        runBlocking { c.settings.setAutoPlayNext(true) }
    }

    @Test
    fun aSignOutTakesTheAccountsValuesOffThePhoneAndAPlayGoesByTheOpenAccounts() {
        val c = phone()
        settingsOfAll = settingsOfAll.replace("\"audio_language\":\"original\"", "\"audio_language\":\"fr\"")
        runBlocking {
            c.playbackSettings.refresh().join()
            assertEquals("fr", c.playbackSettings.of(anna).preferredAudioLang)
            signOutOfThisPhone(c, anna, castingSaid = true)
        }
        val book = readBook(runBlocking { c.settings.playbackBook.first() })
        assertEquals(emptyList(), book.accounts.keys.filter { anna in it })
        assertNotEquals(true, book.takeOver?.contains(anna))
    }

    private companion object {
        val MASTER = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,URI="a0/playlist.m3u8",GROUP-ID="audio",LANGUAGE="de",NAME="Deutsch",DEFAULT=YES,CHANNELS="2"
            #EXT-X-MEDIA:TYPE=AUDIO,URI="a1/playlist.m3u8",GROUP-ID="audio",LANGUAGE="fr",NAME="Français",DEFAULT=NO,CHANNELS="2"
            #EXT-X-MEDIA:TYPE=AUDIO,URI="a2/playlist.m3u8",GROUP-ID="audio",LANGUAGE="it",NAME="Italiano",DEFAULT=NO,CHANNELS="2"
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,CODECS="hvc1.1.2.L93.90,mp4a.40.2",RESOLUTION=1280x720,AUDIO="audio"
            v0/playlist.m3u8
        """.trimIndent()
    }
}
