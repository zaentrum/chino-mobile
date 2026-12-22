package cloud.nalet.chino.mobile.ui.theme

import coil3.request.ImageRequest
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The scrub previews carry the play session's pass: the images' signing with
 *  the stream token leaves such a link as it is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignedImagesPassTest {
    private val base = "https://media.example.com/api"
    private val sprite = "$base/v1/items/m1/play/trickplay/sprite-1.jpg?stream=pass-1"
    private val kept = "$base/v1/items/m1/play/trickplay/sprite-1.jpg"

    private fun request() = ImageRequest.Builder(RuntimeEnvironment.getApplication()).data(sprite).build()

    @Test
    fun aLinkIsSignedWithTheTokenOfTheMoment() = runBlocking {
        val signed = request().signedForNow(base, sessionsPass = false) { "fresh" }!!

        assertEquals("$kept?stream=fresh", signed.data)
        assertEquals(kept, signed.diskCacheKey)
    }

    @Test
    fun aLinkWithASessionsPassGoesOutAsItIsAndIsKeptWithoutIt() = runBlocking {
        val signed = request().signedForNow(base, sessionsPass = true) { "fresh" }!!

        assertEquals(sprite, signed.data)
        assertEquals(kept, signed.diskCacheKey)
    }
}
