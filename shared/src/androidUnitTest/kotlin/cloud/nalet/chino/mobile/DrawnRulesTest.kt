package cloud.nalet.chino.mobile

import android.os.Looper
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the rules of the drawn tests promise ([MainThreadTurn]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DrawnRulesTest {
    @get:Rule
    val compose = drawnComposeRule()

    /**
     * The messages a test leaves to the main thread are dropped as it ends,
     * the one that was to hand a write on to the screens among them. A wait
     * for what no look at the screen says still sees the screens go on.
     */
    @Test
    fun aWriteReachesTheScreensAfterTheOneBeforeItWasDroppedWithTheMainThreadsMessages() {
        val written = mutableStateOf(0)
        var drawn = -1
        compose.setContent {
            val now = written.value
            SideEffect { drawn = now }
        }
        compose.waitForIdle()
        compose.runOnUiThread {
            written.value = 1
            // As Robolectric does between two tests: the queue is emptied.
            val queue = Looper.getMainLooper().queue
            queue.javaClass.getDeclaredField("mMessages").apply { isAccessible = true }.set(queue, null)
        }
        compose.runOnUiThread { written.value = 2 }

        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            drawn == 2
        }
    }
}
