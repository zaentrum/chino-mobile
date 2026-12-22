package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.drawnPictureRule
import coil3.request.CachePolicy
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * 19.C15: an addon's picture as the app asks for it on Android. One picture
 * and no list: its rule is the one for that ([drawnPictureRule]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp")
class AddonPictureDrawnTest : AddonReadsServer() {
    @get:Rule
    val compose = drawnPictureRule()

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
