package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.addons.COULDNT_LOAD_PAGE
import cloud.nalet.chino.mobile.data.addons.LIST_ETAG
import cloud.nalet.chino.mobile.data.addons.ListKnown
import cloud.nalet.chino.mobile.data.addons.Place
import cloud.nalet.chino.mobile.drawnComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 19.C15: an addon's content as the app asks for it on Android, against a
 * server that answers as portal-api does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp")
class AddonReadsDrawnTest : AddonReadsServer() {
    @get:Rule
    val compose = drawnComposeRule()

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
}
