package cloud.nalet.chino.mobile.ui.settings

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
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
import cloud.nalet.chino.mobile.data.downloads.DownloadPreferences
import cloud.nalet.chino.mobile.data.downloads.DownloadQuality
import cloud.nalet.chino.mobile.data.downloads.Downloads
import cloud.nalet.chino.mobile.data.downloads.DownloadsPlatform
import cloud.nalet.chino.mobile.downloads.AndroidDownloadsPlatform
import cloud.nalet.chino.mobile.drawnComposeRule
import cloud.nalet.chino.mobile.ui.auth.AccountPickerScreen
import cloud.nalet.chino.mobile.ui.downloads.DOWNLOAD_QUALITY
import cloud.nalet.chino.mobile.ui.downloads.WIFI_ONLY
import cloud.nalet.chino.mobile.ui.home.HomeRow
import cloud.nalet.chino.mobile.ui.onboarding.AddServerScreen
import cloud.nalet.chino.mobile.ui.profile.DELETE_ACCOUNT
import cloud.nalet.chino.mobile.ui.profile.ProfileScreen
import cloud.nalet.chino.mobile.ui.profile.SIGN_OUT
import cloud.nalet.chino.mobile.ui.profile.SWITCH_ACCOUNT
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The settings page every app has (spec section 16), on the phone: its groups
 * and their order, what each holds and what each control sends, and the
 * account's actions on the account page instead. Drawn whole against a server
 * stood up in the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp")
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class SettingsPageDrawnTest {
    @get:Rule
    val compose = drawnComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application

    private val patches: MutableList<String> = Collections.synchronizedList(mutableListOf())

    @Volatile private var features =
        """{"watchlist_kinds":true,"home_rows":true,"playback_settings":true,"feedback":true}"""

    private val settings =
        """{"watchlist_by_kind":false,"home_rows_hidden":[],"audio_language":"original","subtitle_language":"off",""" +
            """"auto_skip_intro":true,"auto_skip_credits":true,"auto_play_next":true,"countdown_seconds":null}"""

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/config" -> json("""{"product":"chino","features":$features}""")
                request.path == "/api/v1/me/settings" -> {
                    if (request.method == "PATCH") patches += request.body.readUtf8()
                    json(settings)
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        start()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @After
    fun tearDown() {
        web.shutdown()
    }

    private object NoSignIn : SignInLauncher {
        override suspend fun signIn(): SignInResult = SignInResult.Cancelled
    }

    private object SettingsHost : Screen {
        @Composable
        override fun Content() = SettingsSection(titled = false)
    }

    private lateinit var navigator: Navigator
    private lateinit var inputMode: InputModeManager
    private val opened = mutableListOf<String>()

    /** The phone's downloads with a network (Robolectric's own says it has
     *  none), what settings sets kept here and not handed to the player. */
    private fun platform(): DownloadsPlatform {
        val real = AndroidDownloadsPlatform(app)
        return object : DownloadsPlatform by real {
            override fun networkUp(): Boolean? = true

            override fun downloads(container: AppContainer): Downloads = object : Downloads by real.downloads(container) {
                override val preferences = MutableStateFlow(DownloadPreferences())

                override suspend fun setQuality(sizeClass: Int) {
                    preferences.value = preferences.value.copy(quality = sizeClass)
                }

                override suspend fun setWifiOnly(wifiOnly: Boolean) {
                    preferences.value = preferences.value.copy(wifiOnly = wifiOnly)
                }
            }
        }
    }

    private fun open(screen: Screen = SettingsHost, version: String? = "1.4.0"): AppContainer {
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
            downloadsPlatform = platform(),
            deviceStaticContext = listOfNotNull(version?.let { "app_version" to it }).toMap(),
        )
        runBlocking {
            // What an earlier test learned of a server is not this one's.
            c.settings.updatePlaybackBook { null }
            c.accountStore.addOrUpdate(
                Account(id = "anna", displayName = "Anna", email = "", accessToken = "tok-anna", refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0),
                setActive = true,
            )
        }
        val uris = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }
        compose.setContent {
            inputMode = LocalInputModeManager.current
            CompositionLocalProvider(LocalAppContainer provides c, LocalSignInLauncher provides NoSignIn, LocalUriHandler provides uris) {
                Navigator(screen) {
                    navigator = it
                    CurrentScreen()
                }
            }
        }
        return c
    }

    private fun waitFor(what: () -> Boolean) = try {
        compose.waitUntil(20_000) { what() }
    } catch (e: Throwable) {
        throw AssertionError("on the screen: ${words()}", e)
    }

    private fun count(matcher: SemanticsMatcher) = compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun shows(text: String) = count(hasText(text)) > 0

    /** Every group the server offers is on the page. */
    private fun waitForThePage() {
        waitFor { shows(SEPARATE_MOVIES_AND_SHOWS) && shows(HomeRow.entries.first().rowName) && shows(REPORT_A_BUG) }
        compose.waitForIdle()
    }

    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private val dropdown = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList)

    private val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    private fun headings() = compose.onAllNodes(heading, useUnmergedTree = true).fetchSemanticsNodes()
        .sortedBy { it.boundsInRoot.top }
        .map { node -> node.config[SemanticsProperties.Text].joinToString("") { it.text } }

    private fun words() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes()
        .sortedWith(compareBy({ it.boundsInRoot.top }, { it.boundsInRoot.left }))
        .map { node -> node.config[SemanticsProperties.Text].joinToString("") { it.text } }

    private fun line(name: String) = compose.onNode(hasText(name) and isToggleable())

    private fun pick(field: String, value: String) {
        compose.onNodeWithContentDescription(field).performScrollTo().performClick()
        compose.onNode(hasText(value) and radio).performClick()
    }

    @Test
    fun change16_C1_theGroupsStandInOrderInLowercase() {
        open()
        waitForThePage()

        assertEquals(
            listOf("language", "binge watching", "watchlist", "home rows", "downloads", "server", "feedback", "about"),
            headings(),
        )
    }

    @Test
    fun change16_C36_thePageHoldsNamesAndValuesAndNothingExplainsThem() {
        val c = open()
        waitForThePage()
        val quality = DownloadQuality(c.downloads!!.preferences.value.quality, null).name

        // No sentence, no addons group on a server without addons, and no
        // account actions: exactly these.
        assertEquals(
            listOf(
                "language", "Audio", "Original", "Subtitles", "off",
                "binge watching", "Auto-skip intros", "Auto-play next episode", "Countdown before skip or next episode", "3 s",
                "watchlist", "Separate movies and shows",
                "home rows", "continue watching", "next up", "recently added movies", "recently added shows", "top rated",
                "downloads", "Download quality", quality, "Download over Wi-Fi only",
                "server", "Connected to", "${web.hostName}:${web.port}", "change server",
                "feedback", "report a bug",
                "about", "Version", "1.4.0", "Privacy policy",
            ),
            words(),
        )
    }

    @Test
    fun change16_C4_theCountdownIsASelectFrom1To15SecondsAndSendsItsField() {
        open()
        waitForThePage()

        val field = compose.onNodeWithContentDescription(COUNTDOWN_LABEL)
        field.assert(dropdown).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "3 s"))
        field.performScrollTo().performClick()
        val choices = compose.onAllNodes(radio).fetchSemanticsNodes()
            .map { node -> node.config[SemanticsProperties.Text].joinToString("") { it.text } }
        assertEquals((1..15).map { "$it s" }, choices)

        compose.onNode(hasText("10 s") and radio).performClick()
        waitFor { patches.isNotEmpty() }
        assertEquals(listOf("""{"countdown_seconds":10}"""), patches.toList())
    }

    @Test
    fun change16_C34_everyControlOfThePageSendsItsOwnFieldAlone() {
        open()
        waitForThePage()

        /** What [press] makes the page send: one change, [body]. */
        fun sends(body: String, press: () -> Unit) {
            val before = patches.size
            compose.waitForIdle()
            press()
            waitFor { patches.size > before }
            compose.waitForIdle()
            assertEquals(listOf(body), patches.drop(before))
        }

        fun choose(field: String, value: String) {
            compose.onNodeWithContentDescription(field).performScrollTo().performClick()
            compose.onNode(hasText(value) and radio).performScrollTo().performClick()
        }

        fun flip(name: String) {
            waitFor { runCatching { line(name).assertIsEnabled() }.isSuccess }
            line(name).performScrollTo().performClick()
        }

        sends("""{"audio_language":"de"}""") { choose(AUDIO_LABEL, "German") }
        sends("""{"subtitle_language":"de"}""") { choose(SUBTITLES_LABEL, "German") }
        sends("""{"auto_skip_intro":false}""") { flip(AUTO_SKIP_INTROS) }
        sends("""{"auto_play_next":false}""") { flip(AUTO_PLAY_NEXT) }
        sends("""{"countdown_seconds":10}""") { choose(COUNTDOWN_LABEL, "10 s") }
        sends("""{"watchlist_by_kind":true}""") { flip(SEPARATE_MOVIES_AND_SHOWS) }
        for ((row, key) in listOf(
            "continue watching" to "continue-watching",
            "next up" to "next-up",
            "recently added movies" to "recently-added-movies",
            "recently added shows" to "recently-added-shows",
            "top rated" to "top-rated",
        )) {
            sends("""{"home_rows_hidden":{"add":["$key"],"remove":[]}}""") { flip(row) }
        }
    }

    @Test
    fun change16_C4_withoutTheFlagTheCountdownAndSwitchesAreThePhonesOwn() {
        features = """{"watchlist_kinds":true,"home_rows":true,"feedback":true}"""
        val c = open()
        waitForThePage()

        pick(COUNTDOWN_LABEL, "7 s")
        waitFor { runBlocking { c.settings.flow.first().countdownSec == 7 } }
        line(AUTO_SKIP_INTROS).performScrollTo().performClick()
        waitFor { runBlocking { !c.settings.flow.first().autoSkipIntro } }
        assertEquals(emptyList(), patches.toList())

        runBlocking {
            c.settings.setCountdownSec(3)
            c.settings.setAutoSkipIntro(true)
        }
    }

    @Test
    fun change16_C5_theDownloadQualityIsASelectAndWifiOnlyASwitch() {
        val c = open()
        waitForThePage()
        val downloads = c.downloads!!
        val before = downloads.preferences.value
        val other = if (before.quality == 480) 1080 else 480

        compose.onNodeWithContentDescription(DOWNLOAD_QUALITY).assert(dropdown)
        pick(DOWNLOAD_QUALITY, cloud.nalet.chino.mobile.data.downloads.qualityLine(DownloadQuality(other, null)))
        waitFor { downloads.preferences.value.quality == other }

        line(WIFI_ONLY).performScrollTo().performClick()
        waitFor { downloads.preferences.value.wifiOnly != before.wifiOnly }
    }

    @Test
    fun change16_C6_theServerGroupNamesTheServerAndItsButtonAsksForAnother() {
        open()
        waitForThePage()

        compose.onNode(hasText(CONNECTED_TO) and hasText("${web.hostName}:${web.port}")).assertExists()
        compose.onNode(hasText("change server") and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
        assertIs<AddServerScreen>(navigator.lastItem)
    }

    @Test
    fun change16_C7_reportABugIsOneButtonAndOpensTheReport() {
        open()
        waitForThePage()

        compose.onNode(hasText("report a bug") and hasClickAction()).performScrollTo().performClick()
        // The report's dialog, over the page.
        waitFor { shows("Submit") }
    }

    @Test
    fun change16_C7_aServerThatTakesNoReportsHasNoFeedbackGroup() {
        features = """{"watchlist_kinds":true,"home_rows":true,"playback_settings":true,"feedback":false}"""
        open()
        waitFor { shows(SEPARATE_MOVIES_AND_SHOWS) }
        compose.waitForIdle()

        assertTrue("feedback" !in headings(), "${headings()}")
        assertTrue(!shows("report a bug"))
    }

    @Test
    fun change16_C8_aboutIsLastWithTheVersionAndThePrivacyPolicy() {
        open()
        waitForThePage()

        compose.onNode(hasText(VERSION) and hasText("1.4.0")).assertExists()
        assertEquals(listOf("about", "Version", "1.4.0", "Privacy policy"), words().takeLast(4))
        compose.onNode(hasText(PRIVACY_POLICY) and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf("https://zaentrum.github.io/docs/privacy/"), opened)
    }

    @Test
    fun change16_C8_withoutAVersionThereIsNoVersionLine() {
        open(version = null)
        waitForThePage()

        assertTrue(!shows(VERSION))
        assertTrue(shows(PRIVACY_POLICY))
    }

    @Test
    fun change16_C12_theAccountsActionsAreOnTheAccountPage() {
        open(ProfileScreen())
        waitFor { shows(SWITCH_ACCOUNT) }
        compose.waitForIdle()

        assertTrue(shows(SIGN_OUT) && shows(DELETE_ACCOUNT))
        compose.onNode(hasText(DELETE_ACCOUNT) and hasClickAction()).performScrollTo().performClick()
        waitFor { count(isDialog()) > 0 }
    }

    @Test
    fun change16_C12_switchAccountOpensThePicker() {
        open(ProfileScreen())
        waitFor { shows(SWITCH_ACCOUNT) }
        compose.waitForIdle()

        compose.onNode(hasText(SWITCH_ACCOUNT) and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
        assertIs<AccountPickerScreen>(navigator.lastItem)
    }

    @Test
    fun change16_C35_aSwitchStandsAfterItsNameAndAKeyFlipsItBothWays() {
        // The phone's own settings: what is flipped stays as it was flipped.
        features = """{"watchlist_kinds":true,"home_rows":true,"feedback":true}"""
        val c = open()
        waitForThePage()

        // The name starts the line: nothing stands before it.
        val whole = line(AUTO_PLAY_NEXT).fetchSemanticsNode().boundsInRoot
        val name = compose.onNode(hasText(AUTO_PLAY_NEXT), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        with(compose.density) { assertEquals(16.dp.toPx(), name.left - whole.left, 1f) }

        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        line(AUTO_PLAY_NEXT).assertIsOn().assertIsEnabled().performSemanticsAction(SemanticsActions.RequestFocus)
        line(AUTO_PLAY_NEXT).performKeyInput { pressKey(Key.Enter) }
        waitFor { runCatching { line(AUTO_PLAY_NEXT).assertIsOff() }.isSuccess }
        line(AUTO_PLAY_NEXT).performKeyInput { pressKey(Key.Enter) }
        waitFor { runCatching { line(AUTO_PLAY_NEXT).assertIsOn() }.isSuccess }
        waitFor { runBlocking { c.settings.flow.first().autoPlayNext } }
    }

    @Test
    @Config(qualifiers = "w800dp-h2400dp")
    fun change16_C1_aPhoneHeldSidewaysHasTwoColumnsLanguageAloneAtTheLeft() {
        open()
        waitForThePage()

        fun at(text: String) = compose.onNode(heading and hasText(text), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val language = at("language")
        val binge = at("binge watching")
        assertEquals(language.top, binge.top, 1f)
        assertTrue(language.left < binge.left)
        for (other in listOf("watchlist", "home rows", "downloads", "server", "feedback", "about")) {
            assertEquals(binge.left, at(other).left, 1f, other)
        }
    }
}
