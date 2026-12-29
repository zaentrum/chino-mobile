package cloud.nalet.chino.mobile.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Up next's countdown stands while the title is paused (the specification,
 * chino 11.8.3). The countdown and the card are the player's; the player is a
 * real Media3 one with nothing to play, and the test's clock moves the time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class UpNextCountdownTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private var player: ExoPlayer? = null

    private val left = mutableStateOf<Int?>(null)
    private var atEnd by mutableStateOf(true)
    private var dismissed by mutableStateOf(false)
    private val played = mutableListOf<String>()

    private fun draw() {
        val p = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        p.playWhenReady = true
        player = p
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ChinoTheme {
                UpNextCountdown(
                    left = left,
                    atEnd = atEnd,
                    previewActive = false,
                    nextId = "next",
                    autoPlayNext = true,
                    dismissed = dismissed,
                    seconds = 3,
                    paused = { p.pausedByViewer() },
                    playNext = { played += it },
                )
                left.value?.let { sec ->
                    AutoNextOverlay(
                        secondsLeft = sec,
                        onDismiss = {
                            dismissed = true
                            left.value = null
                        },
                        onPlayNow = { played += "now" },
                    )
                }
            }
        }
        frame()
    }

    @After
    fun tearDown() {
        player?.release()
    }

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
    }

    private fun pass(seconds: Int) {
        repeat(seconds) { compose.mainClock.advanceTimeBy(1_000) }
        frame()
    }

    /** The title is in its credits, or has left them. */
    private fun inCredits(inside: Boolean) {
        compose.runOnUiThread {
            atEnd = inside
            Snapshot.sendApplyNotifications()
        }
        frame()
    }

    private fun setPlaying(playing: Boolean) {
        compose.runOnUiThread { player!!.playWhenReady = playing }
    }

    private fun press(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
        frame()
    }

    @Test
    fun pausedWithOneSecondLeftItStandsForAMinuteAndGoesOnFromThere() {
        draw()
        pass(2)
        assertEquals(1, left.value)
        setPlaying(false)
        pass(60)
        assertEquals(1, left.value)
        assertEquals(emptyList(), played)
        setPlaying(true)
        pass(1)
        assertEquals(listOf("next"), played)
    }

    @Test
    fun pausedTwiceItGoesOnEachTimeFromWhereItStood() {
        draw()
        for (stood in listOf(2, 1)) {
            pass(1)
            assertEquals(stood, left.value)
            setPlaying(false)
            pass(30)
            assertEquals(stood, left.value)
            setPlaying(true)
        }
        pass(1)
        assertEquals(listOf("next"), played)
    }

    @Test
    fun aTitleThatWaitsForItsStreamIsNotPaused() {
        draw()
        compose.runOnUiThread {
            player!!.setMediaItem(MediaItem.fromUri("http://127.0.0.1:9/film.m3u8"))
            player!!.prepare()
            assertEquals(Player.STATE_BUFFERING, player!!.playbackState)
        }
        pass(3)
        assertEquals(listOf("next"), played)
    }

    @Test
    fun aJumpOutTakesTheCardAwayAndAJumpBackCountsAnew() {
        draw()
        pass(2)
        setPlaying(false)
        inCredits(false)
        pass(60)
        assertNull(left.value)
        inCredits(true)
        pass(60)
        assertEquals(3, left.value)
        inCredits(false)
        setPlaying(true)
        pass(10)
        assertNull(left.value)
        assertEquals(emptyList(), played)
    }

    @Test
    fun playNowWorksWhilePaused() {
        draw()
        setPlaying(false)
        press("Play now")
        assertEquals(listOf("now"), played)
    }

    @Test
    fun cancelWorksWhilePausedAndNothingHappensOnceItPlays() {
        draw()
        setPlaying(false)
        press("Cancel")
        assertNull(left.value)
        setPlaying(true)
        pass(10)
        inCredits(false)
        pass(1)
        inCredits(true)
        pass(10)
        assertNull(left.value)
        assertEquals(emptyList(), played)
    }
}
