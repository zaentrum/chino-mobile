package cloud.nalet.chino.mobile.ui.devices

import android.app.ActivityManager
import android.app.Application
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import cloud.nalet.chino.mobile.cast.CastAsked
import cloud.nalet.chino.mobile.cast.CastControls
import cloud.nalet.chino.mobile.cast.CastControlsActivity
import cloud.nalet.chino.mobile.cast.CastNow
import cloud.nalet.chino.mobile.cast.CastPlaybackService
import cloud.nalet.chino.mobile.cast.CastTitle
import cloud.nalet.chino.mobile.cast.ChinoCast
import cloud.nalet.chino.mobile.cast.ChinoCastOptionsProvider
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.devices.CastHere
import cloud.nalet.chino.mobile.data.devices.PlayState
import cloud.nalet.chino.mobile.data.devices.shownBy
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.sinceBootMillis
import cloud.nalet.chino.mobile.whileTheScreensGoOn
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAppTask
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * This phone's own cast in the app's full controls (the specification, chino,
 * 14.9; change 14.C21), drawn in the whole app over a stand-in of its TV, and
 * the ways into them from outside the app's pages. There is no TV and no
 * Google Cast: what the framework would say is given to the app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CastControlsDrawnTest {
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

    /** The TV of the cast: it does what it is told, says no, or nothing. */
    private class Tv : CastControls {
        @Volatile var says: Boolean? = true
        private var playing = CastNow("item-cast", null, "playing", false, 60_000, 600_000)
        val did = CopyOnWriteArrayList<String>()

        private suspend fun command(what: String, then: () -> Unit = {}): Boolean {
            did += what
            val answer = says ?: awaitCancellation()
            if (answer) then()
            return answer
        }

        override fun casting() = true
        override fun now() = playing
        override fun title(itemId: String): CastTitle? = null
        override fun coming(itemId: String) = false
        override suspend fun play() = command("play") { playing = playing.copy(state = "playing") }
        override suspend fun pause() = command("pause") { playing = playing.copy(state = "paused") }
        override suspend fun seek(ms: Long) = command("seek $ms")
        override fun audio(track: String): List<Long>? = null
        override fun subtitles(track: String?): List<Long>? = null
        override suspend fun tracks(ids: List<Long>) = command("tracks $ids")
        override suspend fun volume(level: Int?, muted: Boolean?) = command("volume $level $muted")
        override fun stop() {
            did += "stop"
        }
        override fun load(itemId: String) = Unit
    }

    private fun count(matcher: SemanticsMatcher): Int = compose.onAllNodes(matcher).fetchSemanticsNodes().size

    private fun there(text: String) = count(hasText(text)) > 0

    private fun await(text: String) = compose.waitUntil(20_000) { there(text) }

    private fun button(name: String) = compose.onNode(hasContentDescription(name) and hasClickAction())

    private val avatar = hasContentDescription(", user menu", substring = true) and hasClickAction()

    private val tv = Tv()

    private fun open(): AppContainer {
        val c = served.open(compose)
        compose.waitUntil(20_000) { count(avatar) > 0 }
        compose.waitUntil(20_000) { c.serverReach.features.value != null }
        ChinoCast.attach(app, c)
        compose.waitForIdle()
        c.askedPlayers.cast = CastAsked(tv) { sinceBootMillis() }
        return c
    }

    /** The platform says it casts a film to Bedroom. */
    private fun AppContainer.casts() {
        val now = sinceBootMillis()
        val here = CastHere("Bedroom", "s-cast", "item-cast", "Big Buck Bunny", PlayState.Playing, 60_000, 600_000, now, now)
        castPlays.value = shownBy(here)
        castHere.value = here
        compose.waitForIdle()
    }

    private fun AppContainer.castEnds() {
        castHere.value = null
        castPlays.value = null
        compose.waitForIdle()
    }

    private fun openFromTheBar() {
        await("playing on Bedroom")
        compose.onNode(hasText("playing on Bedroom") and hasClickAction()).performClick()
        compose.waitUntil(10_000) { count(hasContentDescription("close")) > 0 }
    }

    private fun press(name: String) {
        button(name).performClick()
        compose.waitForIdle()
    }

    @Test
    fun theCastsControlsAreTheAppsAndWorkItsTvWithoutTheServer() {
        val c = open()
        c.casts()
        openFromTheBar()
        assertTrue(there("Big Buck Bunny"))
        button("stop casting")
        // A film has no episode before or after it.
        assertEquals(0, count(hasContentDescription("previous episode")))
        assertEquals(0, count(hasContentDescription("next episode")))

        press("pause")
        compose.waitUntil(10_000) { tv.did == listOf("pause") }
        await("paused on Bedroom")
        press("forward 10 seconds")
        compose.waitUntil(10_000) { tv.did.size == 2 }
        assertEquals("seek 70000", tv.did.last())
        press("stop casting")
        compose.waitUntil(10_000) { tv.did.lastOrNull() == "stop" }
        assertTrue(served.asks.isEmpty())
    }

    @Test
    fun aTvThatSaysNothingIsSaidAndOneThatSaysNoIsNot() {
        val c = open()
        c.casts()
        openFromTheBar()
        tv.says = null
        press("pause")
        compose.waitUntil(10_000) { tv.did.size == 1 }
        ShadowLooper.idleMainLooper(4, TimeUnit.SECONDS)
        await("Bedroom doesn't answer.")
        press("dismiss")
        compose.waitUntil(10_000) { !there("Bedroom doesn't answer.") }

        tv.says = false
        press("pause")
        compose.waitUntil(10_000) { tv.did.size == 2 }
        compose.waitForIdle()
        ShadowLooper.idleMainLooper(4, TimeUnit.SECONDS)
        compose.waitForIdle()
        assertEquals(0, count(hasText("Bedroom", substring = true) and hasText("answer", substring = true)))
    }

    @Test
    fun theControlsGoWithTheCast() {
        val c = open()
        c.casts()
        openFromTheBar()
        c.castEnds()
        compose.waitUntil(10_000) { count(avatar) > 0 }
        assertEquals(0, count(hasContentDescription("stop casting")))
        assertEquals(0, count(hasText("playing on Bedroom")))
    }

    @Test
    fun aServerWithoutDevicesHasTheControlsForACast() {
        served.features = "{}"
        val c = open()
        c.casts()
        // Google's bar is what such a server's pages have; it leads here.
        compose.runOnUiThread { c.deviceBar.openCastControls() }
        await("playing on Bedroom")
        button("stop casting")
        assertEquals(0, count(hasContentDescription("devices")))
        press("pause")
        compose.waitUntil(10_000) { tv.did == listOf("pause") }
        assertTrue(served.connects.isEmpty())
    }

    @Test
    fun theServerOutOfReachChangesNothingAboutThem() {
        val c = open()
        c.casts()
        openFromTheBar()
        served.configCode = 503
        compose.whileTheScreensGoOn { c.serverReach.check() }
        compose.waitForIdle()
        press("pause")
        compose.waitUntil(10_000) { tv.did == listOf("pause") }
        await("paused on Bedroom")
    }

    /** What the app's icon starts, which a test's package has none of. */
    private fun anIcon(): ComponentName {
        val front = ComponentName(app.packageName, "cloud.nalet.chino.mobile.Front")
        shadowOf(app.packageManager).addActivityIfNotPresent(front)
        shadowOf(app.packageManager).addIntentFilterForActivity(
            front,
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
        )
        return front
    }

    /** Google's bar, its notification, the lock screen and the app's own
     *  notification all start this activity. */
    private fun comeInFromOutside() {
        shadowOf(app).clearNextStartedActivities()
        assertTrue(Robolectric.buildActivity(CastControlsActivity::class.java).create().get().isFinishing)
    }

    private fun aTaskOf(root: ComponentName): Pair<ActivityManager.AppTask, ShadowAppTask> {
        val task = ShadowAppTask.newInstance()
        val stand = Shadow.extract<ShadowAppTask>(task)
        stand.setTaskInfo(ActivityManager.RecentTaskInfo().apply { baseIntent = Intent().setComponent(root) })
        return task to stand
    }

    @Test
    fun theWayFromOutsideStartsAClosedAppAsItsIconDoesWithTheControls() {
        val front = anIcon()
        val c = open()
        comeInFromOutside()
        val started = shadowOf(app).nextStartedActivity
        val icon = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(front)
        assertTrue(started.filterEquals(icon), "$started")
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        // After the app was closed the cast is found a little later.
        c.casts()
        compose.waitUntil(10_000) { count(hasContentDescription("stop casting")) > 0 }
    }

    /** Nothing is started on a task that is there: no second page, and back
     *  goes where it went. */
    @Test
    fun theWayFromOutsideBringsTheAppsTaskForwardAsItStands() {
        val front = anIcon()
        val c = open()
        // The way's own task is listed as well.
        val (own, ownStand) = aTaskOf(ComponentName(app, CastControlsActivity::class.java))
        val (task, stand) = aTaskOf(front)
        shadowOf(app.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(own, task))
        c.casts()
        comeInFromOutside()
        assertTrue(stand.hasMovedToFront())
        assertFalse(ownStand.hasMovedToFront())
        assertNull(shadowOf(app).nextStartedActivity)
        compose.waitUntil(10_000) { count(hasContentDescription("stop casting")) > 0 }
    }

    @Test
    fun googlesNotificationAndOursLeadThere() {
        val way = CastControlsActivity::class.java.name
        val media = checkNotNull(ChinoCastOptionsProvider().getCastOptions(app).castMediaOptions)
        assertEquals(way, media.expandedControllerActivityClassName)
        assertEquals(way, checkNotNull(media.notificationOptions).targetActivityClassName)

        val service = Robolectric.buildService(CastPlaybackService::class.java).create().startCommand(0, 0)
        val shown = checkNotNull(shadowOf(service.get()).lastForegroundNotification)
        val tap: PendingIntent = shown.contentIntent
        assertEquals(way, shadowOf(tap).savedIntent.component?.className)
        service.destroy()
    }
}
