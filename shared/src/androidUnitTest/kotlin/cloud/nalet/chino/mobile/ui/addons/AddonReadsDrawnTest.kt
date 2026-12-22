package cloud.nalet.chino.mobile.ui.addons

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.addons.ABOUT_SINTEL
import cloud.nalet.chino.mobile.data.addons.COULDNT_LOAD_PAGE
import cloud.nalet.chino.mobile.data.addons.LIST
import cloud.nalet.chino.mobile.data.addons.LIST_ETAG
import cloud.nalet.chino.mobile.data.addons.ListKnown
import cloud.nalet.chino.mobile.data.addons.Place
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.drawnComposeRule
import coil3.request.CachePolicy
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 19.C15: an addon's content and pictures as the app asks for them on
 * Android, against a server that answers as portal-api does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp")
class AddonReadsDrawnTest {
    /** Its steps are written for coroutines that run at once. */
    @get:Rule
    val compose = drawnComposeRule(onTestThread = false)

    private val app = RuntimeEnvironment.getApplication() as Application

    @get:Rule
    val graphs = AppGraphs()
    private val seen: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    // A picture of one dot, which the server says may be kept for an hour.
    private val dot = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==".decodeBase64()!!

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                seen += request
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{"extensions":true}}""")
                    path == "/api/portal/contributions/chino?schema=1" -> json(LIST).setHeader("ETag", LIST_ETAG)
                    path.startsWith("/api/portal/contributions/chino/sample/about?") -> json(ABOUT_SINTEL)
                    path.startsWith("/api/portal/contributions/chino/sample/pictures/") -> MockResponse()
                        .setHeader("Content-Type", "image/png")
                        .setHeader("Cache-Control", "private, max-age=3600")
                        .setBody(Buffer().write(dot))
                    // The sign-in service is down.
                    path.startsWith("/auth") -> MockResponse().setResponseCode(503)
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

    private fun paths() = synchronized(seen) { seen.map { it.path.orEmpty() } }

    /** The app as it starts on this phone. */
    private fun appStarts() = AppContainer(
        buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
        accountStoreFactory = PlatformAccountStoreFactory(app),
        tokenStoreFactory = PlatformTokenStoreFactory(app),
        settingsStoreFactory = PlatformSettingsStoreFactory(app),
        serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
        deviceStaticContext = emptyMap(),
    ).also { graphs.ends(it) }

    /** The app as it starts on this phone, Anna signed in with the list of
     *  what the addons add answered; her token ran out an hour ago. */
    private fun annaWhoseTokenRanOut(): AppContainer {
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino"),
            )
        }
        val c = appStarts()
        val anna = Account(
            id = "anna", displayName = "Anna", email = "", accessToken = "tok-anna", refreshToken = "refresh-anna",
            expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
        )
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            c.accountStore.addOrUpdate(anna, setActive = true)
            c.contributions.accountChanged()
            c.contributions.read()
            // The token runs out; the list stays as answered.
            c.accountStore.addOrUpdate(anna.copy(expiresAtEpochMillis = 0), setActive = true)
        }
        return c
    }

    @Test
    fun aRenewalTheSignInServiceDoesntAnswerFailsTheReadAndNothingElse() {
        val c = annaWhoseTokenRanOut()
        val list = c.contributions.view.value.contributions
        val about = list.first { it.key == "about" }
        val discover = list.first { it.key == "discover" }
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c) {
                Column(Modifier.fillMaxWidth()) {
                    // A title's section, as the person opens a title; then a
                    // page, whose failure shows - asked after the section's,
                    // the renewal of the one token waiting for the first.
                    AddonContent(about, Place.Section, mapOf("title" to "demo-sintel"))
                    AddonContent(discover, Place.Page)
                }
            }
        }
        // The app goes on: the page says it couldn't load, the section shows
        // nothing, and no content was asked without a bearer.
        compose.waitUntil(10_000) { runCatching { compose.onNodeWithText(COULDNT_LOAD_PAGE).assertExists() }.isSuccess }
        compose.waitForIdle()
        assertTrue(paths().any { it.startsWith("/auth") })
        assertFalse(paths().any { it.startsWith("/api/portal/contributions/chino/sample/") })
        compose.onNodeWithText("year", substring = true).assertDoesNotExist()
    }

    @Test
    fun aColdStartWithoutTheServerKeepsTheCopyForWhenItAnswers() {
        val before = annaWhoseTokenRanOut()
        val tag = before.serverConfigStore.contributionsBlocking()?.tag
        assertEquals(LIST_ETAG, tag)

        // The app starts again, and the server doesn't answer: it hasn't
        // said whether it offers the list - the copy stays, and nothing of
        // it shows while the server can't be reached.
        web.shutdown()
        val again = appStarts()
        runBlocking {
            again.contributions.accountChanged()
            again.contributions.read()
        }
        assertEquals(LIST_ETAG, again.serverConfigStore.contributionsBlocking()?.tag)
        assertEquals(ListKnown.Unreachable, again.contributions.view.value.known)
        assertTrue(again.contributions.view.value.contributions.isEmpty())
    }

    @Test
    fun anAddonsPictureIsAskedWithoutTheBearerAndKeptNowhereOnDisk() {
        val c = annaWhoseTokenRanOut()
        val origin = web.url("/").toString().trimEnd('/')
        val picture = "/api/portal/contributions/chino/sample/pictures/s1.KAj1EgvELvYH8kb3"
        var shown by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c) {
                if (shown) AddonPicture(picture, "Spring", origin, Modifier.size(128.dp, 192.dp))
            }
        }
        compose.waitUntil(10_000) { paths().count { it == picture } == 1 }

        // The screen goes, and with it what the process holds in memory: the
        // picture is asked again - nothing of it was kept on disk, though the
        // answer said it could be.
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        AddonPictures.loader(app).memoryCache?.clear()
        compose.runOnIdle { shown = true }
        // Drawn again: the main thread runs what the loader posted to it.
        compose.waitForIdle()
        compose.waitUntil(10_000) { paths().count { it == picture } == 2 }

        val asked = synchronized(seen) { seen.filter { it.path == picture } }
        for (r in asked) {
            // Neither the person's bearer nor a stream token goes with it.
            assertNull(r.getHeader("Authorization"))
            assertFalse(r.path.orEmpty().contains("stream"))
            assertFalse(r.path.orEmpty().contains("tok-anna"))
        }
        assertNull(AddonPictures.loader(app).diskCache)
        assertEquals(CachePolicy.DISABLED, AddonPictures.request(app, origin + picture).diskCachePolicy)
    }
}
