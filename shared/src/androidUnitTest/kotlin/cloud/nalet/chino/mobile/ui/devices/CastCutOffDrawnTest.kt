package cloud.nalet.chino.mobile.ui.devices

import android.app.Application
import androidx.activity.ComponentActivity
import cloud.nalet.chino.mobile.cast.CastPlaybackBridge
import cloud.nalet.chino.mobile.cast.ChinoCast
import cloud.nalet.chino.mobile.cast.RemotePlayback
import cloud.nalet.chino.mobile.cast.RemotePlaybackListener
import cloud.nalet.chino.mobile.data.devices.CastHere
import cloud.nalet.chino.mobile.data.devices.PlayState
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.sinceBootMillis
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import org.json.JSONObject
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** The cast whose TV stops answering for now, as the devices' bar is told of
 *  it (14.C19). The framework's own word of it is given to casting; there is
 *  no TV. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CastCutOffDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application
    private val served = ServedApp(app)

    @After
    fun tearDown() {
        // Casting is one per process.
        ChinoCast.connectionBack()
        served.shutdown(compose)
    }

    /** What casting listens to the framework's sessions with. */
    @Suppress("UNCHECKED_CAST")
    private fun sessions(): SessionManagerListener<CastSession> =
        ChinoCast::class.java.getDeclaredField("sessions").apply { isAccessible = true }
            .get(ChinoCast) as SessionManagerListener<CastSession>

    /** A session to name in the framework's calls: nothing of it is read. */
    private fun aSession(): CastSession {
        val unsafe = Class.forName("sun.misc.Unsafe")
        val the = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.getMethod("allocateInstance", Class::class.java).invoke(the, CastSession::class.java) as CastSession
    }

    /** A TV's player that plays nothing. */
    private val idle = object : RemotePlayback {
        override val playerState = MediaStatus.PLAYER_STATE_IDLE
        override val idleReason = MediaStatus.IDLE_REASON_NONE
        override val approximatePositionMs = 0L
        override val streamDurationMs = 0L
        override val customData: JSONObject? = null
        override val hasMediaSession = false
        override fun listen(listener: RemotePlaybackListener) = Unit
        override fun stopListening(listener: RemotePlaybackListener) = Unit
    }

    private fun bridge(): CastPlaybackBridge =
        ChinoCast::class.java.getDeclaredField("bridge").apply { isAccessible = true }.get(ChinoCast) as CastPlaybackBridge

    @Test
    fun aStatusOfTheTvPublishesTheCastAnew() {
        val c = served.open(compose)
        ChinoCast.attach(app, c)
        val now = sinceBootMillis()
        c.castHere.value = CastHere("Bedroom", "s-cast", "item-cast", "Big Buck Bunny", PlayState.Playing, 60_000, 600_000, now, now)

        try {
            bridge().attach(idle)
            assertNull(c.castHere.value)
        } finally {
            bridge().detach()
        }
    }

    @Test
    fun aCastThatIsSuspendedIsPublishedAsNotConnectedUntilItResumes() {
        val c = served.open(compose)
        ChinoCast.attach(app, c)
        val now = sinceBootMillis()
        c.castHere.value = CastHere("Bedroom", "s-cast", "item-cast", "Big Buck Bunny", PlayState.Playing, 60_000, 600_000, now, now)

        sessions().onSessionSuspended(aSession(), 0)
        val cut = c.castHere.value!!
        assertFalse(cut.connected)
        assertEquals("Bedroom", cut.name)

        // Back: what is published is what the TV says again - here, nothing.
        ChinoCast.connectionBack()
        assertNull(c.castHere.value)
    }
}
